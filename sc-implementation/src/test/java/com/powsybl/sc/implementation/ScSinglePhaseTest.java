/**
 * Copyright (c) 2022, Jean-Baptiste Heyberger & Geoffroy Jamgotchian
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 * SPDX-License-Identifier: MPL-2.0
 */
package com.powsybl.sc.implementation;

import com.powsybl.computation.ComputationManager;
import com.powsybl.computation.local.LocalComputationManager;
import com.powsybl.iidm.network.*;
import com.powsybl.iidm.network.extensions.GeneratorFortescueAdder;
import com.powsybl.iidm.network.extensions.GeneratorShortCircuitAdder;
import com.powsybl.iidm.network.extensions.LineFortescueAdder;
import com.powsybl.iidm.network.regulation.RegulationMode;
import com.powsybl.loadflow.LoadFlow;
import com.powsybl.loadflow.LoadFlowParameters;
import com.powsybl.sc.extensions.GeneratorFortescueTypeAdder;
import com.powsybl.sc.extensions.OpenShortCircuitParameters;
import com.powsybl.sc.util.CalculationLocation;
import com.powsybl.sc.util.ReferenceNetwork;
import com.powsybl.shortcircuit.*;
import org.apache.commons.math3.complex.Complex;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.*;

import static com.powsybl.sc.extensions.ShortCircuitConstants.CURRENT_EPSILON_PU;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * @author Jean-Baptiste Heyberger <jbheyberger at gmail.com>
 */
public class ScSinglePhaseTest {

    private LoadFlowParameters loadFlowParameters;
    private ShortCircuitParameters scp;

    @BeforeEach
    void setUp() {
        loadFlowParameters = new LoadFlowParameters().setTwtSplitShuntAdmittance(true);
        scp = new ShortCircuitParameters();
        OpenShortCircuitParameters openScParameters = new OpenShortCircuitParameters().setLoadFlowParameters(loadFlowParameters);
        scp.addExtension(OpenShortCircuitParameters.class, openScParameters);
    }

    @Test
    void shortCircuitSinglePhase6NodesIec9094() {

        Network network = ReferenceNetwork.create6NodesIec9094();

        List<ShortCircuitFault> faultList = List.of(createZeroImpedanceSinglePhaseFault("sc1", "B3"));
        ShortCircuitNormIec shortCircuitNormIec = new ShortCircuitNormIec();
        ShortCircuitUnbalancedEngine scbEngine = new ShortCircuitUnbalancedEngine(network, scp, faultList, shortCircuitNormIec);

        scbEngine.run();
        List<Double> val = new ArrayList<>();
        for (Map.Entry<ShortCircuitFault, ShortCircuitResult> res : scbEngine.resultsPerFault.entrySet()) {
            val.add(res.getValue().getIk().abs());
        }

        // here Icc = 1/sqrt(3)*Eth(pu)/Zth(pu100)*Sb100/Vb*1000
        // and I"k = sqrt(3) * cmax * Un /(Zeq) and expected I"k = 35.64 kA with some approximations on the impedance values
        assertEquals(35.70435548244156, val.getFirst(), 0.00001);

    }

    @Test
    void shortCircuitSinglePhase8NodesIEC9094() {

        Network network = ReferenceNetwork.create8NodesIEC9094();

        ShortCircuitFault sc1 = createZeroImpedanceSinglePhaseFault("sc1", "B2");
        ShortCircuitFault sc2 = createZeroImpedanceSinglePhaseFault("sc2", "B3");
        ShortCircuitFault sc3 = createZeroImpedanceSinglePhaseFault("sc3", "B4");
        ShortCircuitFault sc4 = createZeroImpedanceSinglePhaseFault("sc4", "B5");

        // additional faults
        ShortCircuitFaultImpedance scz = new ShortCircuitFaultImpedance(Complex.ZERO);
        ShortCircuitFault sc5 = new ShortCircuitFault(new CalculationLocation("B2"), "sc5", "B2", scz, ShortCircuitFault.ShortCircuitType.LINE_TO_LINE);
        ShortCircuitFault sc6 = new ShortCircuitFault(new CalculationLocation("B3"), "sc6", "B3", scz, ShortCircuitFault.ShortCircuitType.LINE_TO_LINE_WITH_EARTH_CONNECTION);

        // additional faults with fault impedance
        Complex zFault2 = new Complex(0.0004, 0.0001);
        ShortCircuitFaultImpedance scz2 = new ShortCircuitFaultImpedance(zFault2, zFault2.multiply(3.), zFault2.multiply(4.));
        ShortCircuitFault sc7 = new ShortCircuitFault(new CalculationLocation("B2"), "sc5z", "B2", scz2, ShortCircuitFault.ShortCircuitType.LINE_TO_LINE);
        ShortCircuitFault sc8 = new ShortCircuitFault(new CalculationLocation("B3"), "sc6z", "B3", scz2, ShortCircuitFault.ShortCircuitType.LINE_TO_LINE_WITH_EARTH_CONNECTION);

        ShortCircuitNormIec shortCircuitNormIec = new ShortCircuitNormIec();
        ShortCircuitUnbalancedEngine scbEngine = new ShortCircuitUnbalancedEngine(network, scp, List.of(sc1, sc2, sc3, sc4, sc6, sc8), shortCircuitNormIec);
        scbEngine.run();
        // LINE_TO_LINE faults do not use the homopolar network, they are computed by the balanced engine
        ShortCircuitBalancedEngine lineToLineEngine = new ShortCircuitBalancedEngine(network, scp, List.of(sc5, sc7), shortCircuitNormIec);
        lineToLineEngine.run();

        Map<String, Double> values = new HashMap<>();
        for (AbstractShortCircuitEngine engine : List.of(scbEngine, lineToLineEngine)) {
            for (Map.Entry<ShortCircuitFault, ShortCircuitResult> res : engine.getResultsPerFault().entrySet()) {
                values.put(res.getKey().getFaultId(), res.getValue().getIk().abs());
            }
        }

        //I"k = sqrt(3) * cmax * Un /(Zeq)
        assertEquals(15.9722, values.get("sc1"), 0.00001); // bus 2 : expected doc value : 15.9722 kA
        assertEquals(10.410558286260768, values.get("sc2"), 0.00001); // bus 3 : expected doc value : 10.4106 kA
        assertEquals(9.049787523396647, values.get("sc3"), 0.00001); // bus 4 : expected doc value : 9.0498 kA
        assertEquals(17.0452, values.get("sc4"), 0.00001); // bus 5 : expected doc value : 17.0452 kA

        // test to check that non-single-phase faults does not have an impact on single-phase results
        assertEquals(27.524923816893264, values.get("sc5"), 0.00001); // LINE_TO_LINE not in ref doc
        assertEquals(7.078052952491013, values.get("sc6"), 0.00001); // LINE_TO_LINE not in ref doc

        assertEquals(27.215335984438305, values.get("sc5z"), 0.00001);
        assertEquals(7.076191397298427, values.get("sc6z"), 0.00001);

    }

    @Test
    void shortCircuitProviderIecTestNetworkSinglePhase() {

        Network network = ReferenceNetwork.create8NodesIEC9094();

        ShortCircuitAnalysisProvider provider = new OpenShortCircuitProvider(new ShortCircuitNormNone());
        ComputationManager cm = LocalComputationManager.getDefault();
        scp.setStudyType(StudyType.SUB_TRANSIENT);

        List<Fault> faults = new ArrayList<>();
        BusFault bf1 = new BusFault("F1", "B2", 0., 0., Fault.ConnectionType.SERIES, Fault.FaultType.SINGLE_PHASE);
        faults.add(bf1);

        BusFault bf2 = new BusFault("F2", "B2", 0.0001, 0.0002, Fault.ConnectionType.SERIES, Fault.FaultType.SINGLE_PHASE);
        faults.add(bf2);

        ShortCircuitAnalysisResult scar = provider.run(network, faults, scp, cm, Collections.emptyList()).join();

        List<FaultResult> frs = scar.getFaultResults();
        MagnitudeFaultResult magnitudeFaultResult = (MagnitudeFaultResult) frs.get(0);
        assertEquals(14548.104511643936, magnitudeFaultResult.getCurrent(), 0.01);

        MagnitudeFaultResult magnitudeFaultResult2 = (MagnitudeFaultResult) frs.get(1);
        assertEquals(14547.41203991965, magnitudeFaultResult2.getCurrent(), 0.01);

    }

    @Test
    void computeIoTestNew() {
        Network network = createGiard(NetworkFactory.findDefault());

        LoadFlow.run(network, loadFlowParameters);

        network.getGenerator("GB").newExtension(GeneratorFortescueAdder.class)
                .withGrounded(true)
                .withXz(130) // initialized with subtransXd by default
                .withRz(0)
                .withRn(0)
                .withXn(0)
                .add();

        network.getGenerator("GB").newExtension(GeneratorFortescueTypeAdder.class)
                .add();

        ShortCircuitFault sc1 = new ShortCircuitFault(new CalculationLocation("BP"), "sc1", "BP", new ShortCircuitFaultImpedance(Complex.ZERO), ShortCircuitFault.ShortCircuitType.SINGLE_PHASE);
        List<ShortCircuitFault> faultList = List.of(sc1);

        scp.setInitialVoltageProfileMode(InitialVoltageProfileMode.PREVIOUS_VALUE);
        ShortCircuitUnbalancedEngine scunbEngine = new ShortCircuitUnbalancedEngine(network, scp, faultList, new ShortCircuitNormNone());

        scunbEngine.run();

        //assertEquals(2.8286512112174034, scunbEngine.results.get(sc1).getIox() / Math.sqrt(3), 0.000001); // results changed with modification of input data
        //assertEquals(1.6331225382399293, scunbEngine.results.get(sc1).getIoy() / Math.sqrt(3), 0.000001);
        assertEquals(2.7099928109273916, scunbEngine.resultsPerFault.get(sc1).getIo().getReal() / Math.sqrt(3), CURRENT_EPSILON_PU);
        assertEquals(1.5646150788908801, scunbEngine.resultsPerFault.get(sc1).getIo().getImaginary() / Math.sqrt(3), CURRENT_EPSILON_PU);

    }

    private static ShortCircuitFault createZeroImpedanceSinglePhaseFault(String id, String busId) {
        return new ShortCircuitFault(new CalculationLocation(busId), id, busId, new ShortCircuitFaultImpedance(Complex.ZERO), ShortCircuitFault.ShortCircuitType.SINGLE_PHASE);
    }

    public static Network createGiard(NetworkFactory networkFactory) {

        //   M1           P             M2            machine M1: isolated neutral with X'd1, Xmi1, Xmo1
        //  (~)-|---Xd1---|---Xd2---|--(~)            machine M2: grounded neutral through Xn, with X'd2, Xmi2, Xmo2
        //          Xi1       Xi2       |             In P, there is a direct single-phase fault to the ground (phase 1)
        //          Xo1       Xo2       Xn
        //                              |
        //                            /////
        //
        // Direct schema:
        //                    P
        //  --X'd1--|---Xd1---|---Xd2---|--X'd2--           Xd'1 = 65 ohms  Xd'2 = 130 ohms
        //  ^                                   ^           Xd1 = 30 ohms   Xd2 = 15 ohms
        //  | Ed1                               | Ed2
        //  |                                   |
        // ///                                 ///
        //
        // Inverse            P
        //  --Xmi1--|---Xi1---|---Xi2---|--Xmi2--           Xi = Xd
        //  |                                   |
        //  |                                   |
        // ///                                 ///
        //
        // Homopolar          P
        //  --XmO1--|---Xo1---|---Xo2---|--Xmo2--           Xmo1 = Xd'1 / 3
        //                                      |           Xmo2 = Xd'2 / 3
        //                                    3.Xn          Xo1 = 3 * Xd1
        //                                      |           Xo2 = 3 * Xd2
        //                                     ///          Xn = 25 ohms

        Objects.requireNonNull(networkFactory);

        double pgen = 0.;
        double xd1 = 30.;
        double xd2 = 15.;
        double coeffXo1 = 3.;
        double coeffXo2 = 3.;
        double uac = 420.;
        double ubc = 410.;

        Network network = networkFactory.createNetwork("Giard exemple", "test");
        Substation substationA = network.newSubstation()
                .setId("SA")
                .setCountry(Country.FR)
                .add();
        VoltageLevel vlA = substationA.newVoltageLevel()
                .setId("VL_A")
                .setNominalV(380.0)
                .setLowVoltageLimit(0)
                .setHighVoltageLimit(500)
                .setTopologyKind(TopologyKind.BUS_BREAKER)
                .add();
        Bus busA = vlA.getBusBreakerView().newBus()
                .setId("BA")
                .add();
        busA.setV(uac).setAngle(0.);
        Generator genA = vlA.newGenerator()
                .setId("GA")
                .setBus(busA.getId())
                .setMinP(-10.0)
                .setMaxP(150)
                .setTargetP(pgen)
                .setLocalTargetV(uac)
                .newVoltageRegulation()
                    .withMode(RegulationMode.VOLTAGE)
                    .withRegulating(true)
                    .add()
                .add();

        genA.newExtension(GeneratorShortCircuitAdder.class)
                .withDirectSubtransX(65)
                .withDirectTransX(65)
                .withStepUpTransformerX(0.)
                .add();

        Substation substationP = network.newSubstation()
                .setId("SP")
                .setCountry(Country.FR)
                .add();
        VoltageLevel vlP = substationP.newVoltageLevel()
                .setId("VL_P")
                .setNominalV(380.0)
                .setLowVoltageLimit(0)
                .setHighVoltageLimit(500)
                .setTopologyKind(TopologyKind.BUS_BREAKER)
                .add();
        Bus busP = vlP.getBusBreakerView().newBus()
                .setId("BP")
                .add();
        busP.setV(413.0).setAngle(0);

        Substation substationB = network.newSubstation()
                .setId("SB")
                .setCountry(Country.FR)
                .add();
        VoltageLevel vlB = substationB.newVoltageLevel()
                .setId("VL_B")
                .setNominalV(380.0)
                .setLowVoltageLimit(0)
                .setHighVoltageLimit(500)
                .setTopologyKind(TopologyKind.BUS_BREAKER)
                .add();
        Bus busB = vlB.getBusBreakerView().newBus()
                .setId("BB")
                .add();
        busB.setV(ubc).setAngle(0.);
        Generator genB = vlB.newGenerator()
                .setId("GB")
                .setBus(busB.getId())
                .setMinP(-10.0)
                .setMaxP(150)
                .setTargetP(pgen)
                .setLocalTargetV(ubc)
                .newVoltageRegulation()
                    .withMode(RegulationMode.VOLTAGE)
                    .withRegulating(true)
                    .add()
                .add();

        genB.newExtension(GeneratorShortCircuitAdder.class)
                .withDirectSubtransX(130)
                .withDirectTransX(130)
                .withStepUpTransformerX(0.)
                .add();

        Line babp = network.newLine()
                .setId("BA_BP")
                .setVoltageLevel1(vlA.getId())
                .setBus1(busA.getId())
                .setConnectableBus1(busA.getId())
                .setVoltageLevel2(vlP.getId())
                .setBus2(busP.getId())
                .setConnectableBus2(busP.getId())
                .setR(0.0)
                .setX(xd1)
                .setG1(0.0)
                .setB1(0.0)
                .setG2(0.0)
                .setB2(0.0)
                .add();

        Line bpbb = network.newLine()
                .setId("BP_BB")
                .setVoltageLevel1(vlP.getId())
                .setBus1(busP.getId())
                .setConnectableBus1(busP.getId())
                .setVoltageLevel2(vlB.getId())
                .setBus2(busB.getId())
                .setConnectableBus2(busB.getId())
                .setR(0.0)
                .setX(xd2)
                .setG1(0.0)
                .setB1(0.0)
                .setG2(0.0)
                .setB2(0.0)
                .add();

        babp.newExtension(LineFortescueAdder.class)
                .withRz(0.0)
                .withXz(coeffXo1 * xd1)
                .add();
        bpbb.newExtension(LineFortescueAdder.class)
                .withRz(0.0)
                .withXz(coeffXo2 * xd2)
                .add();

        return network;
    }
}
