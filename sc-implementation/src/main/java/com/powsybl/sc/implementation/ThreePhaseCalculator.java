/**
 * Copyright (c) 2026, RTE (http://www.rte-france.com)
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 * SPDX-License-Identifier: MPL-2.0
 */
package com.powsybl.sc.implementation;

import org.apache.commons.math3.complex.Complex;

/**
 * @author Thoi-Nay Vo <thoi-nay.vo at artelys.com>
 */
public class ThreePhaseCalculator extends AbstractShortCircuitCalculator {
    protected ThreePhaseCalculator(Complex zdf, Complex zof, ShortCircuitFaultImpedance zfault, Complex initV) {
        super(zdf, zof, zfault, initV);
    }

    @Override
    public void computeCurrents() {
        Complex zt = zdf.add(zfault.zg());
        // Compute the currents from step 1 formula :
        id = initV.divide(zt);
        io = Complex.ZERO;
        ii = Complex.ZERO;
    }
}
