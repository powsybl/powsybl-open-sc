/**
 * Copyright (c) 2026, RTE (http://www.rte-france.com)
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 * SPDX-License-Identifier: MPL-2.0
 */
package com.powsybl.sc.implementation;

import com.powsybl.commons.extensions.AbstractExtension;
import com.powsybl.loadflow.LoadFlowParameters;
import com.powsybl.math.matrix.MatrixFactory;
import com.powsybl.math.matrix.SparseMatrixFactory;
import com.powsybl.shortcircuit.ShortCircuitParameters;

import java.util.Collection;
import java.util.Collections;
import java.util.Objects;
import java.util.Set;

/**
 * @author Thoi-Nay Vo <thoi-nay.vo at artelys.com>
 */
public class OpenShortCircuitParameters extends AbstractExtension<ShortCircuitParameters> {

    public static final String NAME = "open-short-circuit-parameters";

    public static final MatrixFactory DEFAULT_MATRIX_FACTORY = new SparseMatrixFactory();
    public static final ShortCircuitAnalysisType DEFAULT_ANALYSIS_TYPE = ShortCircuitAnalysisType.SELECTIVE;
    public static final boolean DEFAULT_WITH_CAPACITIES = true;
    public static final boolean DEFAULT_WITH_RESISTANCES = true;
    public static final GeneratorSelectionMode DEFAULT_INNER_ZONE_GENERATOR_SELECTION_MODE = GeneratorSelectionMode.ALL;
    public static final GeneratorSelectionMode DEFAULT_OUTER_ZONE_GENERATOR_SELECTION_MODE = GeneratorSelectionMode.ABOVE_POWER_THRESHOLD;
    public static final double DEFAULT_RUNNING_GENERATOR_THRESHOLD = 0.0;

    private LoadFlowParameters loadFlowParameters;
    private MatrixFactory matrixFactory = DEFAULT_MATRIX_FACTORY;
    private ShortCircuitAnalysisType shortCircuitAnalysisType = DEFAULT_ANALYSIS_TYPE;
    // Whether the shunt admittances at both ends of each branch should be taken into account
    private boolean withCapacities = DEFAULT_WITH_CAPACITIES;
    // Whether the series resistance of each branch should be taken into account
    private boolean withResistances = DEFAULT_WITH_RESISTANCES;

    private Set<String> innerZoneBusIds = Collections.emptySet();
    private GeneratorSelectionMode innerZoneGeneratorSelectionMode = DEFAULT_INNER_ZONE_GENERATOR_SELECTION_MODE;
    private GeneratorSelectionMode outerZoneGeneratorSelectionMode = DEFAULT_OUTER_ZONE_GENERATOR_SELECTION_MODE;
    private double innerZoneGeneratorPowerThreshold = DEFAULT_RUNNING_GENERATOR_THRESHOLD;
    private double outerZoneGeneratorPowerThreshold = DEFAULT_RUNNING_GENERATOR_THRESHOLD;

    @Override
    public String getName() {
        return NAME;
    }

    public LoadFlowParameters getLoadFlowParameters() {
        if (loadFlowParameters == null) {
            loadFlowParameters = new LoadFlowParameters();
        }
        return loadFlowParameters;
    }

    public boolean isWithCapacities() {
        return withCapacities;
    }

    public boolean isWithResistances() {
        return withResistances;
    }

    public OpenShortCircuitParameters setWithCapacities(boolean withCapacities) {
        this.withCapacities = withCapacities;
        return this;
    }

    public OpenShortCircuitParameters setWithResistances(boolean withResistances) {
        this.withResistances = withResistances;
        return this;
    }

    public OpenShortCircuitParameters setLoadFlowParameters(LoadFlowParameters loadFlowParameters) {
        this.loadFlowParameters = Objects.requireNonNull(loadFlowParameters);
        return this;
    }

    public OpenShortCircuitParameters setMatrixFactory(MatrixFactory matrixFactory) {
        this.matrixFactory = Objects.requireNonNull(matrixFactory);
        return this;
    }

    public MatrixFactory getMatrixFactory() {
        return matrixFactory;
    }

    public OpenShortCircuitParameters setShortCircuitAnalysisType(ShortCircuitAnalysisType analysisType) {
        this.shortCircuitAnalysisType = Objects.requireNonNull(analysisType);
        return this;
    }

    public ShortCircuitAnalysisType getShortCircuitAnalysisType() {
        return shortCircuitAnalysisType;
    }

    public Set<String> getInnerZoneBusIds() {
        return innerZoneBusIds;
    }

    public OpenShortCircuitParameters setInnerZoneBusIds(Collection<String> innerZoneBusIds) {
        this.innerZoneBusIds = Set.copyOf(Objects.requireNonNull(innerZoneBusIds));
        return this;
    }

    public GeneratorSelectionMode getInnerZoneGeneratorSelectionMode() {
        return innerZoneGeneratorSelectionMode;
    }

    public OpenShortCircuitParameters setInnerZoneGeneratorSelectionMode(GeneratorSelectionMode mode) {
        this.innerZoneGeneratorSelectionMode = Objects.requireNonNull(mode);
        return this;
    }

    public GeneratorSelectionMode getOuterZoneGeneratorSelectionMode() {
        return outerZoneGeneratorSelectionMode;
    }

    public OpenShortCircuitParameters setOuterZoneGeneratorSelectionMode(GeneratorSelectionMode mode) {
        this.outerZoneGeneratorSelectionMode = Objects.requireNonNull(mode);
        return this;
    }

    public double getInnerZoneGeneratorPowerThreshold() {
        return innerZoneGeneratorPowerThreshold;
    }

    public OpenShortCircuitParameters setInnerZoneGeneratorPowerThreshold(double threshold) {
        this.innerZoneGeneratorPowerThreshold = checkThreshold(threshold);
        return this;
    }

    public double getOuterZoneGeneratorPowerThreshold() {
        return outerZoneGeneratorPowerThreshold;
    }

    public OpenShortCircuitParameters setOuterZoneGeneratorPowerThreshold(double threshold) {
        this.outerZoneGeneratorPowerThreshold = checkThreshold(threshold);
        return this;
    }

    private static double checkThreshold(double threshold) {
        if (Double.isNaN(threshold) || threshold < 0) {
            throw new IllegalArgumentException("Running generator threshold must be >= 0: " + threshold);
        }
        return threshold;
    }
}
