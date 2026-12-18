/**
 * Copyright (c) 2022, Jean-Baptiste Heyberger & Geoffroy Jamgotchian
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 * SPDX-License-Identifier: MPL-2.0
 */
package com.powsybl.sc.implementation;

import com.powsybl.commons.PowsyblException;
import com.powsybl.iidm.network.*;
import com.powsybl.openloadflow.ac.AcLoadFlowParameters;
import com.powsybl.openloadflow.network.LfBranch;
import com.powsybl.openloadflow.network.LfBus;
import com.powsybl.openloadflow.network.LfNetwork;
import com.powsybl.openloadflow.network.impl.LfNetworkLoaderImpl;
import com.powsybl.sc.extensions.FrequencyType;
import com.powsybl.sc.extensions.OpenShortCircuitParameters;
import com.powsybl.sc.extensions.ShortCircuitAnalysisType;
import com.powsybl.sc.util.*;
import com.powsybl.sc.util.extensions.ShortCircuitExtensions;
import com.powsybl.shortcircuit.ShortCircuitParameters;
import org.apache.commons.math3.complex.Complex;
import org.apache.commons.math3.util.Pair;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;

import static com.powsybl.sc.util.ShortCircuitHelper.*;

/**
 * @author Jean-Baptiste Heyberger <jbheyberger at gmail.com>
 */
public abstract class AbstractShortCircuitEngine {

    private static final Logger LOGGER = LoggerFactory.getLogger(AbstractShortCircuitEngine.class);

    protected final Network network;

    protected final ShortCircuitParameters shortCircuitParameters;

    protected final OpenShortCircuitParameters openShortCircuitParameters;

    protected final ShortCircuitNorm shortCircuitNorm;

    protected final LfNetwork lfNetwork;

    protected final Map<ShortCircuitFault, ShortCircuitResult> resultsPerFault = new LinkedHashMap<>();

    protected List<ShortCircuitFault> shortCircuitFaults; // list of faults provided to the solver

    protected List<Complex> initialVoltages; // list of initial voltages indexed by bus num

    protected AbstractShortCircuitEngine(Network network, ShortCircuitParameters shortCircuitParameters,
                                         List<ShortCircuitFault> shortCircuitFaults, ShortCircuitNorm shortCircuitNorm) {
        this.network = Objects.requireNonNull(network);
        this.shortCircuitParameters = Objects.requireNonNull(shortCircuitParameters);
        this.openShortCircuitParameters = getOrDefaultOpenScParameters(shortCircuitParameters);
        AcLoadFlowParameters acLoadFlowParameters = getAcLfParametersFromOpenScParameters(openShortCircuitParameters);
        this.lfNetwork = LfNetwork.load(network, new LfNetworkLoaderImpl(), acLoadFlowParameters.getNetworkParameters()).getFirst();
        this.shortCircuitFaults = shortCircuitFaults;
        this.shortCircuitNorm = shortCircuitNorm;
        ShortCircuitExtensions.add(network, lfNetwork, shortCircuitNorm.getNormExtensions());
        initialVoltages = fillInitialVoltages(lfNetwork, shortCircuitParameters);
        processNetwork();
    }

    protected void processNetwork() {
        checkAtLeastOneContributingGenerator(network);
    }

    public final void run() {
        if (openShortCircuitParameters.getShortCircuitAnalysisType() == ShortCircuitAnalysisType.SYSTEMATIC) {
            buildSystematicList(getSystematicFaultType());
        }
        checkFaultTypesAreSupported();
        buildFaultListsFromInputs();
        resultsPerFault.clear();
        computeResults();
    }

    public abstract Set<ShortCircuitFault.ShortCircuitType> getSupportedFaultTypes();

    protected abstract ShortCircuitFault.ShortCircuitType getSystematicFaultType();

    protected abstract void computeResults();

    private void checkFaultTypesAreSupported() {
        Set<ShortCircuitFault.ShortCircuitType> supportedTypes = getSupportedFaultTypes();
        for (ShortCircuitFault fault : shortCircuitFaults) {
            if (!supportedTypes.contains(fault.getType())) {
                throw new IllegalArgumentException("Fault '" + fault.getFaultId() + "' of type " + fault.getType()
                        + " is not supported by " + getClass().getSimpleName() + ", supported types are " + supportedTypes);
            }
        }
    }

    protected Map<LfBus, ImpedanceLinearResolutionResult> getResolutionResultsPerBus(AdmittanceType admittanceType) {
        List<CalculationLocation> solverLocationList = shortCircuitFaults.stream().map(ShortCircuitFault::getCalculationLocation).toList();
        ImpedanceLinearResolution linearResolution = new ImpedanceLinearResolution(
                network,
                lfNetwork,
                solverLocationList,
                initialVoltages,
                admittanceType,
                shortCircuitParameters);
        linearResolution.run();

        return linearResolution.getResults();
    }

    /**
     * Checks that at least one generator contributes to the short-circuit current,
     * i.e. a generator of the Network kept by the inner/outer zone selection
     * (generators whose |P| is not above the zone power threshold are ignored in ABOVE_POWER_THRESHOLD mode).
     */
    private void checkAtLeastOneContributingGenerator(Network network) {
        boolean found = network.getGeneratorStream().anyMatch(gen -> isGeneratorSelected(gen, openShortCircuitParameters));
        if (!found) {
            throw new PowsyblException("No generator contributes to the short-circuit current in network '" + network.getId()
                    + "': check the network connectivity and the inner/outer zone generator selection parameters");
        }
    }

    protected void buildSystematicList(ShortCircuitFault.ShortCircuitType type) {
        List<ShortCircuitFault> scfSystematic = new ArrayList<>();
        shortCircuitParameters.setWithVoltageResult(false);
        for (Bus bus : network.getBusBreakerView().getBuses()) {
            ShortCircuitFault sc = new ShortCircuitFault(new CalculationLocation(bus.getId()), bus.getId(), bus.getId(),
                    new ShortCircuitFaultImpedance(Complex.ZERO), type); //TODO : check validity of voltage levels if no connexity
            scfSystematic.add(sc);
        }
        shortCircuitFaults = scfSystematic;
    }

    protected void buildFaultListsFromInputs() {
        // We handle a pre-treatment of faults given in input:
        // - filtering faults because of some inconsistencies on the bus identification
        // - addition of info in each fault to ease the identification in LfNetwork of iidm info
        Map<String, Pair<String, Integer>> branchInfoByBusName = new HashMap<>();
        for (ShortCircuitFault fault : shortCircuitFaults) {
            enrichFaultWithIidmBusInfo(fault, branchInfoByBusName);
        }
    }

    private void enrichFaultWithIidmBusInfo(ShortCircuitFault scfe, Map<String, Pair<String, Integer>> branchInfoByBusName) {
        CalculationLocation location = scfe.getCalculationLocation();
        String bus1Name = location.getBusLocation();
        String bus2Name = location.getBus2Location();

        // creates additional info for fault, identifying location through iidm branches instead of iidm buses to easily get lf buses
        location.setIidmBusInfo(branchInfoByBusName.computeIfAbsent(bus1Name, k -> buildFaultBranchFromBusId(k, network)));
        if (bus2Name != null) {
            location.setIidmBus2Info(branchInfoByBusName.computeIfAbsent(bus2Name, k -> buildFaultBranchFromBusId(k, network)));
        }
    }

    protected static Pair<String, Integer> buildFaultBranchFromBusId(String busId, Network tmpNetwork) {
        Pair<String, Integer> branchFaultInfo = buildFaultDipoleFromBusId(busId, tmpNetwork);
        if (branchFaultInfo.getKey().isEmpty()) {
            // Bus not found in branches, try three windings transformers
            branchFaultInfo = buildFaultT3WbranchFromBusId(busId, tmpNetwork);
        }
        return branchFaultInfo;
    }

    protected static Pair<String, Integer> buildFaultDipoleFromBusId(String busId, Network tmpNetwork) {
        // improve with direct correspondence between iidm buses and lfBuses when available in PowSyBl, because this loop is not very efficient
        Bus bus = tmpNetwork.getBusBreakerView().getBus(busId);
        String branchId = "";
        int branchSide = 0;
        boolean isFound = false;
        for (Branch<?> branch : tmpNetwork.getBranches()) {
            Bus bus1 = branch.getTerminal1().getBusBreakerView().getBus();
            Bus bus2 = branch.getTerminal2().getBusBreakerView().getBus();
            if (bus == bus1) {
                branchId = branch.getId();
                branchSide = 1;
                isFound = true;
                break;
            } else if (bus == bus2) {
                branchId = branch.getId();
                branchSide = 2;
                isFound = true;
                break;
            }
        }

        if (!isFound) {
            LOGGER.warn(" input CC Bus {} could not be associated with a bipole", busId);
        }

        return new Pair<>(branchId, branchSide);
    }

    protected static Pair<String, Integer> buildFaultT3WbranchFromBusId(String busId, Network tmpNetwork) {
        // improve with direct correspondence between iidm buses and lfBuses when available in PowSyBl, because this loop is not very efficient
        Bus bus = tmpNetwork.getBusBreakerView().getBus(busId);
        String branchId = "";
        int legNum = 0;
        boolean isFound = false;
        for (ThreeWindingsTransformer t3w : tmpNetwork.getThreeWindingsTransformers()) {
            Bus bus1 = t3w.getLeg1().getTerminal().getBusBreakerView().getBus();
            Bus bus2 = t3w.getLeg2().getTerminal().getBusBreakerView().getBus();
            Bus bus3 = t3w.getLeg3().getTerminal().getBusBreakerView().getBus();

            if (bus == bus1) {
                branchId = t3w.getId();
                legNum = 1;
                isFound = true;
                break;
            } else if (bus == bus2) {
                branchId = t3w.getId();
                legNum = 2;
                isFound = true;
                break;
            } else if (bus == bus3) {
                branchId = t3w.getId();
                legNum = 3;
                isFound = true;
                break;
            }
        }

        if (!isFound) {
            LOGGER.warn(" input CC Bus {} could not be associated with a tripole", busId);
        }

        return new Pair<>(branchId, legNum);
    }

    public Map<ShortCircuitFault, ShortCircuitResult> getResultsPerFault() {
        return resultsPerFault;
    }

    public LfNetwork getLfNetwork() {
        return lfNetwork;
    }

    public List<Complex> getInitialVoltages() {
        return initialVoltages;
    }

    public ShortCircuitParameters getShortCircuitParameters() {
        return shortCircuitParameters;
    }

    protected FeedersAtLfNetwork createInjectionFeeders(AdmittanceType admittanceType) {
        return new FeedersCreator(network, lfNetwork, admittanceType,
                shortCircuitParameters, openShortCircuitParameters, shortCircuitNorm.getNormExtensions()).create();
    }

    protected FaultPointThevenin computeTheveninAtFault(ShortCircuitFault fault, Map<LfBus, ImpedanceLinearResolutionResult> resultsPerBus,
                                                        AdmittanceType admittanceType) {
        return switch (fault.getCalculationLocation().getLocationType()) {
            // a common support fault is computed from its first bus, the second bus terms are read from the two-bus result
            case BUS, TWO_BUS_COMMON_SUPPORT -> computeBusThevenin(fault, resultsPerBus);
            case BRANCH -> computeBranchThevenin(fault, resultsPerBus, admittanceType);
        };
    }

    private FaultPointThevenin computeBusThevenin(ShortCircuitFault fault, Map<LfBus, ImpedanceLinearResolutionResult> resultsPerBus) {
        LfBus lfBus = getLfBus(fault.getCalculationLocation().getLfBusInfo());
        ImpedanceLinearResolutionResult result = getResolutionResult(resultsPerBus, lfBus);
        return new FaultPointThevenin(lfBus, result.getEth(), result.getZthEq(), result.getZthEq20Hz(), result.getZknf(),
                result.getBusToZknf());
    }

    private FaultPointThevenin computeBranchThevenin(ShortCircuitFault fault, Map<LfBus, ImpedanceLinearResolutionResult> resultsPerBus,
                                                     AdmittanceType admittanceType) {
        CalculationLocation location = fault.getCalculationLocation();
        LfBus lfBus1 = getLfBus(location.getLfBusInfo());
        LfBus lfBus2 = getLfBus(location.getLfBus2Info());
        ImpedanceLinearResolutionResult result1 = getResolutionResult(resultsPerBus, lfBus1);
        TwoBusImpedanceLinearResolutionResult twoBusResult = findTwoBusResult(result1, lfBus2);
        LfBranch lfBranch = lfNetwork.getBranchById(fault.getElementId());
        if (lfBranch == null) {
            throw new IllegalStateException("Branch not found: " + fault.getElementId());
        }

        // r: proportion from bus1, s: proportion from bus2
        double r = location.getProportionalLocationOnLine() / 100.0;
        double s = 1 - r;

        // Fix me: Following formulae imply that nominalV1 = nominalV2
        // vInit = vInit1 * r + vInit2 * s
        Complex eth = result1.getEth().multiply(r).add(twoBusResult.getV2().multiply(s));

        // Zth = Z11*s*s + Z22*r*r + (Z12+Z21)*r*s + ZLine*r*s
        Complex zth = interpolateZth(result1.getZthEq(), twoBusResult.getZ22(), twoBusResult.getZ12(), twoBusResult.getZ21(),
                getBranchSeriesImpedance(lfBranch, admittanceType, FrequencyType.FREQ_50_HZ), r, s);
        Complex zth20Hz = interpolateZth(result1.getZthEq20Hz(), twoBusResult.getZ22At20Hz(), twoBusResult.getZ12At20Hz(), twoBusResult.getZ21At20Hz(),
                getBranchSeriesImpedance(lfBranch, admittanceType, FrequencyType.FREQ_20_HZ), r, s);

        // dv = -(s*Zq1 + r*Zq2)*I
        Complex zknf = result1.getZthEq().multiply(s).add(twoBusResult.getZ22().multiply(r));

        Map<Integer, Complex> busToZknf = null;
        if (shortCircuitParameters.isWithVoltageResult()) {
            busToZknf = new HashMap<>();
            for (int busNum = 0; busNum < lfNetwork.getBuses().size(); busNum++) {
                Complex zBus1 = result1.getBusToZknf().get(busNum);
                Complex zBus2 = twoBusResult.getBus2ToZknf().get(busNum);
                busToZknf.put(busNum, zBus1.multiply(s).add(zBus2.multiply(r)));
            }
        }

        return new FaultPointThevenin(lfBus1, eth, zth, zth20Hz, zknf, busToZknf);
    }

    private static Complex interpolateZth(Complex z11, Complex z22, Complex z12, Complex z21, Complex zBranch, double r, double s) {
        return z11.multiply(s * s)
                .add(z22.multiply(r * r))
                .add(z12.multiply(r * s))
                .add(z21.multiply(r * s))
                .add(zBranch.multiply(r * s));
    }

    private Complex getBranchSeriesImpedance(LfBranch branch, AdmittanceType admittanceType, FrequencyType frequencyType) {
        if (admittanceType == AdmittanceType.ADM_THEVENIN_HOMOPOLAR) {
            Complex y12 = BranchAdmittance.create(branch, shortCircuitParameters, openShortCircuitParameters, admittanceType, frequencyType).getY12();
            return Complex.ONE.divide(y12);
        }
        double freqCoef = frequencyType == FrequencyType.FREQ_20_HZ ? 20. / 50. : 1.;
        return new Complex(branch.getPiModel().getR(), branch.getPiModel().getX() * freqCoef);
    }

    protected LfBus getLfBus(String lfBusId) {
        LfBus lfBus = lfNetwork.getBusById(lfBusId);
        if (lfBus == null) {
            throw new IllegalStateException("Bus not found: " + lfBusId);
        }
        return lfBus;
    }

    private static ImpedanceLinearResolutionResult getResolutionResult(Map<LfBus, ImpedanceLinearResolutionResult> resultsPerBus, LfBus lfBus) {
        ImpedanceLinearResolutionResult result = resultsPerBus.get(lfBus);
        if (result == null) {
            throw new IllegalStateException("No impedance resolution result found for bus: " + lfBus.getId());
        }
        return result;
    }

    protected TwoBusImpedanceLinearResolutionResult findTwoBusResult(Map<LfBus, ImpedanceLinearResolutionResult> resultsPerBus,
                                                                     ShortCircuitFault fault) {
        CalculationLocation location = fault.getCalculationLocation();
        return findTwoBusResult(getResolutionResult(resultsPerBus, getLfBus(location.getLfBusInfo())), getLfBus(location.getLfBus2Info()));
    }

    private static TwoBusImpedanceLinearResolutionResult findTwoBusResult(ImpedanceLinearResolutionResult resultAtBus1, LfBus lfBus2) {
        List<TwoBusImpedanceLinearResolutionResult> twoBusResults = resultAtBus1.getTwoBusResults();
        if (twoBusResults == null) {
            throw new IllegalStateException("No two-bus impedance resolution results found for bus: " + resultAtBus1.getBus().getId());
        }
        return twoBusResults.stream()
                .filter(result -> result.getBus2() == lfBus2)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("No two-bus impedance resolution result found between bus "
                        + resultAtBus1.getBus().getId() + " and bus " + lfBus2.getId()));
    }

    protected boolean initVoltageProfile(ShortCircuitResult result) {
        if (!shortCircuitParameters.isWithVoltageResult()) {
            return false;
        }
        result.setLfNetwork(lfNetwork);
        result.setTrueVoltageProfileUpdate();
        result.createEmptyFortescueVoltageVector(lfNetwork.getBuses().size());
        return true;
    }

    // [ Vof ] = -inv(Yo) * M * [ Iof ], [ Vdf ] = -inv(Yd) * M * [ Idf ] + [ V(init) ], [ Vif ] = -inv(Yd) * M * [ Iif ]
    protected void fillSequenceVoltageProfile(ShortCircuitResult result, FaultPointThevenin direct, FaultPointThevenin homopolar,
                                              Complex id, Complex io, Complex ii) {
        if (!initVoltageProfile(result)) {
            return;
        }
        for (Map.Entry<Integer, Complex> zd : direct.busToZknf().entrySet()) {
            int busNum = zd.getKey();
            Complex deltaVd = zd.getValue().multiply(id).negate();
            Complex deltaVi = zd.getValue().multiply(ii).negate();
            Complex deltaVo = homopolar == null ? Complex.ZERO : homopolar.busToZknf().get(busNum).multiply(io).negate();
            result.fillVoltageInFortescueVector(busNum, deltaVd, deltaVo, deltaVi);
        }
    }

    protected void addResult(ShortCircuitFault fault, ShortCircuitResult result) {
        result.updateFeedersResult(shortCircuitParameters, openShortCircuitParameters); // feeders are updated only if voltageUpdate is made
        resultsPerFault.put(fault, result);
    }
}
