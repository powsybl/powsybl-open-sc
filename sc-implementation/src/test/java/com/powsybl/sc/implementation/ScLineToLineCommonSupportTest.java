/**
 * Copyright (c) 2022, Jean-Baptiste Heyberger & Geoffroy Jamgotchian
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 * SPDX-License-Identifier: MPL-2.0
 */
package com.powsybl.sc.implementation;

import com.powsybl.iidm.network.Network;
import com.powsybl.loadflow.LoadFlowParameters;
import com.powsybl.sc.extensions.OpenShortCircuitParameters;
import com.powsybl.sc.util.CalculationLocation;
import com.powsybl.sc.util.ReferenceNetwork;
import com.powsybl.shortcircuit.ShortCircuitParameters;
import org.apache.commons.math3.complex.Complex;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * @author Jean-Baptiste Heyberger <jbheyberger at gmail.com>
 */
class ScLineToLineCommonSupportTest {

    private ShortCircuitParameters scp;

    @BeforeEach
    void setUp() {
        scp = new ShortCircuitParameters();
        OpenShortCircuitParameters openScParameters = new OpenShortCircuitParameters().setLoadFlowParameters(new LoadFlowParameters().setTwtSplitShuntAdmittance(true));
        scp.addExtension(OpenShortCircuitParameters.class, openScParameters);
    }

    @Test
    void shortCircuitIec31LineToLineCommonSupport() {

        Network network = ReferenceNetwork.create6NodesIec9094();

        ShortCircuitFault sc1 = createZeroImpedanceCommonSupportFault("B2", "B3", "sc1", "B2", ShortCircuitFault.CommonSupportPhasePair.C1_A2);
        List<ShortCircuitFault> faultList = List.of(sc1);

        ShortCircuitUnbalancedEngine scbEngine = new ShortCircuitUnbalancedEngine(network, scp, faultList, new ShortCircuitNormIec());

        scbEngine.run();

        assertEquals(28.85869102832315, getDefaultIk(scbEngine, sc1), 0.00001); // TODO : check manually result

    }

    @Test
    void shortCircuitIec31MultiLineToLineCommonSupport() {

        Network network = ReferenceNetwork.create6NodesIec9094();
        ShortCircuitFault sc1 = createZeroImpedanceCommonSupportFault("B2", "B3", "sc1", "B2", ShortCircuitFault.CommonSupportPhasePair.C1_B2);
        ShortCircuitFault sc2 = createZeroImpedanceCommonSupportFault("B4", "B5", "sc2", "B4", ShortCircuitFault.CommonSupportPhasePair.C1_C2);
        // TODO : a list that contains LINE_TO_LINE_COMMON_SUPPORT with the same nodes is not supported yet : FIX_ME
        List<ShortCircuitFault> faultList = List.of(sc1, sc2);

        ShortCircuitUnbalancedEngine scbEngine = new ShortCircuitUnbalancedEngine(network, scp, faultList, new ShortCircuitNormIec());

        scbEngine.run();

        assertEquals(28.85869102832315, getDefaultIk(scbEngine, sc1), 0.00001); // TODO : check manually result
        assertEquals(0., getDefaultIk(scbEngine, sc2), 0.00001); // TODO : check manually result

    }

    private static double getDefaultIk(ShortCircuitUnbalancedEngine scbEngine,
                                 ShortCircuitFault fault) {
        return scbEngine.resultsPerFault.get(fault).getDefaultIk().abs();
    }

    private static ShortCircuitFault createZeroImpedanceCommonSupportFault(String busId1, String busId2, String id, String elementId,
                                                                                   ShortCircuitFault.CommonSupportPhasePair commonSupportPhasePair) {
        return new ShortCircuitFault(new CalculationLocation(busId1, busId2), id, elementId, new ShortCircuitFaultImpedance(Complex.ZERO),
                ShortCircuitFault.ShortCircuitType.LINE_TO_LINE_COMMON_SUPPORT, commonSupportPhasePair);
    }

}

