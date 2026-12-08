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

import static com.powsybl.sc.extensions.ShortCircuitConstants.ADMITTANCE_EPSILON_PU;

/**
 * @author Jean-Baptiste Heyberger <jbheyberger at gmail.com>
 */
public class FeedersAtBusResult {

    private Complex iFeedersSum; //sum of currents coming from branches, which is also the sum of currents from injector feeders at the same LfBus

    private final List<FeederResult> busFeedersResult; // output data of feeders at bus

    private final FeedersAtBus feedersAtBus;

    public FeedersAtBusResult(FeedersAtBus feedersAtBus) {
        this.iFeedersSum = Complex.ZERO;
        this.busFeedersResult = new ArrayList<>();
        this.feedersAtBus = feedersAtBus;

        // init on feeder results based on equation system feeders
        for (Feeder feeder : feedersAtBus.getFeeders()) {
            FeederResult feederResult = new FeederResult(feeder, Complex.ZERO);
            busFeedersResult.add(feederResult);
        }
    }

    public void addItofeedersSum(Complex i) {
        this.iFeedersSum = this.iFeedersSum.add(i);
    }

    public void updateContributions() {
        Complex ySum = Complex.ZERO;

        for (FeederResult feederResult : busFeedersResult) {
            if (feederResult.getFeeder().getFeederType() == Feeder.FeederType.BRANCH) {
                continue; // Skip branch feeders as their contributions have already been computed
            }
            ySum = ySum.add(feederResult.getFeeder().getAdmittance());
        }

        if (ySum.abs() > ADMITTANCE_EPSILON_PU) {
            for (FeederResult feederResult : busFeedersResult) {
                if (feederResult.getFeeder().getFeederType() == Feeder.FeederType.BRANCH) {
                    continue; // Skip branch feeders as their contributions have already been computed
                }
                Complex yk = feederResult.getFeeder().getAdmittance();
                // ik = yk / ysum * iFeederSum
                Complex ik = yk.multiply(iFeedersSum).divide(ySum);
                feederResult.updateIcontribution(ik);
                feederResult.printContributions(feedersAtBus.getFeedersBus());
            }
        }
    }

    public List<FeederResult> getBusFeedersResult() {
        return busFeedersResult;
    }
}
