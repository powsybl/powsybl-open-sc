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
import com.powsybl.sc.util.TwoBusImpedanceLinearResolutionResult;
import com.powsybl.shortcircuit.ShortCircuitParameters;
import org.apache.commons.math3.complex.Complex;

import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * @author Jean-Baptiste Heyberger <jbheyberger at gmail.com>
 */
public class ShortCircuitUnbalancedEngine extends AbstractShortCircuitEngine {

    public static final Set<ShortCircuitFault.ShortCircuitType> SUPPORTED_FAULT_TYPES = EnumSet.of(
            ShortCircuitFault.ShortCircuitType.SINGLE_PHASE,
            ShortCircuitFault.ShortCircuitType.LINE_TO_LINE_WITH_EARTH_CONNECTION,
            ShortCircuitFault.ShortCircuitType.LINE_TO_LINE_COMMON_SUPPORT);

    private FeedersAtLfNetwork directFeeders;

    private FeedersAtLfNetwork homopolarFeeders;

    public ShortCircuitUnbalancedEngine(Network network, ShortCircuitParameters shortCircuitParameters,
                                        List<ShortCircuitFault> shortCircuitFaults, ShortCircuitNorm shortCircuitNorm) {
        super(network, shortCircuitParameters, shortCircuitFaults, shortCircuitNorm);
    }

    @Override
    public Set<ShortCircuitFault.ShortCircuitType> getSupportedFaultTypes() {
        return SUPPORTED_FAULT_TYPES;
    }

    @Override
    protected ShortCircuitFault.ShortCircuitType getSystematicFaultType() {
        // TODO : could be changed to choose type of systematic default, common support faults are not supported in systematic
        return ShortCircuitFault.ShortCircuitType.SINGLE_PHASE;
    }

    @Override
    protected void computeResults() {
        Map<LfBus, ImpedanceLinearResolutionResult> directResults = getResolutionResultsPerBus(AdmittanceType.ADM_THEVENIN);
        Map<LfBus, ImpedanceLinearResolutionResult> homopolarResults = getResolutionResultsPerBus(AdmittanceType.ADM_THEVENIN_HOMOPOLAR);
        directFeeders = createInjectionFeeders(AdmittanceType.ADM_THEVENIN);
        homopolarFeeders = createInjectionFeeders(AdmittanceType.ADM_THEVENIN_HOMOPOLAR);

        for (ShortCircuitFault fault : shortCircuitFaults) {
            FaultPointThevenin direct = computeTheveninAtFault(fault, directResults, AdmittanceType.ADM_THEVENIN);
            FaultPointThevenin homopolar = computeTheveninAtFault(fault, homopolarResults, AdmittanceType.ADM_THEVENIN_HOMOPOLAR);
            ShortCircuitResult result = switch (fault.getType()) {
                case SINGLE_PHASE -> buildResult(fault, direct, homopolar,
                        new SinglePhaseCalculator(direct.zth(), homopolar.zth(), fault.getZf(), direct.eth()));
                case LINE_TO_LINE_WITH_EARTH_CONNECTION -> buildResult(fault, direct, homopolar,
                        new LineToLineWithEarthConnectionCalculator(direct.zth(), homopolar.zth(), fault.getZf(), direct.eth()));
                case LINE_TO_LINE_COMMON_SUPPORT -> buildCommonSupportResult(fault, direct, homopolar,
                        findTwoBusResult(directResults, fault), findTwoBusResult(homopolarResults, fault));
                default -> throw new IllegalStateException("Unexpected short circuit type: " + fault.getType());
            };
            // TODO : see if update of homopolar feeders are to be updated
            addResult(fault, result);
        }
    }

    private ShortCircuitResult buildResult(ShortCircuitFault fault, FaultPointThevenin direct, FaultPointThevenin homopolar,
                                           AbstractShortCircuitCalculator calculator) {
        calculator.computeCurrents();
        Complex id = calculator.getId();
        Complex io = calculator.getIo();
        Complex ii = calculator.getIi();

        // Vo :
        // [vox]      [ rof  -xof ]   [ iox ]
        // [voy] = -  [ xof   rof ] * [ ioy ]
        Complex dvd = id.multiply(direct.zknf()).negate();
        Complex dvo = io.multiply(homopolar.zknf()).negate();
        Complex dvi = ii.multiply(direct.zknf()).negate();

        ShortCircuitResult result = new ShortCircuitResult(fault, direct.lfBus(),
                id, io, ii,
                direct.zth(), homopolar.zth(), direct.zth(),
                direct.eth(), dvd, dvo, dvi,
                directFeeders, homopolarFeeders, shortCircuitNorm,
                direct.zth20Hz(), homopolar.zth20Hz());

        fillSequenceVoltageProfile(result, direct, homopolar, id, io, ii);
        return result;
    }

    private ShortCircuitResult buildCommonSupportResult(ShortCircuitFault fault, FaultPointThevenin direct, FaultPointThevenin homopolar,
                                                        TwoBusImpedanceLinearResolutionResult directTwoBus,
                                                        TwoBusImpedanceLinearResolutionResult homopolarTwoBus) {
        Complex zdf = direct.zth();
        Complex zof = homopolar.zth();
        Complex v1dInit = direct.eth();
        Complex v2dInit = directTwoBus.getV2();
        LineToLineCommonSupportCalculator calculator = switch (fault.getCommonSupportPhasePair()) {
            case C1_A2 -> new CommonSupportC1A2Calculator(zdf, zof, fault.getZf(), v1dInit, v2dInit, homopolarTwoBus, directTwoBus);
            case C1_B2 -> new CommonSupportC1B2Calculator(zdf, zof, fault.getZf(), v1dInit, v2dInit, homopolarTwoBus, directTwoBus);
            case C1_C2 -> new CommonSupportC1C2Calculator(zdf, zof, fault.getZf(), v1dInit, v2dInit, homopolarTwoBus, directTwoBus);
        };
        calculator.computeCurrents();

        Complex id = calculator.getId();
        Complex io = calculator.getIo();
        Complex ii = calculator.getIi();
        Complex i2d = calculator.getI2d();
        Complex i2o = calculator.getI2o();
        Complex i2i = calculator.getI2i();

        ShortCircuitResult result = new ShortCircuitResult(fault, direct.lfBus(),
                id, io, ii,
                zdf, zof, zdf,
                v1dInit,
                calculator.getVd(), calculator.getVo(), calculator.getVi(),
                directFeeders, homopolarFeeders, shortCircuitNorm,
                i2d, i2o, i2i,
                v2dInit,
                calculator.getV2d(), calculator.getV2o(), calculator.getV2i(),
                directTwoBus.getBus2(), direct.zth20Hz(), homopolar.zth20Hz());

        if (initVoltageProfile(result)) {
            // the voltage deltas are the sum of the contributions of the currents injected at bus 1 and at bus 2
            for (Map.Entry<Integer, Complex> zd : direct.busToZknf().entrySet()) {
                int busNum = zd.getKey();
                Complex zdBus2 = directTwoBus.getBus2ToZknf().get(busNum);
                Complex zoBus = homopolar.busToZknf().get(busNum);
                Complex zoBus2 = homopolarTwoBus.getBus2ToZknf().get(busNum);

                Complex deltaVd = id.multiply(zd.getValue()).add(i2d.multiply(zdBus2)).negate();
                Complex deltaVi = ii.multiply(zd.getValue()).add(i2i.multiply(zdBus2)).negate();
                Complex deltaVo = io.multiply(zoBus).add(i2o.multiply(zoBus2)).negate();
                result.fillVoltageInFortescueVector(busNum, deltaVd, deltaVo, deltaVi);
            }
        }
        return result;
    }
}
