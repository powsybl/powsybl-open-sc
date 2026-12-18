/**
 * Copyright (c) 2022, Jean-Baptiste Heyberger & Geoffroy Jamgotchian
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 * SPDX-License-Identifier: MPL-2.0
 */
package com.powsybl.sc.implementation;

import com.google.auto.service.AutoService;
import com.google.common.base.Stopwatch;
import com.powsybl.computation.ComputationManager;
import com.powsybl.contingency.violations.LimitViolation;
import com.powsybl.iidm.network.Branch;
import com.powsybl.iidm.network.Bus;
import com.powsybl.iidm.network.Identifiable;
import com.powsybl.iidm.network.Network;
import com.powsybl.openloadflow.network.LfBus;
import com.powsybl.openloadflow.network.LfNetwork;
import com.powsybl.sc.extensions.OpenShortCircuitParameters;
import com.powsybl.sc.util.CalculationLocation;
import com.powsybl.sc.util.Feeder;
import com.powsybl.sc.util.FeedersAtBusResult;
import com.powsybl.shortcircuit.*;
import org.apache.commons.math3.complex.Complex;
import org.apache.commons.math3.util.Pair;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static com.powsybl.openloadflow.util.PerUnit.SB;
import static com.powsybl.sc.util.ShortCircuitHelper.*;
import static org.apache.commons.math3.complex.ComplexUtils.polar2Complex;

/**
 * @author Jean-Baptiste Heyberger <jbheyberger at gmail.com>
 */
@AutoService(ShortCircuitAnalysisProvider.class)
public class OpenShortCircuitProvider implements ShortCircuitAnalysisProvider {

    private static final Logger LOGGER = LoggerFactory.getLogger(OpenShortCircuitProvider.class);
    private final ShortCircuitNorm shortCircuitNorm;

    public OpenShortCircuitProvider() {
        this.shortCircuitNorm = new ShortCircuitNormNone();
    }

    public OpenShortCircuitProvider(ShortCircuitNorm shortCircuitNorm) {
        this.shortCircuitNorm = shortCircuitNorm;
    }

    @Override
    public String getName() {
        return "OpenShortCircuit";
    }

    @Override
    public String getVersion() {
        return "0.1";
    }

    @Override
    public CompletableFuture<ShortCircuitAnalysisResult> run(Network network, List<Fault> faults, ShortCircuitParameters parameters,
                                                             ComputationManager computationManager, List<FaultParameters> faultParameters) {

        Objects.requireNonNull(network);
        Objects.requireNonNull(parameters);
        checkShortCircuitParametersConsistency(network, parameters);
        Stopwatch stopwatch = Stopwatch.createStarted();

        // building of fault lists
        List<ShortCircuitFault> faultsList = new ArrayList<>();
        Map<ShortCircuitFault, Fault> scFaultToFault = new HashMap<>(); // for now, we use this map to get the correspondence between short circuit provider and internal modeling of fault

        buildFaultLists(network, faults, faultsList, scFaultToFault, parameters);

        // lists to store the results
        List<FaultResult> faultResults = new ArrayList<>();

        List<ShortCircuitFault> balancedFaults = faultsList.stream()
                .filter(scFault -> ShortCircuitBalancedEngine.SUPPORTED_FAULT_TYPES.contains(scFault.getType())).toList();
        List<ShortCircuitFault> unbalancedFaults = faultsList.stream()
                .filter(scFault -> ShortCircuitUnbalancedEngine.SUPPORTED_FAULT_TYPES.contains(scFault.getType())).toList();
        if (!balancedFaults.isEmpty()) {
            runBalancedAnalysis(network, parameters, scFaultToFault, balancedFaults, faultResults);
        }
        if (!unbalancedFaults.isEmpty()) {
            runUnbalancedAnalysis(network, parameters, scFaultToFault, unbalancedFaults, faultResults);
        }

        LOGGER.info("Short circuit calculation done in {} ms", stopwatch.elapsed(TimeUnit.MILLISECONDS));

        return CompletableFuture.completedFuture(new ShortCircuitAnalysisResult(faultResults));
    }

    public void runUnbalancedAnalysis(Network network, ShortCircuitParameters shortCircuitParameters,
                                      Map<ShortCircuitFault, Fault> scFaultToFault, List<ShortCircuitFault> shortCircuitFaults, List<FaultResult> faultResults) {
        ShortCircuitUnbalancedEngine scuEngine = new ShortCircuitUnbalancedEngine(network, shortCircuitParameters, shortCircuitFaults, shortCircuitNorm);
        // TODO : feeder results only hold the positive sequence contribution, homopolar and negative ones are needed for unbalanced faults
        runAnalysis(scuEngine, network, scFaultToFault, faultResults, false);
    }

    public void runBalancedAnalysis(Network network, ShortCircuitParameters shortCircuitParameters,
                                    Map<ShortCircuitFault, Fault> scFaultToFault, List<ShortCircuitFault> shortCircuitFaults, List<FaultResult> faultResults) {
        ShortCircuitBalancedEngine scbEngine = new ShortCircuitBalancedEngine(network, shortCircuitParameters, shortCircuitFaults, shortCircuitNorm);
        runAnalysis(scbEngine, network, scFaultToFault, faultResults, shortCircuitParameters.isWithFeederResult());
    }

    private void runAnalysis(AbstractShortCircuitEngine engine, Network network, Map<ShortCircuitFault, Fault> scFaultToFault,
                             List<FaultResult> faultResults, boolean withFeederResults) {
        engine.run();
        ShortCircuitParameters shortCircuitParameters = engine.getShortCircuitParameters();
        OpenShortCircuitParameters openScParameters = shortCircuitParameters.getExtension(OpenShortCircuitParameters.class);

        // the results per faults might be inconsistent if many buses per voltage level
        // TODO : see how this could be improved by allowing results per electrical bus on the short circuit provider
        for (Map.Entry<ShortCircuitFault, ShortCircuitResult> scFaultResult : engine.getResultsPerFault().entrySet()) {
            ShortCircuitFault scFault = scFaultResult.getKey();
            ShortCircuitResult scResult = scFaultResult.getValue();
            Fault fault = scFaultToFault.get(scFault);

            double iccMagnitude = scResult.getIk().abs() * 1000.; // kA to A conversion
            double voltage = scResult.getVd().abs() * scResult.getLfBus().getNominalV();

            List<FeederResult> feederResults = new ArrayList<>();
            if (withFeederResults) {
                fillFeederResults(network, shortCircuitParameters, feederResults, scResult);
            }

            List<LimitViolation> limitViolations = new ArrayList<>();

            List<ShortCircuitBusResults> busResults = new ArrayList<>();
            if (shortCircuitParameters.isWithVoltageResult()) {
                fillBusResults(network, engine.getLfNetwork(), busResults, scResult, engine.getInitialVoltages(),
                        shortCircuitParameters.getMinVoltageDropProportionalThreshold(), openScParameters.getInnerZoneBusIds());
            }
            MagnitudeFaultResult magnitudeFaultResult = new MagnitudeFaultResult(fault, 0., feederResults,
                    limitViolations, iccMagnitude, voltage, busResults, Duration.ZERO, FaultResult.Status.SUCCESS);
            faultResults.add(magnitudeFaultResult);
        }
    }

    private void fillFeederResults(Network network, ShortCircuitParameters shortCircuitParameters, List<FeederResult> feederResultsProvider, ShortCircuitResult scResult) {
        for (Map.Entry<LfBus, FeedersAtBusResult> busAndFeedersAtBusResult : scResult.getFeedersResultDirect().entrySet()) {
            LfBus lfBus = busAndFeedersAtBusResult.getKey();
            FeedersAtBusResult feedersAtBusResult = busAndFeedersAtBusResult.getValue();
            for (com.powsybl.sc.util.FeederResult feederResult : feedersAtBusResult.getBusFeedersResult()) {

                // 1000: kA to A
                double unitToAmpere = SB * 1000 / Math.sqrt(3) / lfBus.getNominalV();
                Complex iInitial = Complex.ZERO;
                if (shortCircuitParameters.getInitialVoltageProfileMode() == InitialVoltageProfileMode.PREVIOUS_VALUE) {
                    iInitial = feederResult.getFeeder().getInitialCurrentContribution(network).multiply(unitToAmpere);
                    if (iInitial.isNaN() || iInitial.isInfinite()) {
                        LOGGER.warn("Initial current for feeder '{}' on bus '{}' is NaN/Infinite, defaulting to 0.",
                                feederResult.getFeeder().getId(), lfBus.getId());
                        iInitial = Complex.ZERO;
                    }
                }

                Complex iCont = feederResult.getIContribution().multiply(unitToAmpere);
                Complex iTotal;
                if (feederResult.getFeeder().getFeederType() == Feeder.FeederType.BRANCH) {
                    iTotal = iInitial.add(iCont);
                } else {
                    iTotal = iInitial.subtract(iCont);
                }

                double magnitude = iTotal.abs();
                String feederId = feederResult.getFeeder().getId();
                MagnitudeFeederResult magnitudeFeederResult = new MagnitudeFeederResult(feederId, magnitude, feederResult.getFeeder().getSide());
                feederResultsProvider.add(magnitudeFeederResult);
            }
        }
    }

    private void fillBusResults(Network network, LfNetwork lfNetwork, List<ShortCircuitBusResults> busResults, ShortCircuitResult scResult,
                                List<Complex> initialVoltages, double minVoltDropProportional, Set<String> innerZone) {
        List<FortescueValue> dVoltages = scResult.getBusNum2Dv();
        for (LfBus lfBus : lfNetwork.getBuses()) {
            Set<String> busIds = getBusIdsFromLfBus(network, lfBus);
            if (!isBusInInnerZone(busIds, innerZone)) {
                continue;
            }

            int num = lfBus.getNum();
            Complex initialVpu = initialVoltages.get(num);
            Complex dVpu = polar2Complex(dVoltages.get(num).getPositiveMagnitude(), dVoltages.get(num).getPositiveAngle());
            double voltageDropProportional = dVpu.abs() / initialVpu.abs();
            Complex finalVpu = initialVpu.add(dVpu);

            if (voltageDropProportional >= minVoltDropProportional) {
                String voltLevelId = lfBus.getVoltageLevelId();
                double nominalV = lfBus.getNominalV();
                double initialV = nominalV * initialVpu.abs();
                double finalV = nominalV * finalVpu.abs();

                // Only write results for iidm buses with iidm ids in inner zone
                busIds.forEach(id -> {
                    Bus bus = network.getBusBreakerView().getBus(id);
                    if (isBusInInnerZone(busIds, innerZone)) {
                        String busId = bus.getId();
                        MagnitudeShortCircuitBusResults result = new MagnitudeShortCircuitBusResults(voltLevelId, busId, initialV, finalV, voltageDropProportional);
                        busResults.add(result);
                    }
                });
            }
        }
    }

    public void buildFaultLists(Network network, List<Fault> faults, List<ShortCircuitFault> faultsList,
                                                  Map<ShortCircuitFault, Fault> scFaultToFault, ShortCircuitParameters parameters) {
        Set<String> innerZoneBusIds = parameters.getExtension(OpenShortCircuitParameters.class).getInnerZoneBusIds();

        for (Fault fault : faults) {
            if (!isInInnerZone(fault, innerZoneBusIds, network)) {
                continue;
            }
            try {
                fillFaultLists(fault, network, faultsList, scFaultToFault);
            } catch (IllegalArgumentException e) {
                LOGGER.warn("Invalid fault '{}': {}. Fault is ignored.", fault.getId(), e.getMessage());
            }
        }
    }

    private static boolean isInInnerZone(Fault fault, Set<String> innerZoneBusIds, Network network) {
        if (innerZoneBusIds.isEmpty()) {
            return true;
        }
        if (fault instanceof BusFault) {
            return innerZoneBusIds.contains(fault.getElementId());
        }
        Pair<String, String> branchBusIds = getBranchBusIdsFromElementId(fault.getElementId(), fault.getId(), network);
        return branchBusIds != null
                && innerZoneBusIds.contains(branchBusIds.getFirst())
                && innerZoneBusIds.contains(branchBusIds.getSecond());
    }

    private static ShortCircuitFault.ShortCircuitType toShortCircuitType(Fault fault) {
        return switch (fault.getFaultType()) {
            case THREE_PHASE -> ShortCircuitFault.ShortCircuitType.THREE_PHASE;
            case SINGLE_PHASE -> ShortCircuitFault.ShortCircuitType.SINGLE_PHASE;
            case LINE_TO_LINE -> ShortCircuitFault.ShortCircuitType.LINE_TO_LINE;
            case LINE_TO_LINE_WITH_EARTH_CONNECTION -> ShortCircuitFault.ShortCircuitType.LINE_TO_LINE_WITH_EARTH_CONNECTION;
        };
    }

    private void fillFaultLists(Fault fault, Network network, List<ShortCircuitFault> faultsList, Map<ShortCircuitFault, Fault> scFaultToFault) {

        Complex zFaultToGround = computeFaultImpedanceToGround(fault);
        ShortCircuitFault.ShortCircuitType scType = toShortCircuitType(fault);
        String elementId = fault.getElementId();
        ShortCircuitFault sc;

        if (fault instanceof BranchFault branchFault) { // Branch fault
            Pair<String, String> branchBusIds = getBranchBusIdsFromElementId(elementId, fault.getId(), network);

            if (branchBusIds == null) {
                return;
            }

            CalculationLocation location = new CalculationLocation(branchBusIds.getKey(), branchBusIds.getValue(), branchFault.getProportionalLocation());
            // Convert fault impedance from Ohm into PerUnit
            Complex zFaultToGroundPerUnit = zFaultToGround.divide(new Complex(getZPerUnitForBranch(fault, network), 0));
            ShortCircuitFaultImpedance scz = toFaultImpedance(zFaultToGroundPerUnit, scType);
            sc = new ShortCircuitFault(location, branchFault.getId(), elementId, scz, scType);
            checkForBranchNominalVoltageCoherency(network, branchBusIds.getKey(), branchBusIds.getValue());
        } else { //Bus fault
            String busId = getBusId(elementId, fault.getId(), network);

            if (busId == null) {
                return;
            }
            // Convert fault impedance from Ohm into PerUnit
            Complex zFaultToGroundPerUnit = zFaultToGround.divide(new Complex(getZPerUnitForBus(fault, network), 0));
            ShortCircuitFaultImpedance scz = toFaultImpedance(zFaultToGroundPerUnit, scType);
            sc = new ShortCircuitFault(new CalculationLocation(busId), fault.getId(), elementId, scz, scType);
        }

        faultsList.add(sc);
        scFaultToFault.put(sc, fault);
    }

    private static ShortCircuitFaultImpedance toFaultImpedance(Complex zFaultPerUnit, ShortCircuitFault.ShortCircuitType scType) {
        // a line-to-line fault has no connection to the ground: the fault impedance is between the two faulted phases
        if (scType == ShortCircuitFault.ShortCircuitType.LINE_TO_LINE) {
            return new ShortCircuitFaultImpedance(Complex.ZERO, zFaultPerUnit, Complex.ZERO);
        }
        return new ShortCircuitFaultImpedance(zFaultPerUnit);
    }

    private Complex computeFaultImpedanceToGround(Fault fault) {
        double rFault = fault.getRToGround();
        double xFault = fault.getXToGround();
        Complex zFaultToGround;
        if (fault.getConnectionType() == Fault.ConnectionType.SERIES) {
            // Zf = r + jx
            zFaultToGround = new Complex(rFault, xFault);
        } else {
            // Zf = (r*jx)/(r+jx) for ConnectionType.PARALLEL
            zFaultToGround = new Complex(rFault, 0)
                    .multiply(new Complex(0, xFault))
                    .divide(new Complex(rFault, xFault));
        }
        return zFaultToGround;
    }

    private void checkForBranchNominalVoltageCoherency(Network network, String busId1, String busId2) {
        // TODO: to remove when different nominal voltages at branch sides are correctly handled
        Bus bus1 = network.getBusBreakerView().getBus(busId1);
        Bus bus2 = network.getBusBreakerView().getBus(busId2);

        double nominalV1 = bus1.getVoltageLevel().getNominalV();
        double nominalV2 = bus2.getVoltageLevel().getNominalV();

        if (nominalV1 != nominalV2) {
            LOGGER.warn("Default on a Branch connecting two Buses of different nominal voltages: A fictitious ideal transformer is added at side 1 of the branch");
        }
    }

    private static Pair<String, String> getBranchBusIdsFromElementId(String elementId, String faultId, Network network) {
        Identifiable<?> element = network.getIdentifiable(elementId);

        if (element == null) {
            LOGGER.warn("Element '{}' not found in the network. Fault '{}' is ignored.", elementId, faultId);
            return null;
        }

        if (!(element instanceof Branch<?> branch)) {
            LOGGER.warn("Element '{}' is not a branch. Fault '{}' is ignored.", elementId, faultId);
            return null;
        }

        Bus bus1 = branch.getTerminal1().getBusBreakerView().getBus();
        Bus bus2 = branch.getTerminal2().getBusBreakerView().getBus();

        if (bus1 == null) {
            LOGGER.warn(
                    "Terminal1 of branch '{}' is not connected to a bus. Fault '{}' is ignored.",
                    elementId, faultId);
            return null;
        }

        if (bus2 == null) {
            LOGGER.warn(
                    "Terminal2 of branch '{}' is not connected to a bus. Fault '{}' is ignored.",
                    elementId, faultId);
            return null;
        }

        return new Pair<>(bus1.getId(), bus2.getId());
    }

    private static String getBusId(String elementId, String faultId, Network network) {
        Identifiable<?> element = network.getIdentifiable(elementId);

        if (element == null) {
            LOGGER.warn("Element '{}' not found in network. Fault '{}' is ignored.", elementId, faultId);
            return null;
        }

        if (element instanceof Bus bus) {
            return bus.getId();
        }

        LOGGER.warn("'{}' is not the id of a bus. Fault '{}' is ignored.", elementId, faultId);
        return null;
    }

    private double getZPerUnitForBus(Fault fault, Network network) {
        String elementId = fault.getElementId();
        Bus bus = network.getBusBreakerView().getBus(elementId);
        double vNomVl = bus.getVoltageLevel().getNominalV();
        return vNomVl * vNomVl / SB;
    }

    private double getZPerUnitForBranch(Fault fault, Network network) {
        String elementId = fault.getElementId();
        Branch<?> branch = network.getBranch(elementId);
        double vNomVl2 = branch.getTerminal2().getVoltageLevel().getNominalV();
        return vNomVl2 * vNomVl2 / SB; // Fix me: What if vNomVl2 != vNomVl1?
    }

    private static void checkShortCircuitParametersConsistency(Network network, ShortCircuitParameters parameters) {
        OpenShortCircuitParameters openScParameters = getOrDefaultOpenScParameters(parameters);
        cleanInnerZone(network, openScParameters);
        List<String> inconsistentOptions = findInconsistentOptions(parameters, openScParameters);
        if (!inconsistentOptions.isEmpty()) {
            LOGGER.warn("Initial voltage profile mode is PREVIOUS_VALUE, but {} {}: the initial voltages come from a load flow "
                            + "computed with the complete network model, so they may not be consistent with the admittance matrix.",
                    inconsistentOptions, inconsistentOptions.size() > 1 ? "are set" : "is set");
        }
    }

    private static void cleanInnerZone(Network network,
                                       OpenShortCircuitParameters openScParameters) {
        Set<String> innerZoneBusIds = openScParameters.getInnerZoneBusIds();
        if (innerZoneBusIds.isEmpty()) {
            return;
        }

        Map<Boolean, Set<String>> busIdsByValidity = innerZoneBusIds.stream()
                .collect(Collectors.partitioningBy(busId -> network.getBusBreakerView().getBus(busId) != null, Collectors.toSet()));
        Set<String> validBusIds = busIdsByValidity.get(true);
        Set<String> invalidBusIds = busIdsByValidity.get(false);

        if (invalidBusIds.isEmpty()) {
            return;
        }
        LOGGER.warn("Inner zone buses {} not found in the network, they are ignored", invalidBusIds);
        openScParameters.setInnerZoneBusIds(validBusIds);
    }

    static List<String> findInconsistentOptions(ShortCircuitParameters parameters, OpenShortCircuitParameters openScParameters) {
        if (parameters.getInitialVoltageProfileMode() != InitialVoltageProfileMode.PREVIOUS_VALUE) {
            return List.of();
        }
        List<String> inconsistentOptions = new ArrayList<>();
        if (!parameters.isWithLoads()) {
            inconsistentOptions.add("withLoads=false");
        }
        if (!parameters.isWithShuntCompensators()) {
            inconsistentOptions.add("withShuntCompensators=false");
        }
        if (parameters.isWithNeutralPosition()) {
            inconsistentOptions.add("withNeutralPosition=true");
        }
        if (!openScParameters.isWithResistances()) {
            inconsistentOptions.add("withResistances=false");
        }
        if (!openScParameters.isWithCapacities()) {
            inconsistentOptions.add("withCapacities=false");
        }
        return inconsistentOptions;
    }
}
