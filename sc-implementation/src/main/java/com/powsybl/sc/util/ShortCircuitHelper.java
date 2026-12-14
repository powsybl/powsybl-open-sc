/**
 * Copyright (c) 2026, RTE (http://www.rte-france.com)
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 * SPDX-License-Identifier: MPL-2.0
 */
package com.powsybl.sc.util;

import com.powsybl.iidm.network.Bus;
import com.powsybl.iidm.network.Generator;
import com.powsybl.iidm.network.Network;
import com.powsybl.openloadflow.OpenLoadFlowParameters;
import com.powsybl.openloadflow.ac.AcLoadFlowParameters;
import com.powsybl.openloadflow.graph.dtree.DTreeGraphConnectivityFactory;
import com.powsybl.openloadflow.network.LfBus;
import com.powsybl.openloadflow.network.LfGenerator;
import com.powsybl.openloadflow.network.LfNetwork;
import com.powsybl.sc.extensions.GeneratorSelectionMode;
import com.powsybl.sc.extensions.OpenShortCircuitParameters;
import com.powsybl.shortcircuit.ShortCircuitParameters;
import com.powsybl.shortcircuit.VoltageRange;
import org.apache.commons.math3.complex.Complex;
import org.apache.commons.math3.complex.ComplexUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import java.util.stream.Collectors;

/**
 * @author Thoi-Nay Vo <thoi-nay.vo at artelys.com>
 */
public final class ShortCircuitHelper {
    private static final Logger LOGGER = LoggerFactory.getLogger(ShortCircuitHelper.class);

    private ShortCircuitHelper() {
    }

    public static OpenShortCircuitParameters getOrDefaultOpenScParameters(ShortCircuitParameters scParameters) {
        OpenShortCircuitParameters openScParameters = Objects.requireNonNull(scParameters)
                .getExtension(OpenShortCircuitParameters.class);
        if (openScParameters == null) {
            openScParameters = new OpenShortCircuitParameters();
            scParameters.addExtension(OpenShortCircuitParameters.class, openScParameters);
        }
        return openScParameters;
    }

    public static Set<String> getBusIdsFromLfBus(Network network, LfBus lfBus) {
        Bus mergedBus = network.getBusView().getBus(lfBus.getId());
        if (mergedBus == null) {
            return Collections.emptySet();
        } else {
            return mergedBus.getVoltageLevel().getBusBreakerView().getBusesFromBusViewBusId(mergedBus.getId()).stream().map(Bus::getId).collect(Collectors.toSet());
        }
    }

    public static boolean isBusInInnerZone(Set<String> busIds, Set<String> innerZoneIds) {
        if (innerZoneIds.isEmpty()) {
            return true;
        }

        return !Collections.disjoint(innerZoneIds, busIds);
    }

    private static boolean isGenInInnerZone(Generator generator, OpenShortCircuitParameters parameters) {
        Set<String> innerZone = parameters.getInnerZoneBusIds();
        if (innerZone.isEmpty()) {
            return true;
        }

        return innerZone.contains(generator.getTerminal().getBusBreakerView().getBus().getId());
    }

    public static boolean isGeneratorSelected(LfGenerator generator, OpenShortCircuitParameters parameters, Network network) {
        return isGeneratorSelected(network.getGenerator(generator.getOriginalId()), parameters);
    }

    public static boolean isGeneratorSelected(Generator generator, OpenShortCircuitParameters parameters) {
        boolean inInnerZone = isGenInInnerZone(generator, parameters);
        GeneratorSelectionMode mode = inInnerZone ? parameters.getInnerZoneGeneratorSelectionMode() : parameters.getOuterZoneGeneratorSelectionMode();
        if (mode == GeneratorSelectionMode.ALL) {
            return true;
        }
        // Synchronous condensers always contribute to the fault current, whatever their active power
        if (generator.isCondenser()) {
            return true;
        }

        double threshold = inInnerZone ? parameters.getInnerZoneGeneratorPowerThreshold() : parameters.getOuterZoneGeneratorPowerThreshold();

        double absGeneratorPMw = Math.abs(generator.getTargetP());
        boolean running = absGeneratorPMw > threshold;
        if (!running) {
            LOGGER.info("Generator {} is not running (|P| = {} MW <= threshold {} MW) and is not taken into account",
                    generator.getId(), absGeneratorPMw, threshold);
        }
        return running;
    }

    public static AcLoadFlowParameters getAcLfParametersFromOpenScParameters(OpenShortCircuitParameters openScParameters) {
        OpenLoadFlowParameters loadflowParametersExt = OpenLoadFlowParameters.get(openScParameters.getLoadFlowParameters());
        return OpenLoadFlowParameters.createAcParameters(
                openScParameters.getLoadFlowParameters(),
                loadflowParametersExt,
                openScParameters.getMatrixFactory(),
                new DTreeGraphConnectivityFactory<>(),
                false,
                false);
    }

    public static List<Complex> fillInitialVoltages(LfNetwork lfNetwork, ShortCircuitParameters shortCircuitParameters) {
        List<Complex> initialVs = new ArrayList<>(lfNetwork.getBuses().size());
        for (LfBus lfBus : lfNetwork.getBuses()) {
            initialVs.add(lfBus.getNum(), computeLfBusInitialVoltage(lfBus, shortCircuitParameters));
        }
        return initialVs;
    }

    public static Complex computeBusInitialVoltage(Bus bus, ShortCircuitParameters shortCircuitParameters) {
        double nominalV = bus.getVoltageLevel().getNominalV();
        return computeInitialVoltage(bus.getV() / nominalV, Math.toRadians(bus.getAngle()), nominalV, shortCircuitParameters);
    }

    private static Complex computeLfBusInitialVoltage(LfBus bus, ShortCircuitParameters shortCircuitParameters) {
        return computeInitialVoltage(bus.getV(), bus.getAngle(), bus.getNominalV(), shortCircuitParameters);
    }

    private static Complex computeInitialVoltage(double v, double phi, double nominalV, ShortCircuitParameters shortCircuitParameters) {
        return switch (shortCircuitParameters.getInitialVoltageProfileMode()) {
            case PREVIOUS_VALUE -> ComplexUtils.polar2Complex(v, phi);
            case CONFIGURED -> computeVoltageUsingRanges(nominalV, shortCircuitParameters);
            case NOMINAL -> Complex.ONE;
        };
    }

    private static Complex computeVoltageUsingRanges(double nominalV, ShortCircuitParameters shortCircuitParameters) {
        Complex v = new Complex(1.); // If bus nominal voltage is outside every range, it takes default value 1 pu

        for (VoltageRange range : shortCircuitParameters.getVoltageRanges()) {
            if (nominalV >= range.getMinimumNominalVoltage() && nominalV <= range.getMaximumNominalVoltage()) {
                double voltage = Double.isNaN(range.getVoltage()) ? 1.0 : range.getVoltage() / nominalV;
                voltage *= Double.isNaN(range.getRangeCoefficient()) ? 1.0 : range.getRangeCoefficient();
                return new Complex(voltage);
            }
        }

        return v;
    }
}
