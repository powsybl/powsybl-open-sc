/**
 * Copyright (c) 2022, Jean-Baptiste Heyberger & Geoffroy Jamgotchian
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 * SPDX-License-Identifier: MPL-2.0
 */
package com.powsybl.sc.implementation;

import com.powsybl.iidm.network.Network;
import com.powsybl.openloadflow.network.LfBus;
import com.powsybl.sc.util.AdmittanceType;
import com.powsybl.sc.util.FeedersAtLfNetwork;
import com.powsybl.sc.util.ImpedanceLinearResolutionResult;
import com.powsybl.shortcircuit.ShortCircuitParameters;
import org.apache.commons.math3.complex.Complex;

import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * @author Jean-Baptiste Heyberger <jbheyberger at gmail.com>
 */
public class ShortCircuitBalancedEngine extends AbstractShortCircuitEngine {

    public static final Set<ShortCircuitFault.ShortCircuitType> SUPPORTED_FAULT_TYPES = EnumSet.of(
            ShortCircuitFault.ShortCircuitType.THREE_PHASE,
            ShortCircuitFault.ShortCircuitType.LINE_TO_LINE);

    private FeedersAtLfNetwork directFeeders;

    public ShortCircuitBalancedEngine(Network network, ShortCircuitParameters parameters, List<ShortCircuitFault> shortCircuitFaults, ShortCircuitNorm shortCircuitNorm) {
        super(network, parameters, shortCircuitFaults, shortCircuitNorm);
    }

    @Override
    public Set<ShortCircuitFault.ShortCircuitType> getSupportedFaultTypes() {
        return SUPPORTED_FAULT_TYPES;
    }

    @Override
    protected ShortCircuitFault.ShortCircuitType getSystematicFaultType() {
        return ShortCircuitFault.ShortCircuitType.THREE_PHASE;
    }

    @Override
    protected void computeResults() {
        // selective and systematic analysis are both handled with one single matrix inversion
        Map<LfBus, ImpedanceLinearResolutionResult> directResults = getResolutionResultsPerBus(AdmittanceType.ADM_THEVENIN);
        directFeeders = createInjectionFeeders(AdmittanceType.ADM_THEVENIN);

        for (ShortCircuitFault fault : shortCircuitFaults) {
            FaultPointThevenin direct = computeTheveninAtFault(fault, directResults, AdmittanceType.ADM_THEVENIN);
            ShortCircuitResult result = switch (fault.getType()) {
                case THREE_PHASE -> buildThreePhaseResult(fault, direct);
                case LINE_TO_LINE -> buildLineToLineResult(fault, direct);
                default -> throw new IllegalStateException("Unexpected short circuit type: " + fault.getType());
            };
            addResult(fault, result);
        }
    }

    private ShortCircuitResult buildThreePhaseResult(ShortCircuitFault fault, FaultPointThevenin direct) {
        ThreePhaseCalculator calculator = new ThreePhaseCalculator(direct.zth(), fault.getZf(), direct.eth());
        calculator.computeCurrents();
        Complex id = calculator.getId();

        // The post-fault voltage values at faulted bus are computed as follow :
        // [Vk_r] = [Vk_r_init] - i_nf_r * [zknf_r] + i_nf_i * [zknf_i]
        // [Vk_i] = [Vk_i_init] - i_nf_r * [zknf_i] - i_nf_i * [zknf_Vr]
        Complex dv = id.multiply(direct.zknf()).negate();
        ShortCircuitResult result = new ShortCircuitResult(fault, direct.lfBus(), id, direct.zth(), direct.eth(), dv,
                directFeeders, shortCircuitNorm, direct.zth20Hz());

        if (initVoltageProfile(result)) {
            for (Map.Entry<Integer, Complex> zd : direct.busToZknf().entrySet()) {
                result.fillVoltageInFortescueVector(zd.getKey(), zd.getValue().multiply(id).negate());
            }
        }
        return result;
    }

    private ShortCircuitResult buildLineToLineResult(ShortCircuitFault fault, FaultPointThevenin direct) {
        // no current flows to the ground: the homopolar network is not needed, and the inverse network is taken equal to the direct one
        LineToLineCalculator calculator = new LineToLineCalculator(direct.zth(), fault.getZf(), direct.eth());
        calculator.computeCurrents();
        Complex id = calculator.getId();
        Complex io = calculator.getIo();
        Complex ii = calculator.getIi();

        ShortCircuitResult result = new ShortCircuitResult(fault, direct.lfBus(),
                id, io, ii,
                direct.zth(), Complex.ZERO, direct.zth(),
                direct.eth(), id.multiply(direct.zknf()).negate(), Complex.ZERO, ii.multiply(direct.zknf()).negate(),
                directFeeders, null, shortCircuitNorm, direct.zth20Hz(), Complex.ZERO);

        fillSequenceVoltageProfile(result, direct, null, id, io, ii);
        return result;
    }
}
