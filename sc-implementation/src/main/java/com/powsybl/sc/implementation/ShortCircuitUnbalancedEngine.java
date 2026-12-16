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
import com.powsybl.sc.extensions.ShortCircuitAnalysisType;
import com.powsybl.sc.util.*;
import com.powsybl.shortcircuit.ShortCircuitParameters;
import org.apache.commons.math3.complex.Complex;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static com.powsybl.sc.util.ShortCircuitHelper.fillInitialVoltages;

/**
 * @author Jean-Baptiste Heyberger <jbheyberger at gmail.com>
 */
public class ShortCircuitUnbalancedEngine extends AbstractShortCircuitEngine {

    private FeedersAtLfNetwork directFeeders;

    private FeedersAtLfNetwork homopolarFeeders;

    public ShortCircuitUnbalancedEngine(Network network, ShortCircuitParameters shortCircuitParameters,
                                        List<ShortCircuitFault> shortCircuitFaults, ShortCircuitNorm shortCircuitNorm) {
        super(network, shortCircuitParameters, shortCircuitFaults, shortCircuitNorm);
    }

    @Override
    public void run() {
        initialVoltages = fillInitialVoltages(lfNetwork, shortCircuitParameters);

        if (openShortCircuitParameters.getShortCircuitAnalysisType() == ShortCircuitAnalysisType.SYSTEMATIC) {
            buildSystematicList(ShortCircuitFault.ShortCircuitType.SINGLE_PHASE); // TODO : by default it is single-phase, could be changed to choose type of systematic default
            // Line-to-line common support faults will not be supported yet in systematic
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

        directFeeders = createInjectionFeeders(AdmittanceType.ADM_THEVENIN);
        homopolarFeeders = createInjectionFeeders(AdmittanceType.ADM_THEVENIN_HOMOPOLAR);

        //Build the ShortCircuit results using the linear resolution computation results
        resultsPerFault.clear();
        processAdmittanceLinearResolutionResults(lfNetwork, directResolution, homopolarResolution, ShortCircuitFault.ShortCircuitType.SINGLE_PHASE);
        processAdmittanceLinearResolutionResults(lfNetwork, directResolution, homopolarResolution, ShortCircuitFault.ShortCircuitType.LINE_TO_LINE);
        processAdmittanceLinearResolutionResults(lfNetwork, directResolution, homopolarResolution, ShortCircuitFault.ShortCircuitType.LINE_TO_LINE_WITH_EARTH_CONNECTION);
        processAdmittanceLinearResolutionResults(lfNetwork, directResolution, homopolarResolution, ShortCircuitFault.ShortCircuitType.LINE_TO_LINE_COMMON_SUPPORT);
    }

    public void processAdmittanceLinearResolutionResults(LfNetwork lfNetwork, ImpedanceLinearResolution directResolution,
                                                         ImpedanceLinearResolution homopolarResolution, ShortCircuitFault.ShortCircuitType shortCircuitType) {

        for (Map.Entry<LfBus, ImpedanceLinearResolutionResult> entry
                : directResolution.results.entrySet()) {

            LfBus lfBus = entry.getKey();
            ImpedanceLinearResolutionResult directResult = entry.getValue();

            ImpedanceLinearResolutionResult homopolarResult =
                    homopolarResolution.results.get(lfBus);
            LfBus lfBus1 = directResult.getBus();

            List<ShortCircuitFault> matchingFaultsAtBus1 = new ArrayList<>(); //We build a list of all faults with bus1 matching with bus1 of ImpedanceLinearResolutionResult

            for (ShortCircuitFault scfe : shortCircuitFaults) {
                if (lfBus1.getId().equals(scfe.getCalculationLocation().getLfBusInfo()) && scfe.getType() == shortCircuitType) {
                    matchingFaultsAtBus1.add(scfe);
                }
            }

            Complex v1dInit = directResult.getEth();
            Complex zdf = directResult.getZthEq();
            Complex zof = homopolarResult.getZthEq();

            for (ShortCircuitFault scf : matchingFaultsAtBus1) {

                Complex io;
                Complex id;
                Complex ii;

                ShortCircuitResult res;

                if (shortCircuitType == ShortCircuitFault.ShortCircuitType.SINGLE_PHASE
                        || shortCircuitType == ShortCircuitFault.ShortCircuitType.LINE_TO_LINE
                        || shortCircuitType == ShortCircuitFault.ShortCircuitType.LINE_TO_LINE_WITH_EARTH_CONNECTION) {
                    if (shortCircuitType == ShortCircuitFault.ShortCircuitType.SINGLE_PHASE) {
                        SinglePhaseCalculator singlePhaseCalculator = new SinglePhaseCalculator(zdf, zof, scf.getZf(), v1dInit);
                        singlePhaseCalculator.computeCurrents();

                        io = singlePhaseCalculator.getIo();
                        id = singlePhaseCalculator.getId();
                        ii = singlePhaseCalculator.getIi();

                    } else if (shortCircuitType == ShortCircuitFault.ShortCircuitType.LINE_TO_LINE) {
                        LineToLineCalculator lineToLineCalculator = new LineToLineCalculator(zdf, zof, scf.getZf(), v1dInit);
                        lineToLineCalculator.computeCurrents();

                        io = lineToLineCalculator.getIo();
                        id = lineToLineCalculator.getId();
                        ii = lineToLineCalculator.getIi();
                    } else {
                        LineToLineWithEarthConnectionCalculator lineToLineWithEarthCalculator = new LineToLineWithEarthConnectionCalculator(zdf, zof, scf.getZf(), v1dInit);
                        lineToLineWithEarthCalculator.computeCurrents();

                        io = lineToLineWithEarthCalculator.getIo();
                        id = lineToLineWithEarthCalculator.getId();
                        ii = lineToLineWithEarthCalculator.getIi();
                    }

                    res = buildUnbalancedResult(id, io, ii, zdf, zof,
                            directResult, homopolarResult,
                            scf, lfBus1, v1dInit, lfNetwork);
                    // feeders are updated only if voltageUpdate is made. TODO : see if update of homopolar feeders are to be updated
                    res.updateFeedersResult(shortCircuitParameters, openShortCircuitParameters);
                    resultsPerFault.put(scf, res);

                } else if (shortCircuitType == ShortCircuitFault.ShortCircuitType.LINE_TO_LINE_COMMON_SUPPORT) {

                    int numCommonSupportResult = 0;
                    TwoBusImpedanceLinearResolutionResult commonSupportHomoResult;
                    for (TwoBusImpedanceLinearResolutionResult commonSupportDirectResult : directResult.getTwoBusResults()) {
                        commonSupportHomoResult = homopolarResult.getTwoBusResults().get(numCommonSupportResult);
                        numCommonSupportResult++;

                        LfBus lfBus2 = commonSupportDirectResult.getBus2();
                        if (lfBus2.getId().equals(scf.getCalculationLocation().getLfBus2Info())) {

                            Complex zo12 = commonSupportHomoResult.getZ12();
                            Complex zo22 = commonSupportHomoResult.getZ22();
                            Complex zo21 = commonSupportHomoResult.getZ21();

                            Complex zd12 = commonSupportDirectResult.getZ12();
                            Complex zd22 = commonSupportDirectResult.getZ22();
                            Complex zd21 = commonSupportDirectResult.getZ21();

                            LineToLineCommonSupportCalculator commonSupportCalculator;
                            if (scf.getCommonSupportPhasePair() == ShortCircuitFault.CommonSupportPhasePair.C1_A2) {
                                commonSupportCalculator = new CommonSupportC1A2Calculator(zdf, zof, scf.getZf(), v1dInit, commonSupportDirectResult.getV2(),
                                        zo12, zo22, zo21,
                                        zd12, zd22, zd21);
                            } else if (scf.getCommonSupportPhasePair() == ShortCircuitFault.CommonSupportPhasePair.C1_B2) {
                                commonSupportCalculator = new CommonSupportC1B2Calculator(zdf, zof, scf.getZf(), v1dInit, commonSupportDirectResult.getV2(),
                                        zo12, zo22, zo21,
                                        zd12, zd22, zd21);
                            } else if (scf.getCommonSupportPhasePair() == ShortCircuitFault.CommonSupportPhasePair.C1_C2) {
                                commonSupportCalculator = new CommonSupportC1C2Calculator(zdf, zof, scf.getZf(), v1dInit, commonSupportDirectResult.getV2(),
                                        zo12, zo22, zo21,
                                        zd12, zd22, zd21);
                            } else {
                                throw new IllegalArgumentException(" short circuit fault of type : " + scf.getCommonSupportPhasePair() + " not yet handled");
                            }

                            Complex v2dInit = commonSupportDirectResult.getV2();

                            res = buildUnbalancedCommonSuppportResult(commonSupportCalculator.getId(), commonSupportCalculator.getIo(), commonSupportCalculator.getIi(),
                                    commonSupportCalculator.getI2d(), commonSupportCalculator.getI2o(), commonSupportCalculator.getI2i(),
                                    commonSupportCalculator.getVd(), commonSupportCalculator.getVo(), commonSupportCalculator.getVi(),
                                    commonSupportCalculator.getV2d(), commonSupportCalculator.getV2o(), commonSupportCalculator.getV2i(),
                                    zdf, zof,
                                    directResult, homopolarResult, scf,
                                    lfBus1, v1dInit, lfNetwork,
                                    lfBus2, v2dInit, commonSupportDirectResult, commonSupportHomoResult);
                            // feeders are updated only if voltageUpdate is made. TODO : see if update of homopolar feeders are to be updated
                            res.updateFeedersResult(shortCircuitParameters, openShortCircuitParameters);
                            resultsPerFault.put(scf, res);

                        } else {
                            throw new IllegalArgumentException(" Post-processing of short circuit type = " + shortCircuitType + "not yet implemented");
                        }
                    }
                }
            }
        }
    }

    public ShortCircuitResult buildUnbalancedResult(Complex id, Complex io, Complex ii, Complex zdf, Complex zof,
                                                    ImpedanceLinearResolutionResult directResult,
                                                    ImpedanceLinearResolutionResult homopolarResult,
                                                    ShortCircuitFault scf, LfBus lfBus1, Complex v1dInit,
                                                    LfNetwork lfNetwork) {
        //get the voltage vectors
        // Vo :
        // [vox]      [ rof  -xof ]   [ iox ]
        // [voy] = -  [ xof   rof ] * [ ioy ]

        Complex vo = zof.multiply(io).multiply(-1.);
        Complex vd = zdf.multiply(id).multiply(-1.);
        Complex vi = zdf.multiply(ii).multiply(-1.);

        //record the results
        ShortCircuitResult res = new ShortCircuitResult(scf, lfBus1,
                id, io, ii,
                zdf, zof, zdf,
                v1dInit, vd, vo, vi,
                directFeeders, homopolarFeeders, shortCircuitNorm,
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

                //direct
                Complex zdBus = zd.getValue();
                Complex deltaVd = zdBus.multiply(id).multiply(-1);

                //inverse
                Complex deltaVi = zdBus.multiply(ii).multiply(-1);

                //homopolar
                Complex zo = homopolarResult.getBusToZknf().get(busNum);
                Complex deltaVo = zo.multiply(io).multiply(-1);

                //System.out.println(" dVth(" + vdr.getKey() + ") = " + edVr + " + j(" + edVi + ")");

                res.fillVoltageInFortescueVector(busNum, deltaVd, deltaVo, deltaVi);
            }
        }

        return res;
    }

    public ShortCircuitResult buildUnbalancedCommonSuppportResult(Complex id, Complex io, Complex ii, Complex i2d, Complex i2o, Complex i2i,
                                                                  Complex dvd, Complex dvo, Complex dvi, Complex dv2d, Complex dv2o, Complex dv2i, Complex zdf, Complex zof,
                                                                  ImpedanceLinearResolutionResult directResult,
                                                                  ImpedanceLinearResolutionResult homopolarResult, ShortCircuitFault scf,
                                                                  LfBus lfBus1, Complex v1dInit, LfNetwork lfNetwork,
                                                                  LfBus lfBus2, Complex v2dInit,
                                                                  TwoBusImpedanceLinearResolutionResult commonSupportDirectResult,
                                                                  TwoBusImpedanceLinearResolutionResult commonSupportHomoResult) {

        //record the results
        ShortCircuitResult res = new ShortCircuitResult(scf, lfBus1,
                id, io, ii,
                zdf, zof, zdf,
                v1dInit,
                dvd, dvo, dvi,
                directFeeders, homopolarFeeders, shortCircuitNorm,
                i2d, i2o, i2i,
                v2dInit,
                dv2d, dv2o, dv2i,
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
                Complex zdBus2 = commonSupportDirectResult.getBus2ToZknf().get(busNum);
                Complex deltaVd = id.multiply(zd.getValue()).add(i2d.multiply(zdBus2)).multiply(-1);

                //inverse
                Complex deltaVi = ii.multiply(zd.getValue()).add(i2i.multiply(zdBus2)).multiply(-1);

                //homopolar
                Complex zoBus = homopolarResult.getBusToZknf().get(busNum);
                Complex zoBus2 = commonSupportHomoResult.getBus2ToZknf().get(busNum);

                Complex deltaVo = io.multiply(zoBus).add(i2o.multiply(zoBus2)).multiply(-1);

                res.fillVoltageInFortescueVector(busNum, deltaVd, deltaVo, deltaVi);
            }
        }

        return res;
    }
}
