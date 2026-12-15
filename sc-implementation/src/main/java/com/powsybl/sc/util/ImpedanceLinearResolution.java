/**
 * Copyright (c) 2022, Jean-Baptiste Heyberger & Geoffroy Jamgotchian
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 * SPDX-License-Identifier: MPL-2.0
 */
package com.powsybl.sc.util;

import com.powsybl.iidm.network.Network;
import com.powsybl.math.matrix.DenseMatrix;
import com.powsybl.openloadflow.equations.EquationSystem;
import com.powsybl.openloadflow.network.LfBranch;
import com.powsybl.openloadflow.network.LfBus;
import com.powsybl.openloadflow.network.LfNetwork;
import com.powsybl.sc.extensions.FrequencyType;
import com.powsybl.sc.extensions.OpenShortCircuitParameters;
import com.powsybl.shortcircuit.ShortCircuitParameters;
import org.apache.commons.math3.complex.Complex;
import org.apache.commons.math3.util.Pair;

import java.util.*;

import static com.powsybl.sc.extensions.ShortCircuitConstants.IMPEDANCE_CONSISTENCY_TOLERANCE_PU;
import static com.powsybl.sc.util.ShortCircuitHelper.getOrDefaultOpenScParameters;

/**
 * @author Jean-Baptiste Heyberger <jbheyberger at gmail.com>
 */
public class ImpedanceLinearResolution {

    // This class is used to resolve problems with a similar structure
    // [ Vof ] = -tM * inv(Yo) * M * [ Iof ]
    // [ Vdf ] = -tM * inv(Yd) * M * [ Idf ] + tM * [ V(init) ]
    // [ Vif ] = -tM * inv(Yd) * M * [ Iif ]

    //
    // [ Vx ]                        [ Ix ]           [ Vx_init ]
    // [ Vy ] = -t[En]*inv(Y)*[En] * [ Iy ] + t[En] * [ Vy_init ]
    //
    private final Network network;

    private final LfNetwork lfNetwork;

    private final List<CalculationLocation> calculationLocations; // calculation locations where only one bus is required in input

    private final AdmittanceType admittanceType;

    private final ShortCircuitParameters parameters;

    private final List<Complex> initialVoltages;

    private final FrequencyType frequencyType;

    public final Map<LfBus, ImpedanceLinearResolutionResult> results = new HashMap<>();

    public ImpedanceLinearResolution(Network network, LfNetwork lfNetwork, List<CalculationLocation> calculationLocations,
                                     List<Complex> initialVoltages,
                                     AdmittanceType admittanceType,
                                     ShortCircuitParameters parameters,
                                     FrequencyType frequencyType) {
        this.network = Objects.requireNonNull(network);
        this.lfNetwork = Objects.requireNonNull(lfNetwork);
        this.calculationLocations = calculationLocations;
        this.initialVoltages = initialVoltages;
        this.admittanceType = admittanceType;
        this.parameters = Objects.requireNonNull(parameters);
        this.frequencyType = Objects.requireNonNull(frequencyType);
    }

    public ImpedanceLinearResolutionResult getResult(LfBus bus) {
        ImpedanceLinearResolutionResult result = results.get(bus);
        if (result == null) {
            throw new IllegalStateException("No impedance resolution result (" + admittanceType + ", "
                    + frequencyType + ") found for bus: " + bus.getId());
        }
        return result;
    }

    public record ImpedanceUpperTriangle(Complex z12, Complex z21, Complex z22) {
    }

    public class ImpedanceLinearResolutionResult {

        private final LfBus bus;
        private final Complex zthEq;
        private final Complex eth; // Thevenin voltage

        // zknf corresponds to extracted impedance term z(k,nf) from inv(Y) to be able to compute Vk = z(k,nf).icc.
        // k is the bus index of the voltage Vk we want to compute and nf is the index of faulted bus
        private Complex zknf;

        // This is a map to easily access the impedance terms resulting from inv(Y), extracting only useful z(i,j) terms
        // the key stores the number of the bus k at which we want to compute the voltage from formula Vk = z(k,nf).icc, the value stores the resolved value [Res] = inv(Y)*[En],
        // with n of vector [En] corresponding to the studied short circuit fault and values at lines of [Res] corresponding real and imaginary parts at bus in key
        private Map<Integer, Complex> busToZknf;

        private FeedersAtNetwork eqSysFeeders;

        private List<TwoBusImpedanceLinearResolutionResult> twoBusResults; // we store here all necessary information for all two-bus faults with first bus equal to LfBus = bus

        ImpedanceLinearResolutionResult(LfBus bus, Complex zth, Complex eth) {
            this.bus = bus;
            this.zthEq = zth;
            this.eth = eth;
        }

        public LfBus getBus() {
            return bus;
        }

        public Complex getEth() {
            return eth;
        }

        public Complex getZthEq() {
            return zthEq;
        }

        public Map<Integer, Complex> getBusToZknf() {
            return busToZknf;
        }

        public Complex getZknf() {
            return zknf;
        }

        public FeedersAtNetwork getEqSysFeeders() {
            return eqSysFeeders;
        }

        public List<TwoBusImpedanceLinearResolutionResult> getTwoBusResults() {
            return twoBusResults;
        }

        public void updatezknf(Complex enBus) {
            this.zknf = enBus;
        }

        public void updateWithVoltagesdelta(AdmittanceMatrix y, DenseMatrix dEn, int numDef, FeedersAtNetwork feeders) {
            busToZknf = y.getDeltaV(dEn, numDef);
            eqSysFeeders = feeders; // contains necessary data to update the contribution of feeders for each short circuit
        }

        public void printResult() {
            System.out.println(" Zth(" + bus.getId() + ") = " + zthEq);

            if (parameters.isWithVoltageResult()) {
                /*for (Map.Entry<Integer, Double> b : dvr1.entrySet()) {
                    int busi = b.getKey();
                    double dv = b.getValue();
                    System.out.println(" busNum[" + busi + "] : dvr = " +  dv);
                    System.out.println(" busNum[" + busi + "] : dvi = " +  dvi1.get(busi));
                }*/
            }
        }

        public void addTwoBusResult(LfBus bus2, Complex initV2, ImpedanceUpperTriangle zT, int numBus2Fault) {
            // numBus2Fault is store to easily get the extraction vector for the second bus, in order to compute the full voltage export if required
            TwoBusImpedanceLinearResolutionResult twoBusResult = new TwoBusImpedanceLinearResolutionResult(
                    bus2, initV2, zT, numBus2Fault);

            if (twoBusResults == null) {
                twoBusResults = new ArrayList<>();
            }
            twoBusResults.add(twoBusResult);
        }
    }

    public static void checkMatrixExtractionConsistency(Complex z1, Complex z2, LfBus lfBus1, LfBus lfBus2) {

        String bus1Id = lfBus1.getId();
        String bus2Id = lfBus2.getId();

        if (Math.abs(z1.getReal() - z2.getReal()) > IMPEDANCE_CONSISTENCY_TOLERANCE_PU) {
            throw new IllegalArgumentException(
                    "Impedance block values rth : z11 and Z22 of nodes Bus1 = {" + bus1Id + "} and Bus2 = {" + bus2Id +
                            "} have inconsitant values z11= " + z1.getReal() + " y1i2i=" + z2.getReal());
        }

        if (Math.abs(z2.getImaginary() - z1.getImaginary()) > IMPEDANCE_CONSISTENCY_TOLERANCE_PU) {
            throw new IllegalArgumentException(
                    "Impedance block values xth : z12 and Z21 of nodes Bus1 = {" + bus1Id + "} and Bus2 = {" + bus2Id +
                            "} have inconsitant values z12= " + z1.getImaginary() + " z21=" + z2.getImaginary());
        }
    }

    // By construction each 2x2 block of inv(Y) * En is:
    // Zij = [ rij  -xij ] --> zij    (read in column colX)
    //       [ xij   rij ] --> zijBis (read in column colY)
    // both readings must be consistent
    private static Complex extractImpedance(DenseMatrix z, int colX, int colY, int numFault, LfBus bus1, LfBus bus2) {
        Complex zij = new Complex(z.get(colX, 2 * numFault), -z.get(colX, 2 * numFault + 1));
        Complex zijBis = new Complex(z.get(colY, 2 * numFault + 1), z.get(colY, 2 * numFault));
        checkMatrixExtractionConsistency(zij, zijBis, bus1, bus2);
        return zij;
    }

    public static LfBus getLfBusFromIidmBranch(String iidmBranchId, int branchSide, LfNetwork lfNetwork) {
        LfBus bus = null;
        for (LfBranch lfBranch : lfNetwork.getBranches()) {
            String branchId = lfBranch.getId();
            LfBranch.BranchType lfType = lfBranch.getBranchType();

            if (lfType == LfBranch.BranchType.LINE || lfType == LfBranch.BranchType.TRANSFO_2) {
                if (iidmBranchId.equals(branchId)) {
                    if (branchSide == 1) {
                        bus = lfBranch.getBus1();

                    } else {
                        bus = lfBranch.getBus2();
                    }
                    break;
                }
            } else if (lfType == LfBranch.BranchType.TRANSFO_3_LEG_1) {
                String legId = iidmBranchId + "_leg_1";
                if (legId.equals(branchId) && branchSide == 1) {
                    // assumption made: side 2 bus is always the star bus of the T3W
                    bus = lfBranch.getBus1();
                    break;
                }

            } else if (lfType == LfBranch.BranchType.TRANSFO_3_LEG_2) {
                String legId = iidmBranchId + "_leg_2";
                if (legId.equals(branchId) && branchSide == 2) {
                    // assumption made: side 2 bus is always the star bus of the T3W
                    bus = lfBranch.getBus1();
                    break;
                }

            } else if (lfType == LfBranch.BranchType.TRANSFO_3_LEG_3) {
                String legId = iidmBranchId + "_leg_3";
                if (legId.equals(branchId) && branchSide == 3) {
                    // assumption made: side 2 bus is always the star bus of the T3W
                    bus = lfBranch.getBus1();
                    break;
                }
            }
        }
        return bus;

    }

    public void run() {
        OpenShortCircuitParameters openScParameters = getOrDefaultOpenScParameters(parameters);
        FeedersAtNetwork equationsSystemFeeders = new FeedersAtNetwork();
        AdmittanceEquationSystemCreator equationSystemCreator = new AdmittanceEquationSystemCreator(network, lfNetwork, initialVoltages,
                admittanceType, parameters, openScParameters);
        EquationSystem<VariableType, EquationType> equationSystem
                = equationSystemCreator.create(equationsSystemFeeders, frequencyType);

        List<LfBus> inputBuses = new ArrayList<>();
        List<Pair<LfBus, LfBus>> busPairList = new ArrayList<>();

        for (CalculationLocation locationInfo : calculationLocations) {
            String iidmBranchId = locationInfo.getIidmBusInfo().getKey();
            int branchSide = locationInfo.getIidmBusInfo().getValue();

            LfBus bus1 = getLfBusFromIidmBranch(iidmBranchId, branchSide, lfNetwork);
            if (bus1 != null) {
                if (!inputBuses.contains(bus1)) {
                    inputBuses.add(bus1);
                }
                locationInfo.setLfBusInfo(bus1.getId());
            }
            boolean needsSecondBus = locationInfo.getLocationType() == CalculationLocation.LocationType.LINE
                    || locationInfo.getLocationType() == CalculationLocation.LocationType.BIPHASED_COMMON_SUPPORT;
            if (needsSecondBus) {
                String iidmBranchId2 = locationInfo.getIidmBus2Info().getKey();
                int branchSide2 = locationInfo.getIidmBus2Info().getValue();
                LfBus bus2 = getLfBusFromIidmBranch(iidmBranchId2, branchSide2, lfNetwork);
                if (bus2 != null) {
                    if (!inputBuses.contains(bus2)) {
                        inputBuses.add(bus2);
                    }
                    locationInfo.setLfBus2Info(bus2.getId());
                    if (bus1 != null) {
                        busPairList.add(new Pair<>(bus1, bus2));
                    }
                }
            }
        }

        // Build of the structure of the extraction matrices
        //               <------------------->  N
        //          ^ [ .....   0    0   ..... ]
        //          | [         0    0         ]
        //          | [                        ]     M = y.getRowCount()
        // [En] = M | [         1    0         ]     N = 2 * inputBuses.size()
        //          | [         0    1         ]
        //          | [                        ]
        //          | [         0    0         ]
        //          - [ .....   0    0   ......]
        //                      ^    ^
        //                  En_x_k   |
        //                        En_y_k
        //
        //  - En_x_k is the vector t[ 0 0 ... 0 0 1 0 0 0 ... 0 0 ] where 1 corresponds to the line/column of the bus k where the real part of Z matrix is modelled
        //  - En_y_k is the vector t[ 0 0 ... 0 0 0 1 0 0 ... 0 0 ] where 1 corresponds to the line/column of the bus k where the imaginary part of Z matrix is modelled

        // Step 1 : build the extraction vectors
        try (AdmittanceMatrix yd = new AdmittanceMatrix(equationSystem, openScParameters.getMatrixFactory(), lfNetwork)) {

            DenseMatrix en = new DenseMatrix(yd.getRowCount(), 2 * inputBuses.size());
            List<Integer> tEn2Col = new ArrayList<>();

            int numBusFault = 0;
            for (LfBus lfBus : inputBuses) {

                int yRowx = yd.getRowBus(lfBus.getNum(), EquationType.BUS_YR);
                int yColx = yd.getColBus(lfBus.getNum(), VariableType.BUS_VR);
                int yRowy = yd.getRowBus(lfBus.getNum(), EquationType.BUS_YI);
                int yColy = yd.getColBus(lfBus.getNum(), VariableType.BUS_VI);

                //Step 2: fill the extraction matrices based on each extraction vector
                // [tEn_x][1,j]= 1 if j = yColRth and 0 else
                // [tEn_y][1,j]= 1 if j = yColXth and 0 else
                //tEn.add(2 * numBusFault, yColx, 1.0);
                //tEn.add(2 * numBusFault + 1, yColy, 1.0);

                //the extraction matrix tEn is replaced by a list to directly get the elements rth and xth in inv(Y) * En as tEn is very sparse
                tEn2Col.add(yColx);
                tEn2Col.add(yColy);

                // [En_x][i,1]= 1 if i = yRowRth and 0 else
                // [En_y][i,1]= 1 if i = yRowXth and 0 else
                en.add(yRowx, 2 * numBusFault, 1.0);
                en.add(yRowy, 2 * numBusFault + 1, 1.0);

                numBusFault++;
            }

            //Step 3 : use the LU inversion of Y to get Rth and Xth
            DenseMatrix zfromLu = en;
            yd.solveTransposed(zfromLu);

            // Each diagonal bloc of tEn * inv(Y) * En is:
            //     [Zkk] = [ r -x ]
            //             [ x  r ]

            //DenseMatrix z = (DenseMatrix) tEn.times(en);

            numBusFault = 0;
            for (LfBus lfBus : inputBuses) {

                int yRow1x = yd.getRowBus(lfBus.getNum(), EquationType.BUS_YR);
                int yRow1y = yd.getRowBus(lfBus.getNum(), EquationType.BUS_YI);

                Complex eth = initialVoltages.get(lfBus.getNum());

                // This is equivalent to get the diagonal blocks of tEn * inv(Y) * En but taking advantage of the sparsity of tEn
                // The diagonal terms of the impedance matrix are the Thevenin impedance at each corresponding bus
                Complex zth = extractImpedance(zfromLu, tEn2Col.get(2 * numBusFault), tEn2Col.get(2 * numBusFault + 1), numBusFault, lfBus, lfBus);

                ImpedanceLinearResolutionResult res = new ImpedanceLinearResolutionResult(lfBus, zth, eth);

                //step 4 : add deltaVoltage vectors if required
                //extract values at the faulting bus that will be used to compute the post-fault voltage delta at bus

                // [ V ] = -inv(Y) * M * [ Icc ] + [ V(init) ]
                // Where is the short circuit current vector [Icc] = [ 0 ; 0 .... 0 ; icc ; 0 .... 0 ; 0 ] with non zero term corresponds to faulted node nf
                // Where [V] is the resulting voltage profile avec short circuit, [V] = [ V1 ; V2 ; ..... ; Vk ; .... ; Vm ]
                // Vk = z(k,nf) . icc
                // we need then to extract z(k,nf) if we want to compute updated Vk from computed icc value

                Complex zknf = new Complex(zfromLu.get(yRow1x, 2 * numBusFault), zfromLu.get(yRow1y, 2 * numBusFault));

                res.updatezknf(zknf);

                // handle biphased common support faults extra data
                for (Pair<LfBus, LfBus> busPair : busPairList) {
                    LfBus bus1 = busPair.getKey();
                    if (bus1 == lfBus) {
                        // lfbus is also the first bus for a biphased common support, we store as an extension necessary additional data for the linear resolution post-processing
                        LfBus bus2 = busPair.getValue();
                        int yCol1x = yd.getColBus(lfBus.getNum(), VariableType.BUS_VR);
                        int yCol1y = yd.getColBus(lfBus.getNum(), VariableType.BUS_VI);
                        int yCol2x = yd.getColBus(bus2.getNum(), VariableType.BUS_VR);
                        int yCol2y = yd.getColBus(bus2.getNum(), VariableType.BUS_VI);

                        int numBus2Fault = inputBuses.indexOf(bus2); // column of the extraction matrix of bus2
                        if (numBus2Fault < 0) {
                            throw new IllegalArgumentException(" Second bus = " + bus2.getId() + " of bi-phased or branch fault : not found in the extraction matrix");
                        }

                        Complex z22 = extractImpedance(zfromLu, yCol2x, yCol2y, numBus2Fault, lfBus, bus2);
                        Complex z21 = extractImpedance(zfromLu, yCol2x, yCol2y, numBusFault, lfBus, bus2);
                        Complex z12 = extractImpedance(zfromLu, yCol1x, yCol1y, numBus2Fault, lfBus, bus2);
                        Complex eth2 = initialVoltages.get(bus2.getNum());

                        res.addTwoBusResult(bus2, eth2, new ImpedanceUpperTriangle(z12, z21, z22), numBus2Fault);
                    }
                }

                //if required, do the same for all buses from the grid (voltage profile is only computed at frequency 50Hz)
                if (parameters.isWithVoltageResult() && frequencyType == FrequencyType.FREQ_50_HZ) {
                    // This equivalent to store  inv(Y)*[En]
                    res.updateWithVoltagesdelta(yd, zfromLu, numBusFault, equationsSystemFeeders);
                    if (res.twoBusResults != null) {
                        // update for each biphased common support fault
                        for (TwoBusImpedanceLinearResolutionResult twoBusResultPart : res.twoBusResults) {
                            twoBusResultPart.updateWithVoltagesdelta2(yd, zfromLu);
                        }
                    }
                }

                //res.printResult();

                this.results.put(lfBus, res);
                numBusFault++;
            }
        }
    }

}
