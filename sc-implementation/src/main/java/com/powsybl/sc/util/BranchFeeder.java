/**
 * Copyright (c) 2022, Jean-Baptiste Heyberger & Geoffroy Jamgotchian
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 * SPDX-License-Identifier: MPL-2.0
 */
package com.powsybl.sc.util;

import com.powsybl.iidm.network.*;
import com.powsybl.openloadflow.network.LfBranch;
import org.apache.commons.math3.complex.Complex;

import static com.powsybl.openloadflow.util.PerUnit.SB;

/**
 * @author Hadrien Godard <hadrien.godard at artelys.com>
 */
public class BranchFeeder extends AbstractFeeder {

    private final ThreeSides side;

    public BranchFeeder(Complex yFeeder, LfBranch lfBranch, ThreeSides side) {
        super(yFeeder, lfBranch.getId());
        this.side = side;
    }

    @Override
    public ThreeSides getSide() {
        return side;
    }

    @Override
    public FeederType getFeederType() {
        return FeederType.BRANCH;
    }

    @Override
    public Complex getInitialCurrentContribution(Network network) {
        Terminal terminal = null;

        Branch<?> branch = network.getBranch(id);
        if (side == ThreeSides.ONE) {
            terminal = branch.getTerminal1();
        }
        if (side == ThreeSides.TWO) {
            terminal = branch.getTerminal2();
        }

        assert terminal != null;
        Bus bus = terminal.getBusBreakerView().getBus();
        double p = terminal.getP() / SB; // pu
        double q = terminal.getQ() / SB; // pu

        double v = bus.getV() / terminal.getVoltageLevel().getNominalV(); // pu
        double phi = Math.toRadians(bus.getAngle()); // Rad

        return computeCurrent(v, phi, p, q);
    }
}
