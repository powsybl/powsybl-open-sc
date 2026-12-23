/**
 * Copyright (c) 2022, Jean-Baptiste Heyberger & Geoffroy Jamgotchian
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 * SPDX-License-Identifier: MPL-2.0
 */
package com.powsybl.sc.util;

import org.apache.commons.math3.complex.Complex;

import java.util.ArrayList;
import java.util.List;

/**
 * @author Jean-Baptiste Heyberger <jbheyberger at gmail.com>
 */
public class FeedersAtBusResult {

    private final List<FeederResult> busFeedersResult = new ArrayList<>();

    public FeedersAtBusResult(FeedersAtBus feedersAtBus, Complex busVoltageDelta) {
        // the current flowing into an injection feeder is given by its own admittance: I = -y * dV
        for (Feeder feeder : feedersAtBus.feeders()) {
            busFeedersResult.add(new FeederResult(feeder, feeder.getAdmittance().multiply(busVoltageDelta).negate()));
        }
    }

    public void addBranchFeederResult(FeederResult branchFeederResult) {
        busFeedersResult.add(branchFeederResult);
    }

    public List<FeederResult> getBusFeedersResult() {
        return busFeedersResult;
    }
}
