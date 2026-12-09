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
import com.powsybl.openloadflow.network.LfNetwork;
import com.powsybl.sc.extensions.ScFortescueValue;
import com.powsybl.sc.extensions.ShortCircuitAnalysisType;
import com.powsybl.sc.util.*;
import com.powsybl.shortcircuit.ShortCircuitParameters;
import org.apache.commons.math3.complex.Complex;

import java.util.List;
import java.util.Map;

import static com.powsybl.sc.util.ShortCircuitHelper.fillInitialVoltages;

/**
 * @author Jean-Baptiste Heyberger <jbheyberger at gmail.com>
 */
public class ShortCircuitUnbalancedEngine extends AbstractShortCircuitEngine {

    public ShortCircuitUnbalancedEngine(Network network, ShortCircuitParameters shortCircuitParameters,
                                        List<ShortCircuitFault> shortCircuitFaults, ShortCircuitNorm shortCircuitNorm) {
        super(network, shortCircuitParameters, shortCircuitFaults, shortCircuitNorm);
    }

    @Override
    public void run() {
        initialVoltages = fillInitialVoltages(lfNetwork, shortCircuitParameters);

        if (openShortCircuitParameters.getShortCircuitAnalysisType() == ShortCircuitAnalysisType.SYSTEMATIC) {
            buildSystematicList(ShortCircuitFault.ShortCircuitType.MONOPHASED); // TODO : by default it is monophased, could be changed to choose type of systematic default
            // Biphased common support faults will not be supported yet in systematic
        }

        // We handle a pre-treatement of faults given in input:
        // - filtering of some inconsistencies on the bus identification
        // - addition of info in each fault to ease the identification in LfNetwork of iidm info
        buildFaultListsFromInputs();
        List<CalculationLocation> solverLocationList = shortCircuitFaults.stream().map(ShortCircuitFault::getCalculationLocation).toList();

        ImpedanceLinearResolution directResolution = new ImpedanceLinearResolution(
                network,
                lfNetwork,
                solverLocationList,
                initialVoltages,
                AdmittanceType.ADM_THEVENIN,
                shortCircuitParameters);
        ImpedanceLinearResolution homopolarResolution = new ImpedanceLinearResolution(
                network,
                lfNetwork,
                solverLocationList,
                initialVoltages,
                AdmittanceType.ADM_THEVENIN_HOMOPOLAR,
                shortCircuitParameters);

        directResolution.run();
        homopolarResolution.run();

        //Build the ShortCircuit results using the linear resolution computation results
        resultsPerFault.clear();
        processAdmittanceLinearResolutionResults(lfNetwork, directResolution, homopolarResolution);
    }

    public void processAdmittanceLinearResolutionResults(LfNetwork lfNetwork, ImpedanceLinearResolution directResolution,
                                                         ImpedanceLinearResolution homopolarResolution) {
        for (ShortCircuitFault scf : shortCircuitFaults) {
            String busId = scf.getCalculationLocation().getLfBusInfo();
            LfBus lfBus = busId != null ? lfNetwork.getBusById(busId) : null;
            ImpedanceLinearResolution.ImpedanceLinearResolutionResult directResult = lfBus != null ? directResolution.results.get(lfBus) : null;
            if (directResult == null) {
                continue; // fault bus not found in the linear resolution: no result for this fault
            }
            BusResults busResults = new BusResults(lfBus, directResult, homopolarResolution.results.get(lfBus));

            switch (scf.getType()) {
                case MONOPHASED, BIPHASED, BIPHASED_GROUND -> processSingleBusFault(lfNetwork, scf, scf.getType(), busResults);
                case BIPHASED_COMMON_SUPPORT -> processBiphasedCommonSupportFault(lfNetwork, scf, busResults);
                default -> {
                    // other fault types are not handled by the unbalanced engine
                }
            }
        }
    }

    private void processSingleBusFault(LfNetwork lfNetwork, ShortCircuitFault scf, ShortCircuitFault.ShortCircuitType shortCircuitType,
                                       BusResults busResults) {
        AbstractShortCircuitCalculator calculator = createSingleBusCalculator(scf, shortCircuitType, busResults);
        calculator.computeCurrents();

        ShortCircuitResult res = buildUnbalancedResult(calculator.getIFortescue(), busResults.zFortescue(),
                busResults.direct(), busResults.homopolar(),
                scf, busResults.lfBus(), busResults.v1dInit(), lfNetwork);
        // feeders are updated only if voltageUpdate is made. TODO : see if update of homopolar feeders are to be updated
        res.updateFeedersResult(shortCircuitParameters, openShortCircuitParameters);
        resultsPerFault.put(scf, res);
    }

    private static AbstractShortCircuitCalculator createSingleBusCalculator(ShortCircuitFault scf, ShortCircuitFault.ShortCircuitType shortCircuitType,
                                                                            BusResults busResults) {
        Complex zdf = busResults.zdf();
        Complex zof = busResults.zof();
        Complex v1dInit = busResults.v1dInit();
        return switch (shortCircuitType) {
            case MONOPHASED -> new MonophasedShortCircuitCalculator(zdf, zof, scf.getZf(), v1dInit);
            case BIPHASED -> new BiphasedShortCircuitCalculator(zdf, zof, scf.getZf(), v1dInit);
            case BIPHASED_GROUND -> new BiphasedGroundShortCircuitCalculator(zdf, zof, scf.getZf(), v1dInit);
            default -> throw new IllegalArgumentException(" Post-processing of short circuit type = " + shortCircuitType + " not yet implemented");
        };
    }

    private void processBiphasedCommonSupportFault(LfNetwork lfNetwork, ShortCircuitFault scf, BusResults busResults) {
        List<TwoBusImpedanceLinearResolutionResult> directTwoBusResults = busResults.direct().getTwoBusResults();
        List<TwoBusImpedanceLinearResolutionResult> homopolarTwoBusResults = busResults.homopolar().getTwoBusResults();

        for (int i = 0; i < directTwoBusResults.size(); i++) {
            TwoBusImpedanceLinearResolutionResult biphasedDirectResult = directTwoBusResults.get(i);
            TwoBusImpedanceLinearResolutionResult biphasedHomopolarResult = homopolarTwoBusResults.get(i);

            LfBus lfBus2 = biphasedDirectResult.getBus2();
            if (!lfBus2.getId().equals(scf.getCalculationLocation().getLfBus2Info())) {
                throw new IllegalArgumentException(" Post-processing of short circuit type = "
                        + ShortCircuitFault.ShortCircuitType.BIPHASED_COMMON_SUPPORT + "not yet implemented");
            }

            BiphasedCommonSupportShortCircuitCalculator biCsSc = createBiphasedCommonSupportCalculator(scf, busResults,
                    biphasedDirectResult, biphasedHomopolarResult);

            ScFortescueValue i2Fortescue = biCsSc.getI2Fortescue();
            ScFortescueValue dvFortescue = biCsSc.getVFortescue();
            ScFortescueValue dv2Fortescue = biCsSc.getV2Fortescue();

            ShortCircuitResult res = buildUnbalancedCommunSuppportResult(biCsSc.getIFortescue(),
                    i2Fortescue,
                    dvFortescue,
                    dv2Fortescue,
                    busResults.zFortescue(),
                    busResults.direct(), busResults.homopolar(), scf,
                    busResults.lfBus(), busResults.v1dInit(), lfNetwork,
                    lfBus2, biphasedDirectResult.getV2(), biphasedDirectResult, biphasedHomopolarResult);
            // feeders are updated only if voltageUpdate is made. TODO : see if update of homopolar feeders are to be updated
            res.updateFeedersResult(shortCircuitParameters, openShortCircuitParameters);
            resultsPerFault.put(scf, res);
        }
    }

    private static BiphasedCommonSupportShortCircuitCalculator createBiphasedCommonSupportCalculator(ShortCircuitFault scf, BusResults busResults,
                                                                                                     TwoBusImpedanceLinearResolutionResult direct,
                                                                                                     TwoBusImpedanceLinearResolutionResult homopolar) {
        Complex zdf = busResults.zdf();
        Complex zof = busResults.zof();
        Complex v1dInit = busResults.v1dInit();
        Complex v2dInit = direct.getV2();
        return switch (scf.getBiphasedType()) {
            case C1_A2 -> new BiphasedC1A2Calculator(zdf, zof, scf.getZf(), v1dInit, v2dInit,
                    direct, homopolar);
            case C1_B2 -> new BiphasedC1B2Calculator(zdf, zof, scf.getZf(), v1dInit, v2dInit,
                    direct, homopolar);
            case C1_C2 -> new BiphasedC1C2Calculator(zdf, zof, scf.getZf(), v1dInit, v2dInit,
                    direct, homopolar);
        };
    }

    public ShortCircuitResult buildUnbalancedResult(ScFortescueValue iFortescue, ScFortescueValue zFortescue,
                                                    ImpedanceLinearResolution.ImpedanceLinearResolutionResult directResult,
                                                    ImpedanceLinearResolution.ImpedanceLinearResolutionResult homopolarResult,
                                                    ShortCircuitFault scf, LfBus lfBus1, Complex v1dInit,
                                                    LfNetwork lfNetwork) {
        //get the voltage vectors
        // Vo :
        // [vox]      [ rof  -xof ]   [ iox ]
        // [voy] = -  [ xof   rof ] * [ ioy ]

        ScFortescueValue dvFortescue = zFortescue.multiply(iFortescue).multiply(-1.);

        //record the results
        FeedersAtNetwork equationSystemFeedersDirect = directResult.getEqSysFeeders();
        FeedersAtNetwork equationSystemFeedersHomopolar = homopolarResult.getEqSysFeeders();

        ShortCircuitResult res = new ShortCircuitResult(scf, lfBus1,
                iFortescue,
                zFortescue,
                v1dInit, dvFortescue,
                equationSystemFeedersDirect, equationSystemFeedersHomopolar, shortCircuitNorm,
                directResult.getZthEq20Hz(), homopolarResult.getZthEq20Hz());

        if (shortCircuitParameters.isWithVoltageResult()) {
            res.setLfNetwork(lfNetwork);
            res.setTrueVoltageProfileUpdate();
            // The post-fault voltage values for the network buses are computed as follow :
            // [ Vof ] = -inv(Yo) * M * [ Iof ]
            // [ Vdf ] = -inv(Yd) * M * [ Idf ] + [ V(init) ]
            // [ Vif ] = -inv(Yd) * M * [ Iif ]
            // dMo = inv(Yo) * M
            // dMd = inv(Yd) * M

            int nbBuses = lfNetwork.getBuses().size();
            res.createEmptyFortescueVoltageVector(nbBuses);

            for (Map.Entry<Integer, Complex> zd : directResult.getBusToZknf().entrySet()) {
                int busNum = zd.getKey();

                Complex zdBus = zd.getValue();
                Complex zo = homopolarResult.getBusToZknf().get(busNum);
                //System.out.println(" dVth(" + vdr.getKey() + ") = " + edVr + " + j(" + edVi + ")");
                ScFortescueValue zBusFortescue = new ScFortescueValue(zdBus, zdBus, zo);
                ScFortescueValue deltaVFort = zBusFortescue.multiply(iFortescue).multiply(-1);

                res.fillVoltageInFortescueVector(busNum, deltaVFort);
            }
        }

        return res;
    }

    public ShortCircuitResult buildUnbalancedCommunSuppportResult(ScFortescueValue iFortescue, ScFortescueValue i2Fortescue,
                                                                  ScFortescueValue dvFortescue, ScFortescueValue dv2Fortescue, ScFortescueValue zFortescue,
                                                                  ImpedanceLinearResolution.ImpedanceLinearResolutionResult directResult,
                                                                  ImpedanceLinearResolution.ImpedanceLinearResolutionResult homopolarResult, ShortCircuitFault scf,
                                                                  LfBus lfBus1, Complex v1dInit, LfNetwork lfNetwork,
                                                                  LfBus lfBus2, Complex v2dInit,
                                                                  TwoBusImpedanceLinearResolutionResult biphasedDirectResult,
                                                                  TwoBusImpedanceLinearResolutionResult biphasedHomopolarResult) {

        //record the results
        FeedersAtNetwork equationSystemFeedersDirect = directResult.getEqSysFeeders();
        FeedersAtNetwork equationSystemFeedersHomopolar = homopolarResult.getEqSysFeeders();

        ShortCircuitResult res = new ShortCircuitResult(scf, lfBus1,
                iFortescue,
                zFortescue,
                v1dInit,
                dvFortescue,
                equationSystemFeedersDirect, equationSystemFeedersHomopolar, shortCircuitNorm,
                i2Fortescue,
                v2dInit,
                dv2Fortescue,
                lfBus2, directResult.getZthEq20Hz(), homopolarResult.getZthEq20Hz());

        if (shortCircuitParameters.isWithVoltageResult()) {
            res.setLfNetwork(lfNetwork);
            res.setTrueVoltageProfileUpdate();
            // The post-fault voltage values for the network buses are computed as follow :
            // [ Vof ] = -inv(Yo) * M * [ Iof ]
            // [ Vdf ] = -inv(Yd) * M * [ Idf ] + [ V(init) ]
            // [ Vif ] = -inv(Yd) * M * [ Iif ]
            // dMo = inv(Yo) * M
            // dMd = inv(Yd) * M

            int nbBuses = lfNetwork.getBuses().size();
            res.createEmptyFortescueVoltageVector(nbBuses);

            for (Map.Entry<Integer, Complex> zd : directResult.getBusToZknf().entrySet()) {
                int busNum = zd.getKey();

                //direct
                Complex zdBus2 = biphasedDirectResult.getBus2ToZknf().get(busNum);
                Complex zoBus = homopolarResult.getBusToZknf().get(busNum);
                Complex zoBus2 = biphasedHomopolarResult.getBus2ToZknf().get(busNum);

                ScFortescueValue zBusFortescue = new ScFortescueValue(zd.getValue(), zd.getValue(), zoBus);
                ScFortescueValue zBus2Fortescue = new ScFortescueValue(zdBus2, zdBus2, zoBus2);
                ScFortescueValue deltaVFort = iFortescue.multiply(zBusFortescue).add(i2Fortescue.multiply(zBus2Fortescue)).multiply(-1);

                res.fillVoltageInFortescueVector(busNum, deltaVFort);
            }
        }

        return res;
    }
}
