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
import com.powsybl.iidm.network.Network;
import com.powsybl.iidm.network.NetworkFactory;
import com.powsybl.iidm.network.ThreeSides;
import com.powsybl.loadflow.LoadFlow;
import com.powsybl.loadflow.LoadFlowParameters;
import com.powsybl.sc.extensions.OpenShortCircuitParameters;
import com.powsybl.sc.util.CalculationLocation;
import com.powsybl.sc.util.ReferenceNetwork;
import com.powsybl.shortcircuit.*;
import org.apache.commons.math3.complex.Complex;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.*;

import static com.powsybl.sc.util.Networks.create2n;
import static com.powsybl.sc.util.Networks.create2nPst;
import static com.powsybl.sc.util.Networks.create2nTfo;
import static com.powsybl.sc.util.Networks.create4nShunts;
import static com.powsybl.sc.util.Networks.create4nTfoRatioTapChanger;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * @author Jean-Baptiste Heyberger <jbheyberger at gmail.com>
 */
class ScLineToLineTest {

    private static final double DELTA_I_A = 1e-2;
    private static final double DELTA_I_KA = DELTA_I_A / 1e3; // For tests not using Core API -> to be replaced
    private static final double DELTA_V = 1e-5;

    private LoadFlowParameters loadFlowParameters;

    private ShortCircuitAnalysisProvider provider;

    private ComputationManager cm;

    private ShortCircuitParameters scp;

    @BeforeEach
    void setUp() {
        loadFlowParameters = LoadFlowParameters.load()
                .setTwtSplitShuntAdmittance(true);

        provider = new OpenShortCircuitProvider();

        cm = LocalComputationManager.getDefault();

        scp = new ShortCircuitParameters()
                .setStudyType(StudyType.SUB_TRANSIENT);
        OpenShortCircuitParameters openScParameters = new OpenShortCircuitParameters().setLoadFlowParameters(loadFlowParameters);
        scp.addExtension(OpenShortCircuitParameters.class, openScParameters);
    }

    @Test
    void shortCircuit6NodesIec9094() {

        Network network = ReferenceNetwork.create6NodesIec9094();

        ShortCircuitFault sc1 = createLineToLineFault("sc1", "B3", new ShortCircuitFaultImpedance(Complex.ZERO));

        ShortCircuitFaultImpedance scZ2 = new ShortCircuitFaultImpedance(Complex.ZERO, new Complex(0.0001, 0.0002), new Complex(0.0003, 0.0004));
        ShortCircuitFault sc2 = createLineToLineFault("sc2", "B3", scZ2);

        ShortCircuitFaultImpedance scZ3 = new ShortCircuitFaultImpedance(Complex.ZERO, new Complex(0.0001, 0.0002), Complex.ZERO);
        ShortCircuitFault sc3 = createLineToLineFault("sc3", "B3", scZ3);

        ShortCircuitFaultImpedance scZ4 = new ShortCircuitFaultImpedance(new Complex(0.0003, 0.0004), new Complex(0.0001, 0.0002), Complex.ZERO);
        ShortCircuitFault sc4 = createLineToLineFault("sc4", "B3", scZ4);

        List<ShortCircuitFault> faultList = List.of(sc1, sc2, sc3, sc4);

        ShortCircuitParameters scp = new ShortCircuitParameters()
                .setStudyType(StudyType.SUB_TRANSIENT)
                .setWithNeutralPosition(true);
        OpenShortCircuitParameters openScParameters = new OpenShortCircuitParameters().setLoadFlowParameters(loadFlowParameters);
        scp.addExtension(OpenShortCircuitParameters.class, openScParameters);

        ShortCircuitBalancedEngine scbEngine = new ShortCircuitBalancedEngine(network, scp, faultList, new ShortCircuitNormIec());

        scbEngine.run();

        assertEquals(29.985254650180778, getIk(scbEngine, sc1), 0.00001);
        assertEquals(29.98450280547588, getIk(scbEngine, sc2), 0.00001);
        assertEquals(29.98450280547588, getIk(scbEngine, sc3), 0.00001);
        assertEquals(29.98450280547588, getIk(scbEngine, sc4), 0.00001);

    }

    @Test
    void openShortCircuitProvider2n() {
        Network nt2 = create2n(NetworkFactory.findDefault());

        List<Fault> faults = List.of(
                new BusFault("F1", "B1", Fault.FaultType.LINE_TO_LINE),
                new BusFault("F2", "B2", Fault.FaultType.LINE_TO_LINE));

        ShortCircuitAnalysisResult scar = provider.run(nt2, faults, scp, cm, Collections.emptyList()).join();
        List<FaultResult> frs = scar.getFaultResults();

        assertMagnitudeCurrents(frs, new double[]{2550.48583984375, 2323.265380859375});
        assertBusVoltages(frs, new double[]{50.1000938, 50}, 1);
        assertFeederCurrents(frs, new double[]{1443.37585, 1312.15979}, "G1");

    }

    @Test
    void openShortCircuitProvider2nFaultsOnLine() {
        Network nt2 = create2n(NetworkFactory.findDefault());

        List<Fault> faults = List.of(
                new BranchFault("F1", "B1_B2", Fault.FaultType.LINE_TO_LINE, 10),
                new BranchFault("F2", "B1_B2", Fault.FaultType.LINE_TO_LINE, 70)
        );

        ShortCircuitAnalysisResult scar = provider.run(nt2, faults, scp, cm, Collections.emptyList()).join();
        List<FaultResult> frs = scar.getFaultResults();

        assertMagnitudeCurrents(frs, new double[]{2525.738525390625, 2386.97119140625});
        assertBusVoltages(frs, new double[]{50.0900764, 50.0300102}, 1);
        assertFeederCurrents(frs, new double[]{40.7514114, 40.8003387}, "LOAD_2");

    }

    @Test
    void openShortCircuitProvider2nTfo() {
        Network nt2 = create2nTfo(NetworkFactory.findDefault());

        List<Fault> faults = List.of(
                new BusFault("F1", "B1", Fault.FaultType.LINE_TO_LINE),
                new BusFault("F2", "B2", Fault.FaultType.LINE_TO_LINE));

        ShortCircuitAnalysisResult scar = provider.run(nt2, faults, scp, cm, Collections.emptyList()).join();
        List<FaultResult> frs = scar.getFaultResults();

        assertMagnitudeCurrents(frs, new double[]{2550.488525390625, 1629.4189453125});
        assertBusVoltages(frs, new double[]{75.0666962, 75}, 1);
        assertFeederCurrents(frs, new double[]{27.1923733, 27.2165527}, "LOAD_2");
        assertFeederCurrents(frs, new double[]{40.7882309, 1381.95557}, "B1_B2", ThreeSides.ONE);
        assertFeederCurrents(frs, new double[]{27.1921539, 921.303772}, "B1_B2", ThreeSides.TWO);
    }

    @Test
    void openShortCircuitProvider2nFaultsOnTransformer() {
        Network nt2Tfo = create2nTfo(NetworkFactory.findDefault());

        BranchFault bf1 = new BranchFault("F1", "B1_B2", Fault.FaultType.LINE_TO_LINE, 10);
        BranchFault bf2 = new BranchFault("F2", "B1_B2", Fault.FaultType.LINE_TO_LINE, 70);
        List<Fault> faults = List.of(bf1, bf2);

        ShortCircuitAnalysisResult scar = provider.run(nt2Tfo, faults, scp, cm, Collections.emptyList()).join();
        List<FaultResult> frs = scar.getFaultResults();

        assertMagnitudeCurrents(frs, new double[]{2539.4287109375, 2475.073486328125});
        assertBusVoltages(frs, new double[]{75.0600204, 75.0199966}, 1);
        assertFeederCurrents(frs, new double[]{1436.98901, 1399.82544}, "G1");
    }

    @Test
    void openShortCircuitProvider2nWithFaultImpedance() {

        Network nt2 = create2n(NetworkFactory.findDefault());

        BusFault bf1 = new BusFault("F1", "B1", 0.5, 1, Fault.ConnectionType.SERIES, Fault.FaultType.LINE_TO_LINE);
        BusFault bf2 = new BusFault("F2", "B1", 5, 10, Fault.ConnectionType.PARALLEL, Fault.FaultType.LINE_TO_LINE);
        BusFault bf3 = new BusFault("F3", "B2", 5, 10, Fault.ConnectionType.SERIES, Fault.FaultType.LINE_TO_LINE);
        BusFault bf4 = new BusFault("F4", "B2", 0.5, 1, Fault.ConnectionType.PARALLEL, Fault.FaultType.LINE_TO_LINE);
        List<Fault> faults = List.of(bf1, bf2, bf3, bf4);

        ShortCircuitAnalysisResult scar = provider.run(nt2, faults, scp, cm, Collections.emptyList()).join();
        List<FaultResult> frs = scar.getFaultResults();

        assertMagnitudeCurrents(frs, new double[]{2486.28466796875, 2411.0654296875, 1873.95751953125, 2311.965576171875});
        assertBusVoltages(frs, new double[]{51.3606758, 53.2173462, 59.941246, 50.2473335}, 1);
        assertFeederCurrents(frs, new double[]{1407.04297, 1364.47485, 1058.39465, 1305.77759}, "G1");
    }

    @Test
    void openShortCircuitProvider2nTfoLoadFlowVoltages() {
        Network nt2Tfo = create2nTfo(NetworkFactory.findDefault());
        LoadFlow.run(nt2Tfo, loadFlowParameters);
        scp.setInitialVoltageProfileMode(InitialVoltageProfileMode.PREVIOUS_VALUE);

        List<Fault> faults = List.of(
                new BusFault("F1", "B1", Fault.FaultType.LINE_TO_LINE),
                new BusFault("F2", "B2", Fault.FaultType.LINE_TO_LINE));

        ShortCircuitAnalysisResult scar = provider.run(nt2Tfo, faults, scp, cm, Collections.emptyList()).join();
        List<FaultResult> frs = scar.getFaultResults();

        assertMagnitudeCurrents(frs, new double[]{2550.5791015625, 1628.031005859375});
        assertFeederCurrents(frs, new double[]{1502.24634, 1439.59668}, "G1");
        assertFeederCurrents(frs, new double[]{27.2408066, 27.2407742}, "LOAD_2");
        assertFeederCurrents(frs, new double[]{40.7689285, 1439.59265}, "B1_B2", ThreeSides.ONE);
        assertFeederCurrents(frs, new double[]{27.179287, 959.728455}, "B1_B2", ThreeSides.TWO);
        assertBusVoltages(frs, new double[]{49.9999962, 52.1702461}, 0);
        assertBusVoltages(frs, new double[]{74.9334259, 74.9333344}, 1);

    }

    @Test
    void openShortCircuitProvider2nTfoConfiguredVoltages() {
        Network network2nTfo = create2nTfo(NetworkFactory.findDefault());

        scp.setInitialVoltageProfileMode(InitialVoltageProfileMode.CONFIGURED)
                .setVoltageRanges(List.of(
                        new VoltageRange(90, 110, 0.9),
                        new VoltageRange(140, 160, 1.1)));

        List<Fault> faults = List.of(
                new BusFault("F1", "B1", Fault.FaultType.LINE_TO_LINE),
                new BusFault("F2", "B2", Fault.FaultType.LINE_TO_LINE));

        ShortCircuitAnalysisResult scar = provider.run(network2nTfo, faults, scp, cm, Collections.emptyList()).join();
        List<FaultResult> frs = scar.getFaultResults();

        assertMagnitudeCurrents(frs, new double[]{2287.49169921875, 1785.879150390625});
        assertFeederCurrents(frs, new double[]{1299.03821, 1520.15088}, "G1");
        assertFeederCurrents(frs, new double[]{20.2288494, 24.7423191}, "LOAD_2");
        assertFeederCurrents(frs, new double[]{30.3439903, 1520.14941}, "B1_B2", ThreeSides.ONE);
        assertFeederCurrents(frs, new double[]{20.2293282, 1013.43298}, "B1_B2", ThreeSides.TWO);
        assertBusVoltages(frs, new double[]{45, 37.3404274}, 0);
        assertBusVoltages(frs, new double[]{97.5495911, 82.5000076}, 1);
    }

    @Test
    void sc2nTfoWithPst() {
        Network nt2 = create2nPst(NetworkFactory.findDefault());

        List<Fault> faults = List.of(
                new BusFault("F1", "B1", Fault.FaultType.LINE_TO_LINE),
                new BusFault("F2", "B2", Fault.FaultType.LINE_TO_LINE));

        ShortCircuitAnalysisResult scar = provider.run(nt2, faults, scp, cm, Collections.emptyList()).join();
        List<FaultResult> frs = scar.getFaultResults();

        assertMagnitudeCurrents(frs, new double[]{2553.90234375, 1496.3492431640625});
        assertFeederCurrents(frs, new double[]{1432.66248, 1508.24878}, "G1");
        assertFeederCurrents(frs, new double[]{32.3598709, 36.2344284}, "LOAD_2");
        assertFeederCurrents(frs, new double[]{58.2479286, 1508.24817}, "B1_B2", ThreeSides.ONE);
        assertFeederCurrents(frs, new double[]{32.3600998, 837.916321}, "B1_B2", ThreeSides.TWO);
        assertBusVoltages(frs, new double[]{50.3736458, 73.331192}, 0);
        assertBusVoltages(frs, new double[]{106.616249, 50.153286}, 1);
    }

    @Test
    void openShortCircuitProvider4n() {
        Network nt4 = create4nShunts(NetworkFactory.findDefault());

        ShortCircuitAnalysisResult scar = provider.run(nt4, createBusFaultsFor4n(), scp, cm, Collections.emptyList()).join();

        List<FaultResult> frs = scar.getFaultResults();

        assertMagnitudeCurrents(frs, new double[]{3071.93505859375, 3245.526123046875, 3111.092041015625, 2954.569091796875});
        assertFeederCurrents(frs, new double[]{1350.14099, 1443.37561, 1362.89697, 1293.25891}, "G2");
        assertFeederCurrents(frs, new double[]{86.6025543, 85.5861435, 84.1567535, 81.2357025}, "SHUNT_1");
        assertFeederCurrents(frs, new double[]{278.37326, 285.776154, 290.114899, 271.44165}, "LOAD_3");
        assertFeederCurrents(frs, new double[]{932.507446, 172.841919, 397.226624, 606.703613}, "B1_B2", ThreeSides.ONE);
        assertBusVoltages(frs, new double[]{53.2298088, 50.0000038, 52.7878723, 55.2002411}, 1);
    }

    @Test
    void openShortCircuitProvider4nTfoRtcPredefinedPosition() {
        Network network4nRtc = create4nTfoRatioTapChanger(NetworkFactory.findDefault());

        ShortCircuitAnalysisResult scar = provider.run(network4nRtc, createBusFaultsFor4n(), scp, cm, Collections.emptyList()).join();
        List<FaultResult> frs = scar.getFaultResults();

        assertMagnitudeCurrents(frs, new double[]{3004.566162109375, 3253.689208984375, 3223.278076171875, 2060.617431640625});
        assertFeederCurrents(frs, new double[]{69.8627777, 533.60907, 974.303589, 1377.88269}, "TFO_B1_B4", ThreeSides.ONE);
        assertFeederCurrents(frs, new double[]{38.6867294, 345.52301, 648.108765, 925.69458}, "TFO_B1_B4", ThreeSides.TWO);
        assertBusVoltages(frs, new double[]{53.6244278, 49.9999962, 51.8881721, 53.155777}, 1);
    }

    @Test
    void openShortCircuitProvider4nRtcNeutralPosition() {
        Network network4nRtc = create4nTfoRatioTapChanger(NetworkFactory.findDefault());

        scp.setWithNeutralPosition(true);
        ShortCircuitAnalysisResult scar = provider.run(network4nRtc, createBusFaultsFor4n(), scp, cm, Collections.emptyList()).join();
        List<FaultResult> frs = scar.getFaultResults();

        assertMagnitudeCurrents(frs, new double[]{3039.62646484375, 3202.259521484375, 3095.341552734375, 1969.7220458984375});
        assertFeederCurrents(frs, new double[]{437.748779, 78.7798691, 512.372009, 835.319214}, "TFO_B3_B4", ThreeSides.ONE);
        assertFeederCurrents(frs, new double[]{264.59964, 72.2713699, 356.678406, 524.529297}, "TFO_B3_B4", ThreeSides.TWO);
        assertBusVoltages(frs, new double[]{52.9571915, 49.9999962, 52.4401245, 53.7910271}, 1);
    }

    private static List<Fault> createBusFaultsFor4n() {
        return List.of(
                new BusFault("F1", "B1", Fault.FaultType.LINE_TO_LINE),
                new BusFault("F2", "B2", Fault.FaultType.LINE_TO_LINE),
                new BusFault("F3", "B3", Fault.FaultType.LINE_TO_LINE),
                new BusFault("F4", "B4", Fault.FaultType.LINE_TO_LINE)
        );
    }

    private static double getCurrentResult(ShortCircuitAnalysisResult scar, String faultId) {
        return ((MagnitudeFaultResult) scar.getFaultResult(faultId)).getCurrent();
    }

    private static void assertMagnitudeCurrents(List<FaultResult> faultResults, double[] expected) {
        for (int i = 0; i < expected.length; i++) {
            MagnitudeFaultResult result = (MagnitudeFaultResult) faultResults.get(i);
            assertEquals(expected[i], result.getCurrent(), DELTA_I_A);
        }
    }

    private static void assertFeederCurrents(List<FaultResult> faultResults, double[] expected, String feederId) {
        for (int i = 0; i < expected.length; i++) {
            double result = faultResults.get(i).getFeederCurrent(feederId);
            assertEquals(expected[i], result, DELTA_I_A);
        }
    }

    private static void assertFeederCurrents(List<FaultResult> faultResults, double[] expected, String feederId, ThreeSides side) {
        for (int i = 0; i < expected.length; i++) {
            double result = Double.NaN;
            for (FeederResult feederResult : faultResults.get(i).getFeederResults()) {
                if (feederResult.getConnectableId().equals(feederId) && Objects.equals(feederResult.getSide(), side)) {
                    result = ((MagnitudeFeederResult) feederResult).getCurrent();
                }
            }
            assertEquals(expected[i], result, DELTA_I_A);
        }
    }

    private static void assertBusVoltages(List<FaultResult> faultResults, double[] expected, int busNum) {
        for (int i = 0; i < expected.length; i++) {
            MagnitudeShortCircuitBusResults magnitudeResult = (MagnitudeShortCircuitBusResults) faultResults.get(i).getShortCircuitBusResults().get(busNum);
            double result = magnitudeResult.getVoltage();
            assertEquals(expected[i], result, DELTA_V);
        }
    }

    private static ShortCircuitFault createLineToLineFault(String id, String busId, ShortCircuitFaultImpedance impedance) {
        return new ShortCircuitFault(new CalculationLocation(busId), id, busId, impedance, ShortCircuitFault.ShortCircuitType.LINE_TO_LINE);
    }

    private static double getIk(AbstractShortCircuitEngine scbEngine, ShortCircuitFault fault) {
        return scbEngine.resultsPerFault.get(fault).getIk().abs();
    }

}
