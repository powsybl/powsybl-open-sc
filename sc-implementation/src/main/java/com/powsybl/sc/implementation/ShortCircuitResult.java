/**
 * Copyright (c) 2022, Jean-Baptiste Heyberger & Geoffroy Jamgotchian
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 * SPDX-License-Identifier: MPL-2.0
 */
package com.powsybl.sc.implementation;

import com.powsybl.openloadflow.network.*;
import com.powsybl.sc.extensions.OpenShortCircuitParameters;
import com.powsybl.sc.util.*;
import com.powsybl.shortcircuit.FortescueValue;
import com.powsybl.shortcircuit.ShortCircuitParameters;
import org.apache.commons.math3.complex.Complex;
import org.apache.commons.math3.complex.ComplexUtils;
import org.apache.commons.math3.util.FastMath;

import java.util.*;

import static com.powsybl.sc.extensions.ShortCircuitConstants.CURRENT_EPSILON_PU;
import static com.powsybl.sc.extensions.ShortCircuitConstants.IMPEDANCE_EPSILON_PU;
import static com.powsybl.sc.implementation.ShortCircuitFault.ShortCircuitType.*;

/**
 * @author Jean-Baptiste Heyberger <jbheyberger at gmail.com>
 */
public class ShortCircuitResult {

    public enum FortescueType {
        DIRECT,
        HOMOPOLAR,
        INVERSE
    }

    private final LfBus lfBus; // FIXME : might be wrongly overwritten in the "resultsPerFault" presentation

    private LfNetwork lfNetwork;

    private final ShortCircuitNorm norm;

    private final Complex zd; // equivalent direct impedance
    private final Complex zi; // equivalent inverse impedance
    private final Complex zh; // equivalent homopolar impedance
    private final Complex zd20hz;
    private final Complex zh20hz;

    private final Complex eth;

    private final FortescueValue iFortescue; //fortescue vector of currents
    private final FortescueValue vFortescue; //fortescue vector of voltages

    private boolean isVoltageProfileUpdated;
    private List<FortescueValue> busNum2Dv;
    private Map<LfBranch, FortescueValue> branchDi1;
    private Map<LfBranch, FortescueValue> branchDi2;

    // eqSysFeedersDirect contains the equivalent admittance of feeders's injectors,
    // they are built when the AdmittanceEquationSystem is built and put in input of the sc result
    private FeedersAtLfNetwork eqSysFeedersDirect;
    private FeedersAtLfNetwork eqSysFeedersHomopolar;

    private Map<LfBus, FeedersAtBusResult> feedersResultDirect; // For each feeder in eqSysFeedersDirect, this map contains the results
    private Map<LfBus, FeedersAtBusResult> feedersResultsHomopolar;
    private Map<LfBus, FeedersAtBusResult> feedersResultsInverse;

    private final ShortCircuitFault shortCircuitFault;

    public ShortCircuitResult(ShortCircuitFault shortCircuitFault, LfBus lfBus,
                              Complex id, Complex zth, Complex eth, Complex dv,
                              FeedersAtLfNetwork eqSysFeeders, ShortCircuitNorm norm, Complex zth20hz) {
        // Called for a balanced short circuit calculation
        this.lfBus = lfBus;
        this.eqSysFeedersDirect = eqSysFeeders;
        this.shortCircuitFault = shortCircuitFault;
        this.norm = norm;

        this.zd = zth;
        this.zi = Complex.ZERO;
        this.zh = Complex.ZERO;
        this.zd20hz = zth20hz;
        this.zh20hz = Complex.ZERO;

        this.eth = eth;

        this.iFortescue = new FortescueValue(id.abs(), id.getArgument());

        Complex vd = eth.add(dv);
        this.vFortescue = new FortescueValue(vd.abs(), vd.getArgument());

        isVoltageProfileUpdated = false;
    }

    public ShortCircuitResult(ShortCircuitFault shortCircuitFault, LfBus lfBus,
                              Complex id, Complex io, Complex ii,
                              Complex zd, Complex zo, Complex zi,
                              Complex vdInit, Complex dv, Complex dvo, Complex dvi,
                              FeedersAtLfNetwork eqSysFeedersDirect, FeedersAtLfNetwork eqSysFeedersHomopolar, ShortCircuitNorm norm, Complex zth20hz, Complex zoth20hz) {
        // Called for an unbalanced short circuit calculation with no common support
        this.lfBus = lfBus;
        this.eqSysFeedersDirect = eqSysFeedersDirect;
        this.eqSysFeedersHomopolar = eqSysFeedersHomopolar;
        this.shortCircuitFault = shortCircuitFault;
        this.norm = norm;

        this.zd = zd;
        this.zi = zi;
        this.zh = zo;
        this.zd20hz = zth20hz;
        this.zh20hz = zoth20hz;

        this.eth = vdInit;

        this.iFortescue = new FortescueValue(id.abs(), io.abs(), ii.abs(), id.getArgument(), io.getArgument(), ii.getArgument());

        Complex vd = eth.add(dv);
        Complex vh = dvo;
        Complex vi = dvi;

        this.vFortescue = new FortescueValue(vd.abs(), vh.abs(), vi.abs(), vd.getArgument(), vh.getArgument(), vi.getArgument());

        isVoltageProfileUpdated = false;

    }

    public ShortCircuitResult(ShortCircuitFault shortCircuitFault, LfBus lfBus,
                              Complex id, Complex io, Complex ii,
                              Complex zd, Complex zo, Complex zi,
                              Complex vdInit, Complex dvd, Complex dvo, Complex dvi,
                              FeedersAtLfNetwork eqSysFeedersDirect, FeedersAtLfNetwork eqSysFeedersHomopolar, ShortCircuitNorm norm,
                              Complex i2d, Complex i2o, Complex i2i,
                              Complex v2dinit, Complex dv2d, Complex dv2o, Complex dv2i,
                              LfBus lfBus2, Complex zth20hz, Complex zoth20hz) {
        // Called for an unbalanced short circuit calculation with a common support
        this(shortCircuitFault, lfBus,
                id, io, ii,
                zd, zo, zi,
                vdInit, dvd, dvo, dvi,
                eqSysFeedersDirect, eqSysFeedersHomopolar, norm, zth20hz, zoth20hz);
    }

    public Complex getZd() {
        return zd;
    }

    public Complex getEth() {
        return eth;
    }

    public Complex getZh() {
        return zh;
    }

    public Complex getZd20hz() {
        return zd20hz;
    }

    public Complex getZh20hz() {
        return zh20hz;
    }

    public void updateFeedersResult(ShortCircuitParameters parameters, OpenShortCircuitParameters openScParameters) {
        if (!isVoltageProfileUpdated) {
            return;
        }
        FeederCurrentsCalculator calculator = new FeederCurrentsCalculator(lfNetwork, shortCircuitFault, iFortescue, busNum2Dv,
                parameters, openScParameters);
        FeederCurrentsCalculator.SequenceFeederCurrents direct = calculator.compute(FortescueType.DIRECT, eqSysFeedersDirect);
        feedersResultDirect = direct.feedersAtBus();
        feedersResultsInverse = new HashMap<>();
        feedersResultsHomopolar = new HashMap<>();
        branchDi1 = new HashMap<>();
        branchDi2 = new HashMap<>();

        if (shortCircuitFault.getType() == THREE_PHASE) {
            direct.branchCurrentsSide1().forEach((branch, di) -> branchDi1.put(branch, new FortescueValue(di.abs(), di.getArgument())));
            direct.branchCurrentsSide2().forEach((branch, di) -> branchDi2.put(branch, new FortescueValue(di.abs(), di.getArgument())));
            return;
        }

        // for now the inverse feeder admittances are taken equal to the direct ones
        FeederCurrentsCalculator.SequenceFeederCurrents inverse = calculator.compute(FortescueType.INVERSE, eqSysFeedersDirect);
        feedersResultsInverse = inverse.feedersAtBus();
        FeederCurrentsCalculator.SequenceFeederCurrents homopolar = null;
        if (hasHomopolarFeeders()) {
            homopolar = calculator.compute(FortescueType.HOMOPOLAR, eqSysFeedersHomopolar);
            feedersResultsHomopolar = homopolar.feedersAtBus();
        }

        for (LfBranch branch : direct.branchCurrentsSide1().keySet()) {
            branchDi1.put(branch, toFortescueValue(direct.branchCurrentsSide1().get(branch), inverse.branchCurrentsSide1().get(branch),
                    homopolar == null ? Complex.ZERO : homopolar.branchCurrentsSide1().get(branch)));
            branchDi2.put(branch, toFortescueValue(direct.branchCurrentsSide2().get(branch), inverse.branchCurrentsSide2().get(branch),
                    homopolar == null ? Complex.ZERO : homopolar.branchCurrentsSide2().get(branch)));
        }
    }

    private static FortescueValue toFortescueValue(Complex direct, Complex inverse, Complex homopolar) {
        return new FortescueValue(direct.abs(), homopolar.abs(), inverse.abs(), direct.getArgument(), homopolar.getArgument(), inverse.getArgument());
    }

    private boolean hasHomopolarFeeders() {
        return eqSysFeedersHomopolar != null;
    }

    public Complex getId() {
        return ComplexUtils.polar2Complex(iFortescue.getPositiveMagnitude(), iFortescue.getPositiveAngle());
    }

    public Complex getIo() {
        return ComplexUtils.polar2Complex(iFortescue.getZeroMagnitude(), iFortescue.getZeroAngle());
    }

    public Complex getVd() {
        return ComplexUtils.polar2Complex(vFortescue.getPositiveMagnitude(), vFortescue.getPositiveAngle());
    }

    public FortescueValue getiFortescue() {
        return iFortescue;
    }

    public FortescueValue getvFortescue() {
        return vFortescue;
    }

    public LfBus getLfBus() {
        return lfBus;
    }

    public LfNetwork getLfNetwork() {
        return lfNetwork;
    }

    public Map<LfBus, FeedersAtBusResult> getFeedersResultDirect() {
        return feedersResultDirect;
    }

    public Map<LfBus, FeedersAtBusResult> getFeedersResultsHomopolar() {
        return feedersResultsHomopolar;
    }

    public Map<LfBus, FeedersAtBusResult> getFeedersResultsInverse() {
        return feedersResultsInverse;
    }

    public List<FortescueValue> getBusNum2Dv() {
        return busNum2Dv;
    }

    public Map<LfBranch, FortescueValue> getBranchDi1() {
        return branchDi1;
    }

    public Map<LfBranch, FortescueValue> getBranchDi2() {
        return branchDi2;
    }

    public boolean isVoltageProfileUpdated() {
        return isVoltageProfileUpdated;
    }

    public ShortCircuitFault getShortCircuitFault() {
        return shortCircuitFault;
    }

    public double getIbase() {
        // I(A) = I(pu) * I(base)
        // I(base) = SB(MVA) * 10e6 / (VB(kV) * 10e3)
        return 1000. * 100. / lfBus.getNominalV();
    }

    public double getPeakCoef(double r, double x) {
        if (x == 0.) {
            throw new IllegalArgumentException("Peak current could not be computed because Xth is zero = ");
        }
        return getPeakCoef(r / x);
    }

    public double getPeakCoef(double rOverx) {
        return 1.02 + 0.98 * Math.exp(-3. * rOverx);
    }

    public double getPeakCoefb() {
        double r = getZd().getReal();
        double x = getZd().getImaginary();
        if (x == 0.) {
            throw new IllegalArgumentException("Peak current could not be computed because Xth is zero = ");
        }
        double factor = 1.15;
        if (r / x < 0.3) {
            factor = 1.;
        }
        double coef = getPeakCoef(r, x) * factor;
        if (lfBus.getNominalV() <= 20.) {
            coef = Math.min(coef, 1.8);
        } else {
            coef = Math.min(coef, 2.0);
        }
        return coef;
    }

    public double getPeakCoefcDirect() {
        // this is the simplified formula only using direct 20Hz Thevenin impedance
        double rc = zd20hz.getReal();
        double xc = zd20hz.getImaginary();

        if (xc == 0.) {
            throw new IllegalArgumentException("Peak current could not be computed because Xth is zero = ");
        }
        return getPeakCoef(rc / xc * 20. / 50.);
    }

    public double getPeakCoefc() {
        double rc = zd20hz.getReal();
        double xc = zd20hz.getImaginary();
        double roc = zh20hz.getReal();
        double xoc = zh20hz.getImaginary();

        if (xc == 0.) {
            throw new IllegalArgumentException("Peak current could not be computed because Xth is zero = ");
        }
        return getPeakCoef((2. * rc + roc) / (2. * xc + xoc) * 20. / 50.);
    }

    public double getIpeakc() {
        return getIk().abs() * getPeakCoefc() * Math.sqrt(2.);
    }

    public Complex getIk() {
        ShortCircuitFault.ShortCircuitType faultType = shortCircuitFault.getType();
        return switch (faultType) {
            case SINGLE_PHASE -> getIk1pp();
            case THREE_PHASE -> getIkpp();
            case LINE_TO_LINE -> getIk2pp();
            case LINE_TO_LINE_WITH_EARTH_CONNECTION -> getIke2epp();
            default -> throw new UnsupportedOperationException("Ik not available for fault type " + faultType);
        };
    }

    public Complex getIkpp() {
        // for a Triphased fault, by definition Ik"(A) = c * Un / (sqrt(3) * Zk)
        double c = norm.getCmaxVoltageFactor(lfBus.getNominalV());
        Complex id = ComplexUtils.polar2Complex(iFortescue.getPositiveMagnitude(), iFortescue.getPositiveAngle()); // id(pu) = Eth(pu) / Zk(pu) // TODO: check if radians
        // Ik"(kA) = c * id(pu) * I(base) / (sqrt(3) * 1000) : the 1000 factor is to move from A to kA
        return id.multiply(c).divide(Math.sqrt(3.) * 1000.).multiply(getIbase());
    }

    public Complex getIk1pp() {
        // for a Monphased fault, by definition Ik"1(A) = c * Un * sqrt(3) / Zk
        double c = norm.getCmaxVoltageFactor(lfBus.getNominalV());
        Complex id = ComplexUtils.polar2Complex(iFortescue.getPositiveMagnitude(), iFortescue.getPositiveAngle()); // id(pu) = Eth(pu) / Zk(pu) // TODO: check if radians
        // Ik"1(kA) = c * id(pu) * sqrt(3) * I(base) / 1000 : the 1000 factor is to move from A to kA
        return id.multiply(c).divide(1000.).multiply(Math.sqrt(3.) * getIbase());
    }

    public Complex getIk2pp() {
        // for a LINE_TO_LINE fault (no ground), by definition Ik2" = c * Un / abs(Zd + Zi + Zf)
        // given that Ib = j * sqrt(3) * tM * [Vinit] / (Zdf + Zif +Zf)  and that Id = Ib * j / sqrt(3) we have Ik2" = c * Id
        double c = norm.getCmaxVoltageFactor(lfBus.getNominalV());
        Complex id = ComplexUtils.polar2Complex(iFortescue.getPositiveMagnitude(), iFortescue.getPositiveAngle());
        return id.multiply(c).divide(1000.).multiply(getIbase());
    }

    public Complex getIk2el2pp() {
        // for a LINE_TO_LINE ground fault , by definition Ik2EL2" = c * Ib / sqrt(3)
        // given that Ib = Io + a².Id + a.Ii
        Complex a = new Complex(-0.5, FastMath.sqrt(3.) / 2);
        double c = norm.getCmaxVoltageFactor(lfBus.getNominalV());
        Complex id = ComplexUtils.polar2Complex(iFortescue.getPositiveMagnitude(), iFortescue.getPositiveAngle());
        Complex io = ComplexUtils.polar2Complex(iFortescue.getZeroMagnitude(), iFortescue.getZeroAngle());
        Complex ii = ComplexUtils.polar2Complex(iFortescue.getNegativeMagnitude(), iFortescue.getNegativeAngle());
        Complex ib = io.add(a.multiply(a).multiply(id)).add(ii.multiply(a));
        return ib.multiply(c).divide(1000. * Math.sqrt(3.)).multiply(getIbase());
    }

    public Complex getIk2el3pp() {
        // for a LINE_TO_LINE ground fault , by definition Ik2EL3" = c * Ic / sqrt(3)
        // given that Ic = Io + a.Id + a².Ii
        Complex a = new Complex(-0.5, FastMath.sqrt(3.) / 2);
        double c = norm.getCmaxVoltageFactor(lfBus.getNominalV());
        Complex id = ComplexUtils.polar2Complex(iFortescue.getPositiveMagnitude(), iFortescue.getPositiveAngle());
        Complex io = ComplexUtils.polar2Complex(iFortescue.getZeroMagnitude(), iFortescue.getZeroAngle());
        Complex ii = ComplexUtils.polar2Complex(iFortescue.getNegativeMagnitude(), iFortescue.getNegativeAngle());
        Complex ic = io.add(a.multiply(a).multiply(ii)).add(id.multiply(a));
        return ic.multiply(c).divide(1000. * Math.sqrt(3.)).multiply(getIbase());
    }

    public Complex getIke2epp() {
        // by definition IkE2E" = Ik2EL3" + Ik2EL2"
        return getIk2el2pp().add(getIk2el3pp());
    }

    public Complex getDefaultIk() {
        // Ik is a default value used for testing
        // IccBase = sqrt(3) * Eth(pu) / Zth(pu) * SB(MVA) * 10e6 / (VB(kV) * 10e3)
        double magnitudeIccBase = Math.sqrt(3.) * iFortescue.getPositiveMagnitude() * 1000. * 100. / lfBus.getNominalV();
        double angleIcc = iFortescue.getPositiveAngle();
        Complex val = ComplexUtils.polar2Complex(magnitudeIccBase, angleIcc);

        // Ik = c * Un / (sqrt(3) * Zk) = c / sqrt(3) * Eth(pu) / Zth(pu) * Sb / Vb
        return val.multiply(norm.getCmaxVoltageFactor(lfBus.getNominalV()) / 1000.);
    }

    public Complex getSk() {
        //Sk" = |Unom|*Ik"*sqrt(3)
        return getIk().multiply(Math.sqrt(3) * lfBus.getV() * lfBus.getNominalV());
    }

    public double getMaxROverX() {
        double maxRatio = 0.0;
        Map<LfBranch, FortescueValue> branchDeltaI1 = getBranchDi1();
        Map<LfBranch, FortescueValue> branchDeltaI2 = getBranchDi2();
        for (LfBranch branch : getLfNetwork().getBranches()) {
            PiModel piModel = branch.getPiModel();
            // we only look at ratio for branches with significant short circuit currents
            if (piModel.getX() >= IMPEDANCE_EPSILON_PU
                    && (branchDeltaI1.get(branch).getPositiveMagnitude() > CURRENT_EPSILON_PU
                    || branchDeltaI2.get(branch).getPositiveMagnitude() > CURRENT_EPSILON_PU)) {
                maxRatio = Math.max(maxRatio, piModel.getR() / piModel.getX());
            }
        }
        return maxRatio;
    }

    public void setTrueVoltageProfileUpdate() {
        isVoltageProfileUpdated = true;
    }

    public void createEmptyFortescueVoltageVector(int nbBuses) {
        List<FortescueValue> busNum2Dv = new ArrayList<>();
        for (int i = 0; i < nbBuses; i++) {
            FortescueValue mdV = new FortescueValue(0., 0.);
            busNum2Dv.add(mdV);
        }
        this.busNum2Dv = busNum2Dv;
    }

    public void fillVoltageInFortescueVector(int busNum, Complex dV) {
        this.busNum2Dv.set(busNum, new FortescueValue(dV.abs(), dV.getArgument()));
    }

    public void fillVoltageInFortescueVector(int busNum, Complex dVd, Complex dVo, Complex dVi) {
        this.busNum2Dv.set(busNum, new FortescueValue(dVd.abs(), dVo.abs(), dVi.abs(), dVd.getArgument(), dVo.getArgument(), dVi.getArgument()));
    }

    public void setLfNetwork(LfNetwork lfNetwork) {
        this.lfNetwork = lfNetwork;
    }
}
