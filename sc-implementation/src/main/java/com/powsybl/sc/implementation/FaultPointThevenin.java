/**
 * Copyright (c) 2026, RTE (http://www.rte-france.com)
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 * SPDX-License-Identifier: MPL-2.0
 */
package com.powsybl.sc.implementation;

import com.powsybl.openloadflow.network.LfBus;
import org.apache.commons.math3.complex.Complex;

import java.util.Map;

/**
 * @author Thoi-Nay Vo <thoi-nay.vo at artelys.com>
 */
record FaultPointThevenin(LfBus lfBus, Complex eth, Complex zth, Complex zth20Hz, Complex zknf,
                          Map<Integer, Complex> busToZknf) {
}
