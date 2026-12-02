/**
 * Copyright (c) 2022, Jean-Baptiste Heyberger & Geoffroy Jamgotchian
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 * SPDX-License-Identifier: MPL-2.0
 */
package com.powsybl.sc.implementation;

import com.powsybl.iidm.network.Network;
import com.powsybl.openloadflow.network.LfBranch;
import com.powsybl.openloadflow.network.LfBus;
import com.powsybl.openloadflow.network.LfNetwork;
import com.powsybl.sc.extensions.FrequencyType;
import com.powsybl.sc.extensions.ShortCircuitAnalysisType;
import com.powsybl.sc.util.*;
import com.powsybl.shortcircuit.ShortCircuitParameters;
import org.apache.commons.math3.complex.Complex;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.powsybl.sc.util.ShortCircuitHelper.fillInitialVoltages;

/**
 * @author Jean-Baptiste Heyberger <jbheyberger at gmail.com>
 */
public class ShortCircuitBalancedEngine extends AbstractShortCircuitEngine {

    public ShortCircuitBalancedEngine(Network network, ShortCircuitParameters parameters, List<ShortCircuitFault> shortCircuitFaults, ShortCircuitNorm shortCircuitNorm) {
        super(network, parameters, shortCircuitFaults, shortCircuitNorm);
    }

    @Override
    public void run() { //can handle both selective and systematic analysis with one single matrix inversion
        initialVoltages = fillInitialVoltages(lfNetwork, shortCircuitParameters);

        // building a contingency list with all voltage levels
        if (openShortCircuitParameters.getShortCircuitAnalysisType() == ShortCircuitAnalysisType.SYSTEMATIC) {
            buildSystematicList(ShortCircuitFault.ShortCircuitType.TRIPHASED_GROUND);
        }

        buildFaultListsFromInputs();
        List<CalculationLocation> solverLocationList = shortCircuitFaults.stream().map(ShortCircuitFault::getCalculationLocation).toList();

        ImpedanceLinearResolution directResolution50 = runImpedanceLinearResolution(solverLocationList, AdmittanceType.ADM_THEVENIN, FrequencyType.FREQ_50_HZ);
        ImpedanceLinearResolution directResolution20 = runImpedanceLinearResolution(solverLocationList, AdmittanceType.ADM_THEVENIN, FrequencyType.FREQ_20_HZ);

        //Build the ShortCircuit results using the Thevenin computation results
        resultsPerFault.clear();
        shortCircuitFaults.forEach(fault -> {
            switch (fault.getShortCircuitFaultType()) {
                case BUS -> processBusShortCircuitFaults(fault, lfNetwork, directResolution50, directResolution20);
                case BRANCH -> processBranchShortCircuitFaults(fault, lfNetwork, directResolution50, directResolution20);
            }
        });

    }

    /**
     * Computes Id = Eth / (Zth + Zf) for a fault.
     */
    private static Complex computeFaultCurrent(Complex vInit, Complex zth, Complex zf) {
        return vInit.divide(zf.add(zth));
    }

    /**
     * Fills the ShortCircuitResult with delta Voltages used to compute post-fault voltages.
     * Only computed if enabled in the parameters.
     * busToZknf maps each bus number to the Zknf contribution used to derive its delta-V:
     * deltaV(bus) = -Id * zknf(bus).
     */
    private void updateVoltageProfileIfNeeded(ShortCircuitResult res, LfNetwork lfNetwork, Complex id, Map<Integer, Complex> busToZknf) {
        if (!shortCircuitParameters.isWithVoltageResult()) {
            return;
        }
        res.setLfNetwork(lfNetwork);
        res.setTrueVoltageProfileUpdate();

        int nbBuses = lfNetwork.getBuses().size();
        res.createEmptyFortescueVoltageVector(nbBuses);

        for (Map.Entry<Integer, Complex> zd : busToZknf.entrySet()) {
            Complex deltaV = zd.getValue().multiply(id).multiply(-1.);
            res.fillVoltageInFortescueVector(zd.getKey(), deltaV);
        }
    }

    protected void processBusShortCircuitFaults(ShortCircuitFault shortCircuitFault, LfNetwork lfNetwork, ImpedanceLinearResolution directResolution50, ImpedanceLinearResolution directResolution20) {
        String busId = shortCircuitFault.getCalculationLocation().getLfBusInfo();

        LfBus lfBus = lfNetwork.getBusById(busId);
        if (lfBus == null) {
            throw new IllegalStateException("Bus not found: " + busId);
        }

        ImpedanceLinearResolution.ImpedanceLinearResolutionResult linearResolutionResult = directResolution50.getResult(lfBus);
        ImpedanceLinearResolution.ImpedanceLinearResolutionResult linearResolutionResult20 = directResolution20.getResult(lfBus);

        // For each contingency that matches the given bus of the linear resolution we compute:
        // If = Eth / (Zth + Zf) gives:

        // values that does not change for a given bus in input
        Complex vInit = linearResolutionResult.getEth();
        Complex zth = linearResolutionResult.getZthEq();

        Complex zfToGround = shortCircuitFault.getZf().zg();
        Complex id = computeFaultCurrent(vInit, zth, zfToGround);

        // The post-fault voltage values at faulted bus are computed as follow :
        // [Vk_r] = [Vk_r_init] - i_nf_r * [zknf_r] + i_nf_i * [zknf_i]
        // [Vk_i] = [Vk_i_init] - i_nf_r * [zknf_i] - i_nf_i * [zknf_Vr]
        Complex zknf = linearResolutionResult.getZknf();
        Complex dv = id.multiply(zknf).multiply(-1.);
        Complex zth20hz = linearResolutionResult20.getZthEq();

        ShortCircuitResult res = new ShortCircuitResult(shortCircuitFault, lfBus, id, zth, vInit, dv,
                linearResolutionResult.getEqSysFeeders(), shortCircuitNorm, zth20hz);

        updateVoltageProfileIfNeeded(res, lfNetwork, id, linearResolutionResult.getBusToZknf());

        res.updateFeedersResult(shortCircuitParameters, openShortCircuitParameters); // feeders are updated only if voltageUpdate is made
        resultsPerFault.put(shortCircuitFault, res);
    }

    protected void processBranchShortCircuitFaults(ShortCircuitFault shortCircuitFault, LfNetwork lfNetwork,
                                                   ImpedanceLinearResolution directResolution50, ImpedanceLinearResolution directResolution20) {
        String bus1Id = shortCircuitFault.getCalculationLocation().getLfBusInfo();
        String bus2Id = shortCircuitFault.getCalculationLocation().getLfBus2Info();
        LfBranch lfLine = lfNetwork.getBranchById(shortCircuitFault.getElementId());

        LfBus lfBus1 = lfNetwork.getBusById(bus1Id);
        if (lfBus1 == null) {
            throw new IllegalStateException("Bus not found: " + bus1Id);
        }

        ImpedanceLinearResolution.ImpedanceLinearResolutionResult linearResolutionResult50a = directResolution50.getResult(lfBus1);
        ImpedanceLinearResolution.ImpedanceLinearResolutionResult linearResolutionResult20a = directResolution20.getResult(lfBus1);

        LfBus lfBus2 = lfNetwork.getBusById(bus2Id);
        if (lfBus2 == null) {
            throw new IllegalStateException("Bus not found: " + bus2Id);
        }

        // z12 and z22 come from the two-bus result stored on bus1's resolution
        TwoBusImpedanceLinearResolutionResult twoBusResult = findTwoBusResult(linearResolutionResult50a, lfBus2, bus1Id, bus2Id);
        TwoBusImpedanceLinearResolutionResult twoBusResult20 = findTwoBusResult(linearResolutionResult20a, lfBus2, bus1Id, bus2Id);

        Complex vInit1 = linearResolutionResult50a.getEth();
        Complex vInit2 = twoBusResult.getV2();

        Complex zthBus1 = linearResolutionResult50a.getZthEq(); // Z11
        Complex zthBus2 = twoBusResult.getZ22(); // Z22

        double r = shortCircuitFault.getCalculationLocation().getProportionalLocationOnLine() / 100.0;
        double s = 1 - r;

        // Fix me: Following formulae imply that nominalV1 = nominalV2
        // r: proportionFromBus1, s: proportionFromBus2
        // vInit = vInit1 * r + vInit2 * s
        Complex vInit = vInit1.multiply(r).add(vInit2.multiply(s));

        Complex zth = computeBranchFaultZth(linearResolutionResult50a, twoBusResult, lfLine, FrequencyType.FREQ_50_HZ, r);
        Complex zth20hz = computeBranchFaultZth(linearResolutionResult20a, twoBusResult20, lfLine, FrequencyType.FREQ_20_HZ, r);

        Complex zfToGround = shortCircuitFault.getZf().zg();
        Complex id = computeFaultCurrent(vInit, zth, zfToGround);

        // dv = -(s*Zq1 + r*Zq2)*Id
        Complex dv = zthBus1.multiply(s)
                .add(zthBus2.multiply(r))
                .multiply(id.negate());

        ShortCircuitResult res = new ShortCircuitResult(shortCircuitFault, lfBus1, id, zth, vInit, dv,
                linearResolutionResult50a.getEqSysFeeders(), shortCircuitNorm, zth20hz);

        Map<Integer, Complex> combinedBusToZknf = null;
        if (shortCircuitParameters.isWithVoltageResult()) {
            int nbBuses = lfNetwork.getBuses().size();
            combinedBusToZknf = new HashMap<>();
            for (int busNum = 0; busNum < nbBuses; busNum++) {
                Complex zdBus1 = linearResolutionResult50a.getBusToZknf().get(busNum);
                Complex zdBus2 = twoBusResult.getBus2ToZknf().get(busNum);
                combinedBusToZknf.put(busNum, zdBus1.multiply(s).add(zdBus2.multiply(r)));
            }
        }
        updateVoltageProfileIfNeeded(res, lfNetwork, id, combinedBusToZknf);

        res.updateFeedersResult(shortCircuitParameters, openShortCircuitParameters); // feeders are updated only if voltageUpdate is made
        resultsPerFault.put(shortCircuitFault, res);
    }

    private static TwoBusImpedanceLinearResolutionResult findTwoBusResult(
            ImpedanceLinearResolution.ImpedanceLinearResolutionResult resultAtBus1, LfBus lfBus2, String bus1Id, String bus2Id) {
        List<TwoBusImpedanceLinearResolutionResult> twoBusResults =
                resultAtBus1.getTwoBusResults();
        if (twoBusResults == null) {
            throw new IllegalStateException("No two-bus impedance resolution results found for bus: " + bus1Id);
        }
        return twoBusResults.stream()
                .filter(r -> r.getBus2() == lfBus2)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException(
                        "No two-bus impedance resolution result found between bus " + bus1Id + " and bus " + bus2Id));
    }

    private static Complex computeBranchFaultZth(ImpedanceLinearResolution.ImpedanceLinearResolutionResult resultAtBus1,
                                                 TwoBusImpedanceLinearResolutionResult twoBusResult,
                                                 LfBranch line, FrequencyType frequencyType, double r) {
        double s = 1 - r;
        return resultAtBus1.getZthEq().multiply(s * s)
                .add(twoBusResult.getZ22().multiply(r * r))
                .add(twoBusResult.getZ12().multiply(r * s))
                .add(twoBusResult.getZ21().multiply(r * s))
                .add(getLineImpedance(line, frequencyType).multiply(r * s));
    }

    private static Complex getLineImpedance(LfBranch branch, FrequencyType frequencyType) {
        return new Complex(branch.getPiModel().getR(), branch.getPiModel().getX() * frequencyType.getReactanceCoefficient());
    }
}
