/**
 * Copyright (c) 2026, RTE (http://www.rte-france.com)
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 * SPDX-License-Identifier: MPL-2.0
 */
package com.powsybl.sc.util;

import com.powsybl.iidm.network.*;
import com.powsybl.openloadflow.network.LfBus;
import com.powsybl.openloadflow.network.LfNetwork;
import com.powsybl.sc.extensions.OpenShortCircuitParameters;
import com.powsybl.sc.util.extensions.ShortCircuitNormExtensions;
import com.powsybl.shortcircuit.ShortCircuitParameters;
import org.apache.commons.math3.complex.Complex;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

import static com.powsybl.sc.extensions.ShortCircuitConstants.ADMITTANCE_EPSILON_PU;
import static com.powsybl.sc.util.ShortCircuitHelper.*;

/**
 * @author Thoi-Nay Vo <thoi-nay.vo at artelys.com>
 */
public final class FeedersCreator {

    private final Network network;
    private final LfNetwork lfNetwork;
    private final AdmittanceType admittanceType;
    private final ShortCircuitParameters shortCircuitParameters;
    private final OpenShortCircuitParameters openScParameters;
    private final ShortCircuitNormExtensions normExtensions;

    public FeedersCreator(Network network,
                          LfNetwork lfNetwork,
                          AdmittanceType admittanceType,
                          ShortCircuitParameters shortCircuitParameters,
                          OpenShortCircuitParameters openScParameters,
                          ShortCircuitNormExtensions normExtensions) {
        this.network = Objects.requireNonNull(network);
        this.lfNetwork = Objects.requireNonNull(lfNetwork);
        this.admittanceType = Objects.requireNonNull(admittanceType);
        this.shortCircuitParameters = Objects.requireNonNull(shortCircuitParameters);
        this.openScParameters = Objects.requireNonNull(openScParameters);
        this.normExtensions = Objects.requireNonNull(normExtensions);
    }

    public FeedersAtLfNetwork create() {
        FeedersAtLfNetwork feeders = new FeedersAtLfNetwork();
        for (LfBus lfBus : lfNetwork.getBuses()) {
            Bus mergedBus = network.getBusView().getBus(lfBus.getId());
            if (mergedBus == null) {
                // Not an original bus, no feeder to create here
                feeders.lfBusToFeeders.put(lfBus, new FeedersAtBus(Collections.emptyList(), null));
            } else {
                mergedBus.getVoltageLevel().getBusBreakerView().getBusStreamFromBusViewBusId(mergedBus.getId()).forEach(bus -> {
                    List<Feeder> busFeeders = createBusFeeders(bus);
                    feeders.lfBusToFeeders.put(lfBus, new FeedersAtBus(busFeeders, bus));
                });
            }
        }
        return feeders;
    }

    private List<Feeder> createBusFeeders(Bus bus) {
        List<Feeder> feederList = new ArrayList<>();
        switch (admittanceType) {
            case ADM_THEVENIN -> {
                if (shortCircuitParameters.isWithShuntCompensators()) {
                    addShuntFeeders(bus, feederList);
                }
                if (shortCircuitParameters.isWithLoads()) {
                    addLoadFeeders(bus, feederList);
                }
                addGeneratorFeeders(bus, feederList);
            }
            case ADM_THEVENIN_HOMOPOLAR -> addGeneratorFeeders(bus, feederList); // only generators in homopolar for now
            default -> {
                // no feeders for the other admittance types
            }
        }
        return feederList;
    }

    private static void addShuntFeeders(Bus bus, List<Feeder> feederList) {
        // Handling shunts that physically exist
        for (ShuntCompensator shunt : bus.getShuntCompensators()) {
            Complex yShunt = AdmittanceHelper.getShuntAdmittance(shunt);
            feederList.add(new ShuntFeeder(yShunt, shunt));
        }
    }

    private void addLoadFeeders(Bus bus, List<Feeder> feederList) {
        Complex v = computeBusInitialVoltage(bus, shortCircuitParameters);
        for (Load load : bus.getLoads()) {
            Complex yLoad = AdmittanceHelper.getLoadAdmittance(load, v);
            if (yLoad.abs() > ADMITTANCE_EPSILON_PU) {
                feederList.add(new LoadFeeder(yLoad, load));
            }
        }
    }

    private void addGeneratorFeeders(Bus bus, List<Feeder> feederList) {
        for (Generator generator : bus.getGenerators()) {
            if (!isGeneratorSelected(generator, openScParameters)) {
                continue;
            }
            Complex yGen = AdmittanceHelper.getGeneratorAdmittance(generator, normExtensions, admittanceType, shortCircuitParameters.getStudyType());
            if (!yGen.equals(Complex.ZERO)) {
                feederList.add(new GeneratorFeeder(yGen, generator));
            }
        }
    }
}
