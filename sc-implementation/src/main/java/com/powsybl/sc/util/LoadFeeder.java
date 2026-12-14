/**
 * Copyright (c) 2022, Jean-Baptiste Heyberger & Geoffroy Jamgotchian
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 * SPDX-License-Identifier: MPL-2.0
 */
package com.powsybl.sc.util;

import com.powsybl.iidm.network.Bus;
import com.powsybl.iidm.network.Load;
import com.powsybl.iidm.network.Network;
import org.apache.commons.math3.complex.Complex;

import static com.powsybl.openloadflow.util.PerUnit.SB;

/**
 * @author Hadrien Godard <hadrien.godard at artelys.com>
 */
public class LoadFeeder extends AbstractFeeder {

    private final Load load;

    public LoadFeeder(Complex yFeeder, Load load) {
        super(yFeeder, load.getId());
        this.load = load;
    }

    @Override
    public FeederType getFeederType() {
        return FeederType.LOAD;
    }

    @Override
    public Complex getInitialCurrentContribution(Network network) {
        Bus bus = load.getTerminal().getBusBreakerView().getBus();
        if (bus == null) {
            return Complex.ZERO;
        }
        double v = bus.getV() / bus.getVoltageLevel().getNominalV(); // pu
        double phi = Math.toRadians(bus.getAngle()); // rad

        double p = load.getP0() / SB; // pu
        double q = load.getQ0() / SB; // pu

        return computeCurrent(v, phi, p, q);
    }
}
