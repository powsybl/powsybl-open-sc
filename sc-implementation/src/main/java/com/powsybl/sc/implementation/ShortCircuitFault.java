/**
 * Copyright (c) 2022, Jean-Baptiste Heyberger & Geoffroy Jamgotchian
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 * SPDX-License-Identifier: MPL-2.0
 */
package com.powsybl.sc.implementation;

import com.powsybl.sc.util.CalculationLocation;

/**
 * @author Jean-Baptiste Heyberger <jbheyberger at gmail.com>
 */
public class ShortCircuitFault {

    /**
     * Single bus fault.
     */
    public ShortCircuitFault(String busLocation, String faultId, String elementId, ShortCircuitFaultImpedance zf, ShortCircuitType type) {
        this.location = new CalculationLocation(busLocation);
        this.zf = zf;
        this.type = type;
        this.faultId = faultId;
        this.elementId = elementId;
        this.shortCircuitFaultType = ShortCircuitFaultType.BUS;
    }

    /**
     * Biphased common support fault, tying together two buses.
     */
    public ShortCircuitFault(String busLocation, String secondBiphasedBusLocation, String faultId, String elementId,
                             ShortCircuitFaultImpedance zf, ShortCircuitType type, CommonSupportPhasePair commonSupportPhasePair) {
        if (type != ShortCircuitType.LINE_TO_LINE_COMMON_SUPPORT) {
            throw new IllegalArgumentException("ShortCircuitType must be LINE_TO_LINE_COMMON_SUPPORT for a bi-phased common support fault, got" + type);
        }
        this.location = new CalculationLocation(busLocation, secondBiphasedBusLocation);
        this.zf = zf;
        this.type = type;
        this.faultId = faultId;
        this.elementId = elementId;
        this.commonSupportPhasePair = commonSupportPhasePair;
        this.shortCircuitFaultType = ShortCircuitFaultType.BUS;
    }

    /**
     * Branch fault between its two terminal buses.
     */
    public ShortCircuitFault(CalculationLocation location, String faultId, String elementId, ShortCircuitFaultImpedance zf, ShortCircuitType type) {
        this.location = location;
        this.zf = zf;
        this.type = type;
        this.faultId = faultId;
        this.elementId = elementId;
        this.shortCircuitFaultType = ShortCircuitFaultType.BRANCH;
    }

    public enum ShortCircuitFaultType {
        BUS,
        BRANCH
    }

    public enum ShortCircuitType {
        THREE_PHASE,
        SINGLE_PHASE,
        LINE_TO_LINE,
        LINE_TO_LINE_WITH_EARTH_CONNECTION,
        LINE_TO_LINE_COMMON_SUPPORT
    }

    public enum CommonSupportPhasePair {
        C1_C2,
        C1_B2,
        C1_A2
    }

    private final CalculationLocation location;

    private final String faultId;

    private final String elementId;

    private final ShortCircuitFaultImpedance zf; // the short circuit impedance Zf

    private final ShortCircuitType type;

    private final ShortCircuitFaultType shortCircuitFaultType;

    private CommonSupportPhasePair commonSupportPhasePair;

    public ShortCircuitType getType() {
        return type;
    }

    public ShortCircuitFaultImpedance getZf() {
        return zf;
    }

    public CommonSupportPhasePair getCommonSupportPhasePair() {
        return commonSupportPhasePair;
    }

    public String getFaultId() {
        return faultId;
    }

    public ShortCircuitFaultType getShortCircuitFaultType() {
        return shortCircuitFaultType;
    }

    public CalculationLocation getCalculationLocation() {
        return location;
    }

    public String getElementId() {
        return elementId;
    }
}
