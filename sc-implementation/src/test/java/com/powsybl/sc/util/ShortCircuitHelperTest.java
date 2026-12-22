/**
 * Copyright (c) 2026, RTE (http://www.rte-france.com)
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 * SPDX-License-Identifier: MPL-2.0
 */
package com.powsybl.sc.util;

import com.powsybl.loadflow.LoadFlowParameters;
import com.powsybl.na.network.LfNetworkParameters;
import com.powsybl.na.network.LoadFlowModel;
import com.powsybl.sc.implementation.OpenShortCircuitParameters;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * @author Thoi-Nay Vo <thoi-nay.vo at artelys.com>
 */
class ShortCircuitHelperTest {

    @Test
    void createNetworkParametersFromDefaultLoadFlowParameters() {
        LfNetworkParameters networkParameters = ShortCircuitHelper.createNetworkParameters(new OpenShortCircuitParameters());

        assertEquals(LoadFlowModel.AC, networkParameters.getLoadFlowModel());
        assertFalse(networkParameters.isDistributedOnConformLoad());
        assertFalse(networkParameters.isTwtSplitShuntAdmittance());
    }

    @Test
    void createNetworkParametersFromDcLoadFlowParametersDistributedOnConformLoad() {
        LoadFlowParameters loadFlowParameters = new LoadFlowParameters()
                .setDc(true)
                .setDistributedSlack(true)
                .setBalanceType(LoadFlowParameters.BalanceType.PROPORTIONAL_TO_CONFORM_LOAD)
                .setTwtSplitShuntAdmittance(true);
        LfNetworkParameters networkParameters = ShortCircuitHelper.createNetworkParameters(
                new OpenShortCircuitParameters().setLoadFlowParameters(loadFlowParameters));

        assertEquals(LoadFlowModel.DC, networkParameters.getLoadFlowModel());
        assertTrue(networkParameters.isDistributedOnConformLoad());
        assertTrue(networkParameters.isTwtSplitShuntAdmittance());
    }

    @Test
    void createNetworkParametersWithoutDistributedSlack() {
        LoadFlowParameters loadFlowParameters = new LoadFlowParameters()
                .setDistributedSlack(false)
                .setBalanceType(LoadFlowParameters.BalanceType.PROPORTIONAL_TO_CONFORM_LOAD);
        LfNetworkParameters networkParameters = ShortCircuitHelper.createNetworkParameters(
                new OpenShortCircuitParameters().setLoadFlowParameters(loadFlowParameters));

        assertFalse(networkParameters.isDistributedOnConformLoad());
    }
}
