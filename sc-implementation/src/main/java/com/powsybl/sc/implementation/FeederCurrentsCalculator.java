/**
 * Copyright (c) 2026, RTE (http://www.rte-france.com)
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 * SPDX-License-Identifier: MPL-2.0
 */
package com.powsybl.sc.implementation;

import com.powsybl.iidm.network.ThreeSides;
import com.powsybl.math.matrix.ComplexMatrix;
import com.powsybl.openloadflow.network.LfBranch;
import com.powsybl.openloadflow.network.LfBus;
import com.powsybl.openloadflow.network.LfNetwork;
import com.powsybl.openloadflow.network.PiModel;
import com.powsybl.openloadflow.network.PiModelArray;
import com.powsybl.sc.extensions.FrequencyType;
import com.powsybl.sc.extensions.OpenShortCircuitParameters;
import com.powsybl.sc.implementation.ShortCircuitResult.FortescueType;
import com.powsybl.sc.util.*;
import com.powsybl.shortcircuit.FortescueValue;
import com.powsybl.shortcircuit.ShortCircuitParameters;
import org.apache.commons.math3.complex.Complex;
import org.apache.commons.math3.complex.ComplexUtils;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * @author Thoi-Nay Vo <thoi-nay.vo at artelys.com>
 */
final class FeederCurrentsCalculator {

    record SequenceFeederCurrents(Map<LfBus, FeedersAtBusResult> feedersAtBus,
                                  Map<LfBranch, Complex> branchCurrentsSide1,
                                  Map<LfBranch, Complex> branchCurrentsSide2) {
    }

    private final LfNetwork lfNetwork;
    private final ShortCircuitFault fault;
    private final FortescueValue faultCurrent;
    private final List<FortescueValue> busNum2Dv;
    private final ShortCircuitParameters parameters;
    private final OpenShortCircuitParameters openScParameters;

    FeederCurrentsCalculator(LfNetwork lfNetwork, ShortCircuitFault fault, FortescueValue faultCurrent, List<FortescueValue> busNum2Dv,
                             ShortCircuitParameters parameters, OpenShortCircuitParameters openScParameters) {
        this.lfNetwork = Objects.requireNonNull(lfNetwork);
        this.fault = Objects.requireNonNull(fault);
        this.faultCurrent = Objects.requireNonNull(faultCurrent);
        this.busNum2Dv = Objects.requireNonNull(busNum2Dv);
        this.parameters = Objects.requireNonNull(parameters);
        this.openScParameters = Objects.requireNonNull(openScParameters);
    }

    SequenceFeederCurrents compute(FortescueType sequence, FeedersAtLfNetwork injectionFeeders) {
        Map<LfBus, FeedersAtBusResult> feedersAtBus = new HashMap<>();
        for (LfBus bus : lfNetwork.getBuses()) {
            feedersAtBus.put(bus, new FeedersAtBusResult(injectionFeeders.lfBusToFeeders.get(bus), getBusVoltageDelta(bus, sequence)));
        }

        Map<LfBranch, Complex> branchCurrentsSide1 = new HashMap<>();
        Map<LfBranch, Complex> branchCurrentsSide2 = new HashMap<>();
        for (LfBranch branch : lfNetwork.getBranches()) {
            LfBus bus1 = branch.getBus1();
            LfBus bus2 = branch.getBus2();
            if (bus1 == null || bus2 == null) {
                continue;
            }
            Complex[] branchCurrents = computeBranchCurrents(branch, sequence);
            branchCurrentsSide1.put(branch, branchCurrents[0]);
            branchCurrentsSide2.put(branch, branchCurrents[1]);

            Complex zBranch = getBranchImpedance(branch);
            feedersAtBus.get(bus1).addBranchFeederResult(new FeederResult(new BranchFeeder(zBranch, branch, ThreeSides.ONE), branchCurrents[0]));
            feedersAtBus.get(bus2).addBranchFeederResult(new FeederResult(new BranchFeeder(zBranch, branch, ThreeSides.TWO), branchCurrents[1]));
        }
        return new SequenceFeederCurrents(feedersAtBus, branchCurrentsSide1, branchCurrentsSide2);
    }

    private Complex[] computeBranchCurrents(LfBranch branch, FortescueType sequence) {
        AdmittanceType admittanceType = sequence == FortescueType.HOMOPOLAR ? AdmittanceType.ADM_THEVENIN_HOMOPOLAR : AdmittanceType.ADM_THEVENIN;
        ComplexMatrix yBranch = BranchAdmittance.create(branch, admittanceType, parameters.isWithNeutralPosition(),
                        openScParameters.isWithResistances(), openScParameters.isWithCapacities(), FrequencyType.FREQ_50_HZ)
                .toComplexMatrix();
        Complex dv1 = getBusVoltageDelta(branch.getBus1(), sequence);
        Complex dv2 = getBusVoltageDelta(branch.getBus2(), sequence);
        Complex i1 = yBranch.get(0, 0).multiply(dv1).add(yBranch.get(0, 1).multiply(dv2));
        Complex i2 = yBranch.get(1, 0).multiply(dv1).add(yBranch.get(1, 1).multiply(dv2));

        if (isFaultedBranch(branch)) {
            // the part of the fault current coming from each side of the fault point flows through the branch
            double r = fault.getCalculationLocation().getProportionalLocationOnLine() / 100.0;
            double s = 1 - r;
            Complex i = toComplex(faultCurrent, sequence);
            i1 = i1.add(i.multiply(s));
            i2 = i2.add(i.multiply(r));
        }
        return new Complex[] {i1, i2};
    }

    private boolean isFaultedBranch(LfBranch branch) {
        return fault.getShortCircuitFaultType() == ShortCircuitFault.ShortCircuitFaultType.BRANCH
                && branch.getId().equals(fault.getElementId());
    }

    private Complex getBranchImpedance(LfBranch branch) {
        PiModel piModel = branch.getPiModel();
        if (parameters.isWithNeutralPosition() && piModel instanceof PiModelArray piModelArray) {
            return new Complex(piModelArray.getModel(0).getR(), piModelArray.getModel(0).getX());
        }
        return new Complex(piModel.getR(), piModel.getX());
    }

    private Complex getBusVoltageDelta(LfBus bus, FortescueType sequence) {
        return toComplex(busNum2Dv.get(bus.getNum()), sequence);
    }

    private static Complex toComplex(FortescueValue value, FortescueType sequence) {
        return switch (sequence) {
            case DIRECT -> ComplexUtils.polar2Complex(value.getPositiveMagnitude(), value.getPositiveAngle());
            case INVERSE -> ComplexUtils.polar2Complex(value.getNegativeMagnitude(), value.getNegativeAngle());
            case HOMOPOLAR -> ComplexUtils.polar2Complex(value.getZeroMagnitude(), value.getZeroAngle());
        };
    }
}
