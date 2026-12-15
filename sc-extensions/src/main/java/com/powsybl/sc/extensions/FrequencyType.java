/**
 * Copyright (c) 2022, Jean-Baptiste Heyberger & Geoffroy Jamgotchian
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 * SPDX-License-Identifier: MPL-2.0
 */
package com.powsybl.sc.extensions;

/**
 * @author Jean-Baptiste Heyberger <jbheyberger at gmail.com>
 */
public enum FrequencyType {
    FREQ_20_HZ(20.),
    FREQ_50_HZ(50.);

    private final double frequency; // in Hz

    FrequencyType(double frequency) {
        this.frequency = frequency;
    }

    public double getFrequency() {
        return frequency;
    }

    public static double getReactanceAtFrequency(double reactanceAt50Hz, FrequencyType frequencyType) {
        double frequencyCoefficient = reactanceAt50Hz >= 0
                ? frequencyType.getFrequency() / FREQ_50_HZ.getFrequency()
                : FREQ_50_HZ.getFrequency() / frequencyType.getFrequency();
        return reactanceAt50Hz * frequencyCoefficient;
    }
}
