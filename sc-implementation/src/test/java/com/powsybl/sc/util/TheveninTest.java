/**
 * Copyright (c) 2022, Jean-Baptiste Heyberger & Geoffroy Jamgotchian
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 * SPDX-License-Identifier: MPL-2.0
 */
package com.powsybl.sc.util;

import com.powsybl.iidm.network.Network;
import com.powsybl.iidm.network.NetworkFactory;
import com.powsybl.loadflow.LoadFlow;
import com.powsybl.loadflow.LoadFlowParameters;
import com.powsybl.math.matrix.DenseMatrixFactory;
import com.powsybl.sc.extensions.OpenShortCircuitParameters;
import com.powsybl.shortcircuit.InitialVoltageProfileMode;
import com.powsybl.shortcircuit.ShortCircuitParameters;
import com.powsybl.shortcircuit.StudyType;
import org.apache.commons.math3.complex.Complex;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static com.powsybl.sc.util.Networks.*;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * @author Jean-Baptiste Heyberger <jbheyberger at gmail.com>
 */
public class TheveninTest {
    private static final double DELTA_Z_PU = 1e-5;

    private LoadFlowParameters loadFlowParameters;

    private final ShortCircuitParameters shortCircuitParameters = new ShortCircuitParameters();

    @BeforeEach
    void setUp() {
        loadFlowParameters = new LoadFlowParameters()
                .setTwtSplitShuntAdmittance(true);

        OpenShortCircuitParameters openShortCircuitParameters = new OpenShortCircuitParameters()
                .setLoadFlowParameters(loadFlowParameters)
                .setMatrixFactory(new DenseMatrixFactory());
        shortCircuitParameters.addExtension(OpenShortCircuitParameters.class, openShortCircuitParameters);
    }

    @Test
    void computeZthTest() {
        Network network = Networks.create4n();
        LoadFlow.run(network, loadFlowParameters);

        List<CalculationLocation> locationList = List.of(
                new CalculationLocation("B4"),
                new CalculationLocation("B2"));

        shortCircuitParameters.setInitialVoltageProfileMode(InitialVoltageProfileMode.PREVIOUS_VALUE);
        TheveninEquivalent thEq = new TheveninEquivalent(network, locationList, shortCircuitParameters);

        thEq.run();
        Map<String, ImpedanceLinearResolutionResult> resultByBusId =
                thEq.getImpedanceLinearResolution().getResults().entrySet().stream()
                        .collect(Collectors.toMap(
                                entry -> entry.getKey().getId(),
                                Map.Entry::getValue
                        ));
        assertImpedance(new Complex(0.0027661335620416884, 0.16629396899928067), resultByBusId.get("VL_2_0").getZthEq());
        assertImpedance(new Complex(0.0030247992008329934, 0.1833452236067607), resultByBusId.get("VL_4_0").getZthEq());
        //assertEquals(0.16522876711663945, thEq.getResults().get(0).getDvr1().get(0), 0.000001);

    }

    @Test
    void referenceTransientTest() {
        Network network = ReferenceNetwork.createShortCircuitReference();

        List<CalculationLocation> locationList = List.of(
                new CalculationLocation("B2"),
                new CalculationLocation("B5"),
                new CalculationLocation("B7"),
                new CalculationLocation("B8"));

        TheveninEquivalent thEq = new TheveninEquivalent(network, locationList, shortCircuitParameters);

        thEq.run();
        Map<String, ImpedanceLinearResolutionResult> resultByBusId =
                thEq.getImpedanceLinearResolution().getResults().entrySet().stream()
                        .collect(Collectors.toMap(
                                entry -> entry.getKey().getId(),
                                Map.Entry::getValue
                        ));

        // results here are with Sbase = 100 MVA we convert them into Sbase = 15 MVA to be in line with the reference doc result :
        assertImpedance(new Complex(0.003683374391319212, 0.07118802892811232), resultByBusId.get("VL_2_0").getZthEq().multiply(15. / 100.)); //F1 : doc result = Zth(Sbase15) ~ 0.0036+j0.0712
        assertImpedance(new Complex(0.019949496420349225, 0.2534161781273357), resultByBusId.get("VL_5_0").getZthEq().multiply(15. / 100.)); //F2 : doc result = Zth(Sbase15) ~ 0.0199+j0.2534

    }

    @Test
    void referenceSubTransientTest() {
        Network network = ReferenceNetwork.createShortCircuitReference();

        List<CalculationLocation> locationList = List.of(
                new CalculationLocation("B2"),
                new CalculationLocation("B5"),
                new CalculationLocation("B7"),
                new CalculationLocation("B8"));

        shortCircuitParameters.setStudyType(StudyType.SUB_TRANSIENT);
        TheveninEquivalent thEq = new TheveninEquivalent(network, locationList, shortCircuitParameters);

        thEq.run();
        Map<String, ImpedanceLinearResolutionResult> resultByBusId =
                thEq.getImpedanceLinearResolution().getResults().entrySet().stream()
                        .collect(Collectors.toMap(
                                entry -> entry.getKey().getId(),
                                Map.Entry::getValue
                        ));
        // results here are with Sbase = 100 MVA we convert them into Sbase = 15 MVA to be in line with the reference doc result :
        assertImpedance(new Complex(0.0035803351059196286, 0.0666102621341282), resultByBusId.get("VL_2_0").getZthEq().multiply(15. / 100.)); //F1 : doc result = Zth(Sbase15) ~ 0.0035+j0.0666
        assertImpedance(new Complex(0.01766454025768954, 0.2313127317660599), resultByBusId.get("VL_5_0").getZthEq().multiply(15. / 100.)); //F2 : doc result = Zth(Sbase15) ~ 0.0175+j0.2313
        assertImpedance(new Complex(0.07967413109647312, 0.4997813218278794), resultByBusId.get("VL_7_0").getZthEq().multiply(15. / 100.)); //F2 : doc result = Zth(Sbase15) ~ 0.0796+j0.5
    }

    @Test
    void theveninFor2nNetwork() {
        Network network2n = create2n(NetworkFactory.findDefault());
        List<CalculationLocation> locationList = List.of(
                new CalculationLocation("B1"),
                new CalculationLocation("B2"));

        TheveninEquivalent thEq = new TheveninEquivalent(network2n, locationList, shortCircuitParameters);
        thEq.run();
        Map<String, ImpedanceLinearResolutionResult> resultByBusId =
                thEq.getImpedanceLinearResolution().getResults().entrySet().stream()
                        .collect(Collectors.toMap(
                                entry -> entry.getKey().getId(),
                                Map.Entry::getValue
                        ));
        assertImpedance(new Complex(0.0038278684, 0.196003704), resultByBusId.get("VL_1_0").getZthEq());
        assertImpedance(new Complex(0.00463172078, 0.21516449), resultByBusId.get("VL_2_0").getZthEq());
    }

    @Test
    void theveninFor2nTfoNetwork() {
        Network network2nTfo = create2nTfo(NetworkFactory.findDefault());
        List<CalculationLocation> locationList = List.of(
                new CalculationLocation("B1"),
                new CalculationLocation("B2"));

        TheveninEquivalent thEq = new TheveninEquivalent(network2nTfo, locationList, shortCircuitParameters);
        thEq.run();
        Map<String, ImpedanceLinearResolutionResult> resultByBusId =
                thEq.getImpedanceLinearResolution().getResults().entrySet().stream()
                        .collect(Collectors.toMap(
                                entry -> entry.getKey().getId(),
                                Map.Entry::getValue
                        ));
        assertImpedance(new Complex(0.00383637637, 0.196003342), resultByBusId.get("VL_1_0").getZthEq());
        assertImpedance(new Complex(0.0041850, 0.2045291), resultByBusId.get("VL_2_0").getZthEq());
    }

    @Test
    void theveninFor4nShuntsNetwork() {
        Network network4nShunt = create4nShunts(NetworkFactory.findDefault());
        List<CalculationLocation> locationList = List.of(
                new CalculationLocation("B1"),
                new CalculationLocation("B2"),
                new CalculationLocation("B3"),
                new CalculationLocation("B4"));

        TheveninEquivalent thEq = new TheveninEquivalent(network4nShunt, locationList, shortCircuitParameters);
        thEq.run();
        Map<String, ImpedanceLinearResolutionResult> resultByBusId =
                thEq.getImpedanceLinearResolution().getResults().entrySet().stream()
                        .collect(Collectors.toMap(
                                entry -> entry.getKey().getId(),
                                Map.Entry::getValue
                        ));
        assertImpedance(new Complex(0.00747891784, 0.162591934), resultByBusId.get("VL_1_0").getZthEq());
        assertImpedance(new Complex(0.00690119803, 0.15390358), resultByBusId.get("VL_2_0").getZthEq());
        assertImpedance(new Complex(0.00759705782, 0.160535622), resultByBusId.get("VL_3_0").getZthEq());
        assertImpedance(new Complex(0.00823477685, 0.169028931), resultByBusId.get("VL_4_0").getZthEq());
    }

    private static void assertImpedance(Complex expectedValue, Complex realValue) {
        assertEquals(expectedValue.getReal(), realValue.getReal(), DELTA_Z_PU);
        assertEquals(expectedValue.getImaginary(), realValue.getImaginary(), DELTA_Z_PU);
    }
}
