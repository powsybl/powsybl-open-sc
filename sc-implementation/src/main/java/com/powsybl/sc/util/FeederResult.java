/**
 * Copyright (c) 2022, Jean-Baptiste Heyberger & Geoffroy Jamgotchian
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 * SPDX-License-Identifier: MPL-2.0
 */
package com.powsybl.sc.util;

import org.apache.commons.math3.complex.Complex;

/**
 * @author Jean-Baptiste Heyberger <jbheyberger at gmail.com>
 */
public class FeederResult {

    private final Feeder feeder;

    private final Complex iContribution;

    public FeederResult(Feeder feeder, Complex i) {
        this.feeder = feeder;
        this.iContribution = i;
    }

    public Complex getIContribution() {
        return iContribution;
    }

    public Feeder getFeeder() {
        return feeder;
    }
}
