/**
 * Copyright (c) 2026, RTE (http://www.rte-france.com)
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 * SPDX-License-Identifier: MPL-2.0
 */
package com.powsybl.sc.implementation;

import com.powsybl.openloadflow.network.LfBus;
import com.powsybl.sc.extensions.ScFortescueValue;
import com.powsybl.sc.util.ImpedanceLinearResolution;
import org.apache.commons.math3.complex.Complex;

/**
 * @author Thoi-Nay Vo <thoi-nay.vo at artelys.com>
 */
record BusResults(LfBus lfBus,
                  ImpedanceLinearResolution.ImpedanceLinearResolutionResult direct,
                  ImpedanceLinearResolution.ImpedanceLinearResolutionResult homopolar) {

    Complex zdf() {
        return direct.getZthEq();
    }

    Complex zof() {
        return homopolar.getZthEq();
    }

    Complex v1dInit() {
        return direct.getEth();
    }

    ScFortescueValue zFortescue() {
        return new ScFortescueValue(zdf(), zdf(), zof());
    }
}
