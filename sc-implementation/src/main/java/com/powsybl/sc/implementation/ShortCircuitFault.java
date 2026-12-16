/**
 * Copyright (c) 2022, Jean-Baptiste Heyberger & Geoffroy Jamgotchian
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 * SPDX-License-Identifier: MPL-2.0
 */
package com.powsybl.sc.implementation;

import com.powsybl.sc.util.CalculationLocation;

import java.util.Objects;

/**
 * @author Jean-Baptiste Heyberger <jbheyberger at gmail.com>
 */
public class ShortCircuitFault {

    public ShortCircuitFault(CalculationLocation location, String faultId, String elementId, ShortCircuitFaultImpedance zf, ShortCircuitType type) {
        this(location, faultId, elementId, zf, type, null);
    }

    public ShortCircuitFault(CalculationLocation location, String faultId, String elementId, ShortCircuitFaultImpedance zf,
                             ShortCircuitType type, CommonSupportPhasePair commonSupportPhasePair) {
        this.location = Objects.requireNonNull(location);
        this.faultId = faultId;
        this.elementId = elementId;
        this.zf = zf;
        this.type = Objects.requireNonNull(type);
        this.commonSupportPhasePair = commonSupportPhasePair;
        this.shortCircuitFaultType = location.getLocationType() == CalculationLocation.LocationType.BRANCH
                ? ShortCircuitFaultType.BRANCH
                : ShortCircuitFaultType.BUS;
        validate();
    }

    private void validate() {
        boolean isCommonSupportLocation = location.getLocationType() == CalculationLocation.LocationType.TWO_BUS_COMMON_SUPPORT;
        boolean isCommonSupportType = type == ShortCircuitType.LINE_TO_LINE_COMMON_SUPPORT;
        if (isCommonSupportLocation != isCommonSupportType) {
            throw new IllegalArgumentException("Fault '" + faultId + "': short circuit type " + type
                    + " is not compatible with location type " + location.getLocationType());
        }
        if (isCommonSupportType && commonSupportPhasePair == null) {
            throw new IllegalArgumentException("Fault '" + faultId + "': a common support phase pair is required for " + type);
        }
        if (!isCommonSupportType && commonSupportPhasePair != null) {
            throw new IllegalArgumentException("Fault '" + faultId + "': a common support phase pair is only allowed for "
                    + ShortCircuitType.LINE_TO_LINE_COMMON_SUPPORT + ", got " + type);
        }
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

    private final CommonSupportPhasePair commonSupportPhasePair;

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
