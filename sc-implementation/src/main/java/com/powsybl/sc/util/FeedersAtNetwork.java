/**
 * Copyright (c) 2022, Jean-Baptiste Heyberger & Geoffroy Jamgotchian
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 * SPDX-License-Identifier: MPL-2.0
 */
package com.powsybl.sc.util;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * @author Jean-Baptiste Heyberger <jbheyberger at gmail.com>
 */
public class FeedersAtNetwork {

    private static final FeedersAtBus NO_FEEDERS = new FeedersAtBus(List.of(), null);
    private final Map<String, FeedersAtBus> busIdToFeeders = new HashMap<>();

    void put(String busId, FeedersAtBus feeders) {
        busIdToFeeders.put(busId, feeders);
    }

    public FeedersAtBus get(String busId) {
        return busIdToFeeders.getOrDefault(busId, NO_FEEDERS);
    }

}
