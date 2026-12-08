package com.paqrap.solver;

import com.paqrap.model.*;

import java.util.*;

/**
 * Adaptive Large Neighborhood Search (ALNS) Metaheuristic Solver for PaqRap VRP.
 *
 * Implements the framework proposed by Ropke and Pisinger (2006):
 * - Destroy Operators: Random, Worst-Cost, Shaw (Relatedness), Route-Removal, Late-Order Removal.
 * - Repair Operators: Greedy Insertion, Regret-2 and Regret-3 Insertion, Urgency (EDF) Insertion, Vehicle-Speed Aware Insertion,
 *   all with incremental (per-route) evaluation.
 * - Final local search (relocate + swap) on the best solution found.
 * - Adaptive Weight Mechanism: Roulette-wheel operator selection with segment-based score updating.
 * - Acceptance Criterion: Simulated Annealing (SA) with geometric temperature cooling.
 */
public class ALNSOptimizer implements RouteOptimizer {

    public static class ALNSConfig {
        public int maxIterations = 250;
        public double coolingRate = 0.985;
        public double startTemperature = -1.0; // Auto-calibrated if <= 0
        public double minTemperature = 0.01;
        public double minDestroyRatio = 0.10;
        public double maxDestroyRatio = 0.35;
        public int segmentSize = 25; // Iterations per weight update segment
        public double reactionFactor = 0.20; // Rho parameter for smoothing weight adaptation
        public double weightMin = 0.10; // Minimum weight to prevent operator starvation
        public double scoreBest = 30.0;    // Sigma 1: New global best solution
        public double scoreBetter = 15.0;  // Sigma 2: Accepted solution better than current
        public double scoreAccepted = 5.0; // Sigma 3: Accepted solution worse than current (SA)
        public double scoreRejected = 0.0; // Sigma 4: Rejected solution
        public boolean verboseLogging = true;
        public long randomSeed = 20260910L;
        public long maxTimeMs = 0; // Límite de tiempo real por ejecución (0 = sin límite)
    }

    public static class OperatorStats {
        public final String name;
        public double weight;
        public int usageCount;
        public double scoreSum;
        public int globalImprovements;
        public int localImprovements;
        public int acceptedCount;

        public OperatorStats(String name, double initialWeight) {
            this.name = name;
            this.weight = initialWeight;
            this.usageCount = 0;
            this.scoreSum = 0.0;
            this.globalImprovements = 0;
            this.localImprovements = 0;
            this.acceptedCount = 0;
        }
    }

    /** Fracción del tiempo para destruir y reparar; el resto queda para la búsqueda local final. */
    private static final double FRACCION_TIEMPO_ALNS = 0.8;
    /** Tope de la búsqueda local final cuando la ejecución no tiene límite de tiempo. */
    private static final long TIEMPO_BUSQUEDA_LOCAL_SIN_LIMITE_MS = 500;

    private final ALNSConfig config;
    private final SolutionEvaluator evaluator;
    private final Random rand;
    private final List<String> logs;

    private final List<OperatorStats> destroyStats;
    private final List<OperatorStats> repairStats;

    public ALNSOptimizer() {
        this(new ALNSConfig());
    }

    public ALNSOptimizer(ALNSConfig config) {
        this.config = config;
        this.evaluator = new SolutionEvaluator();
        this.rand = new Random(config.randomSeed);
        this.logs = new ArrayList<>();

        this.destroyStats = new ArrayList<>();
        this.destroyStats.add(new OperatorStats("Random-Destroy", 1.0));
        this.destroyStats.add(new OperatorStats("WorstCost-Destroy", 1.0));
        this.destroyStats.add(new OperatorStats("ShawRelatedness-Destroy", 1.0));
        this.destroyStats.add(new OperatorStats("RouteRemoval-Destroy", 1.0));
        this.destroyStats.add(new OperatorStats("LateOrder-Destroy", 1.0));

        this.repairStats = new ArrayList<>();
        this.repairStats.add(new OperatorStats("Greedy-Repair", 1.0));
        this.repairStats.add(new OperatorStats("Regret2-Repair", 1.0));
        this.repairStats.add(new OperatorStats("UrgencyEDF-Repair", 1.0));
        this.repairStats.add(new OperatorStats("VehicleSpeedAware-Repair", 1.0));
        this.repairStats.add(new OperatorStats("Regret3-Repair", 1.0));
    }

    @Override
    public String getAlgorithmName() {
        return "ALNS (Adaptive Large Neighborhood Search)";
    }

    @Override
    public List<String> getLogs() {
        return Collections.unmodifiableList(logs);
    }

    public List<OperatorStats> getDestroyStats() {
        return Collections.unmodifiableList(destroyStats);
    }

    public List<OperatorStats> getRepairStats() {
        return Collections.unmodifiableList(repairStats);
    }

    @Override
    public Solution solve(Solution initialSolution) {
        return solve(initialSolution, new ArrayList<>(), new ArrayList<>(), new ArrayList<>());
    }

    public Solution solve(Solution initialSolution, List<Maintenance> maintenances, List<Breakdown> breakdowns, List<Roadblock> roadblocks) {
        Solution currentSolution = initialSolution.cloneSolution();
        for (Route r : currentSolution.getRoutes()) {
            r.setRoadblocks(roadblocks);
        }
        evaluator.evaluate(currentSolution);

        Solution bestSolution = currentSolution.cloneSolution();
        for (Route r : bestSolution.getRoutes()) {
            r.setRoadblocks(roadblocks);
        }

        int totalOrders = countTotalOrders(currentSolution);
        if (totalOrders == 0) {
            log("ALNS: No hay pedidos en la solución inicial. Terminando.");
            return bestSolution;
        }

        double temperature = config.startTemperature;
        if (temperature <= 0) {
            temperature = Math.max(10.0, (currentSolution.getFitness() * 0.05) / Math.log(2.0));
        }

        int totalAccepted = 0;
        int totalGlobalImprovements = 0;
        int weightUpdateCount = 0;

        log("=== INICIO ADAPTIVE LARGE NEIGHBORHOOD SEARCH (ALNS) ===");
        log(String.format("Solución Inicial - Costo: S/%.2f, Distancia: %.2f km, Fitness: %.2f, Sin Asignar: %d",
                currentSolution.getTotalMonetaryCost(), currentSolution.getTotalDistanceKm(),
                currentSolution.getFitness(), currentSolution.getUnassignedOrders().size()));
        log(String.format("Configuración ALNS: Iteraciones=%d, T0=%.2f, CoolingRate=%.4f, Segmento=%d, Destrucción=[%.0f%%..%.0f%%]",
                config.maxIterations, temperature, config.coolingRate, config.segmentSize,
                config.minDestroyRatio * 100.0, config.maxDestroyRatio * 100.0));

        long startMs = System.currentTimeMillis();
        for (int iter = 1; iter <= config.maxIterations; iter++) {
            if (config.maxTimeMs > 0 && System.currentTimeMillis() - startMs > config.maxTimeMs * FRACCION_TIEMPO_ALNS) {
                log(String.format("ALNS: límite de tiempo alcanzado en la iteración %d.", iter));
                break;
            }
            int minQ = Math.max(1, (int) Math.round(totalOrders * config.minDestroyRatio));
            int maxQ = Math.max(minQ, (int) Math.round(totalOrders * config.maxDestroyRatio));
            maxQ = Math.min(totalOrders, maxQ);
            int q = minQ + (maxQ > minQ ? rand.nextInt(maxQ - minQ + 1) : 0);

            int destroyIndex = selectRouletteOperator(destroyStats);
            int repairIndex = selectRouletteOperator(repairStats);

            OperatorStats dOp = destroyStats.get(destroyIndex);
            OperatorStats rOp = repairStats.get(repairIndex);

            dOp.usageCount++;
            rOp.usageCount++;

            Solution neighbor = currentSolution.cloneSolution();
            for (Route r : neighbor.getRoutes()) {
                r.setRoadblocks(roadblocks);
            }

            List<Order> destroyedPool = applyDestroyOperator(destroyIndex, neighbor, q);
            applyRepairOperator(repairIndex, neighbor, destroyedPool);

            // Filtrado de viabilidad según restricciones de Ángel
            if (!neighbor.isFeasible(maintenances, breakdowns)) {
                continue;
            }

            double candidateFitness = evaluator.evaluate(neighbor);
            double currentFitness = currentSolution.getFitness();
            double bestFitness = bestSolution.getFitness();

            double deltaFitness = candidateFitness - currentFitness;
            double scoreAwarded;
            boolean accepted = false;

            if (candidateFitness < bestFitness - 1e-4) {
                bestSolution = neighbor.cloneSolution();
                currentSolution = neighbor.cloneSolution();
                scoreAwarded = config.scoreBest;
                accepted = true;
                totalGlobalImprovements++;
                totalAccepted++;
                dOp.globalImprovements++;
                rOp.globalImprovements++;
                dOp.acceptedCount++;
                rOp.acceptedCount++;

                if (config.verboseLogging) {
                    log(String.format("Iter %3d: [MEJORA GLOBAL ALNS] Fitness: %.2f | Costo: S/%.2f | Temp: %.2f | Ops: [%s + %s] | q=%d",
                            iter, bestSolution.getFitness(), bestSolution.getTotalMonetaryCost(), temperature,
                            dOp.name, rOp.name, q));
                }
            } else if (candidateFitness < currentFitness - 1e-4) {
                currentSolution = neighbor.cloneSolution();
                scoreAwarded = config.scoreBetter;
                accepted = true;
                totalAccepted++;
                dOp.localImprovements++;
                rOp.localImprovements++;
                dOp.acceptedCount++;
                rOp.acceptedCount++;
            } else {
                double acceptProb = Math.exp(-deltaFitness / Math.max(temperature, 1e-6));
                if (rand.nextDouble() < acceptProb) {
                    currentSolution = neighbor.cloneSolution();
                    scoreAwarded = config.scoreAccepted;
                    accepted = true;
                    totalAccepted++;
                    dOp.acceptedCount++;
                    rOp.acceptedCount++;
                } else {
                    scoreAwarded = config.scoreRejected;
                    accepted = false;
                }
            }

            dOp.scoreSum += scoreAwarded;
            rOp.scoreSum += scoreAwarded;

            temperature = Math.max(config.minTemperature, temperature * config.coolingRate);

            if (iter % config.segmentSize == 0) {
                updateOperatorWeights(destroyStats);
                updateOperatorWeights(repairStats);
                weightUpdateCount++;

                if (config.verboseLogging) {
                    log(String.format("Iter %3d: [ADAPTACIÓN DE PESOS ALNS #%d] Mejor Fitness: %.2f | Temp: %.2f | Aceptaciones: %d/%d",
                            iter, weightUpdateCount, bestSolution.getFitness(), temperature, totalAccepted, iter));
                }
            }
        }

        // Intensificación: lo que queda del tiempo (al menos una fracción reservada) pule la mejor solución.
        long hastaMs = config.maxTimeMs > 0 ? startMs + config.maxTimeMs : System.currentTimeMillis() + TIEMPO_BUSQUEDA_LOCAL_SIN_LIMITE_MS;
        busquedaLocal(bestSolution, hastaMs);
        evaluator.evaluate(bestSolution);

        double initialFitness = initialSolution.getFitness();
        double finalFitness = bestSolution.getFitness();
        double improvementPct = (initialFitness > 0) ? ((initialFitness - finalFitness) / initialFitness) * 100.0 : 0.0;

        log("=== RESUMEN DE OPTIMIZACIÓN ALNS ===");
        log(String.format("Fitness Final: %.2f (Mejora: %.2f%%)", finalFitness, improvementPct));
        log(String.format("Costo Operativo Final: S/%.2f | Distancia Total: %.2f km",
                bestSolution.getTotalMonetaryCost(), bestSolution.getTotalDistanceKm()));
        log(String.format("Total Mejoras Globales: %d | Total Soluciones Aceptadas: %d / %d",
                totalGlobalImprovements, totalAccepted, config.maxIterations));

        log("\n--- Rendimiento de Operadores de Destrucción (Destroy) ---");
        for (OperatorStats s : destroyStats) {
            log(String.format(" %-24s: Usos=%3d | MejorasGlob=%2d | Aceptadas=%3d | PesoFinal=%.3f",
                    s.name, s.usageCount, s.globalImprovements, s.acceptedCount, s.weight));
        }

        log("\n--- Rendimiento de Operadores de Reconstrucción (Repair) ---");
        for (OperatorStats s : repairStats) {
            log(String.format(" %-24s: Usos=%3d | MejorasGlob=%2d | Aceptadas=%3d | PesoFinal=%.3f",
                    s.name, s.usageCount, s.globalImprovements, s.acceptedCount, s.weight));
        }

        return bestSolution;
    }

    // =========================================================================
    // DESTROY OPERATORS
    // =========================================================================

    private List<Order> applyDestroyOperator(int operatorIndex, Solution solution, int q) {
        switch (operatorIndex) {
            case 0:
                return destroyRandom(solution, q);
            case 1:
                return destroyWorstCost(solution, q);
            case 2:
                return destroyShawRelatedness(solution, q);
            case 3:
                return destroyRouteRemoval(solution, q);
            case 4:
                return destroyLateOrders(solution, q);
            default:
                return destroyRandom(solution, q);
        }
    }

    /**
     * Operator 1: Random Removal.
     * Uniformly removes q randomly selected customer orders.
     */
    private List<Order> destroyRandom(Solution solution, int q) {
        List<Order> removed = new ArrayList<>();
        List<OrderRef> allAssigned = getAllAssignedOrders(solution);
        if (allAssigned.isEmpty()) return removed;

        Collections.shuffle(allAssigned, rand);
        int toRemove = Math.min(q, allAssigned.size());

        Set<Order> ordersToRemove = new HashSet<>();
        for (int i = 0; i < toRemove; i++) {
            ordersToRemove.add(allAssigned.get(i).order);
        }

        removeOrdersFromSolution(solution, ordersToRemove, removed);
        return removed;
    }

    /**
     * Operator 2: Worst-Cost Removal.
     * Identifies orders that contribute the most to route cost and travel distance.
     * Uses randomized power-law selection (p=3) to prevent determinism.
     */
    private List<Order> destroyWorstCost(Solution solution, int q) {
        List<Order> removed = new ArrayList<>();
        List<OrderRef> allAssigned = getAllAssignedOrders(solution);
        if (allAssigned.isEmpty()) return removed;

        // Calculate cost saving if each order is removed
        List<OrderCostSaving> savings = new ArrayList<>();
        for (OrderRef ref : allAssigned) {
            double currentCost = ref.route.getCost();
            double saving = calculateRemovalCostSaving(ref.route, ref.index);
            savings.add(new OrderCostSaving(ref.order, ref.route, ref.index, saving));
        }

        // Sort descending by cost savings (highest saving first)
        savings.sort((a, b) -> Double.compare(b.saving, a.saving));

        Set<Order> ordersToRemove = new HashSet<>();
        double p = 3.0; // Randomization parameter
        int remaining = Math.min(q, savings.size());

        while (ordersToRemove.size() < remaining && !savings.isEmpty()) {
            double r = rand.nextDouble();
            int selectedIndex = (int) Math.floor(savings.size() * Math.pow(r, p));
            selectedIndex = Math.min(selectedIndex, savings.size() - 1);

            OrderCostSaving chosen = savings.remove(selectedIndex);
            ordersToRemove.add(chosen.order);
        }

        removeOrdersFromSolution(solution, ordersToRemove, removed);
        return removed;
    }

    /**
     * Operator 3: Shaw (Relatedness) Removal.
     * Removes orders that are closely related in terms of distance, deadline, and package quantity.
     */
    private List<Order> destroyShawRelatedness(Solution solution, int q) {
        List<Order> removed = new ArrayList<>();
        List<OrderRef> allAssigned = getAllAssignedOrders(solution);
        if (allAssigned.isEmpty()) return removed;

        // Pick a random seed order
        OrderRef seedRef = allAssigned.get(rand.nextInt(allAssigned.size()));
        Order seedOrder = seedRef.order;

        // Normalization bounds
        double maxDist = 45.0; // Approx max distance across 30x30 matrix
        double maxDeadlineDiff = 36.0;
        double maxDemandDiff = 4.0;

        double phiDist = 0.50;
        double phiTime = 0.35;
        double phiDemand = 0.15;

        List<OrderRelatedness> relatednessList = new ArrayList<>();
        for (OrderRef ref : allAssigned) {
            if (ref.order.equals(seedOrder)) continue;

            double dist = seedOrder.getDestination().distanceTo(ref.order.getDestination());
            double timeDiff = Math.abs(seedOrder.getDeadlineHours() - ref.order.getDeadlineHours());
            double demandDiff = Math.abs(seedOrder.getQuantity() - ref.order.getQuantity());

            double rScore = phiDist * (dist / maxDist)
                    + phiTime * (timeDiff / maxDeadlineDiff)
                    + phiDemand * (demandDiff / maxDemandDiff);

            relatednessList.add(new OrderRelatedness(ref.order, rScore));
        }

        // Sort ascending by relatedness score (lower score = more related)
        relatednessList.sort(Comparator.comparingDouble(a -> a.score));

        Set<Order> ordersToRemove = new HashSet<>();
        ordersToRemove.add(seedOrder);

        double p = 3.0;
        int target = Math.min(q, allAssigned.size());

        while (ordersToRemove.size() < target && !relatednessList.isEmpty()) {
            double r = rand.nextDouble();
            int index = (int) Math.floor(relatednessList.size() * Math.pow(r, p));
            index = Math.min(index, relatednessList.size() - 1);

            OrderRelatedness chosen = relatednessList.remove(index);
            ordersToRemove.add(chosen.order);
        }

        removeOrdersFromSolution(solution, ordersToRemove, removed);
        return removed;
    }

    /**
     * Operator 4: Route Removal.
     * Selects one or two non-empty routes and removes their orders to encourage vehicle consolidation.
     */
    private List<Order> destroyRouteRemoval(Solution solution, int q) {
        List<Order> removed = new ArrayList<>();
        List<Route> nonEmptyRoutes = new ArrayList<>();
        for (Route r : solution.getRoutes()) {
            if (!r.getOrders().isEmpty()) {
                nonEmptyRoutes.add(r);
            }
        }

        if (nonEmptyRoutes.isEmpty()) return removed;

        Collections.shuffle(nonEmptyRoutes, rand);
        Set<Order> ordersToRemove = new HashSet<>();

        for (Route r : nonEmptyRoutes) {
            for (Order o : r.getOrders()) {
                ordersToRemove.add(o);
                if (ordersToRemove.size() >= q) break;
            }
            if (ordersToRemove.size() >= q) break;
        }

        removeOrdersFromSolution(solution, ordersToRemove, removed);
        return removed;
    }

    /**
     * Operator 5: Late / Critical Order Removal.
     * Specifically removes orders that are late or close to expiration (ROJO or AMBAR).
     */
    private List<Order> destroyLateOrders(Solution solution, int q) {
        List<Order> removed = new ArrayList<>();
        List<OrderRef> allAssigned = getAllAssignedOrders(solution);
        if (allAssigned.isEmpty()) return removed;

        List<OrderUrgency> urgencyList = new ArrayList<>();
        for (Route r : solution.getRoutes()) {
            double[] deliveryTimes = new double[r.getOrders().size()];
            r.calculateDeliveryTimesAndLateCount(deliveryTimes);

            for (int i = 0; i < r.getOrders().size(); i++) {
                Order order = r.getOrders().get(i);
                double delivTime = deliveryTimes[i];
                double margin = order.getDeadlineHours() - delivTime; // Negative if late
                urgencyList.add(new OrderUrgency(order, margin));
            }
        }

        // Sort ascending by margin: late orders first (negative margins first)
        urgencyList.sort(Comparator.comparingDouble(a -> a.margin));

        Set<Order> ordersToRemove = new HashSet<>();
        int target = Math.min(q, urgencyList.size());
        for (int i = 0; i < target; i++) {
            ordersToRemove.add(urgencyList.get(i).order);
        }

        removeOrdersFromSolution(solution, ordersToRemove, removed);
        return removed;
    }

    // =========================================================================
    // REPAIR OPERATORS
    // =========================================================================
    //
    // Evaluación incremental: el fitness es la suma del costo de cada ruta más la penalidad de los pedidos sin asignar,
    // así que insertar un pedido solo cambia el costo de la ruta que lo recibe. Antes cada posición candidata
    // re-evaluaba la solución completa (todas las rutas); ahora se compara contra el costo guardado de esa ruta y,
    // tras cada inserción, solo se recalculan las inserciones en la ruta modificada ({@link TablaInsercion}).
    // Con el mismo tiempo, la búsqueda recorre muchas más soluciones.

    private void applyRepairOperator(int operatorIndex, Solution solution, List<Order> unassignedPool) {
        // Also combine with any previously unassigned orders in solution
        List<Order> pool = new ArrayList<>(unassignedPool);
        pool.addAll(solution.getUnassignedOrders());
        solution.getUnassignedOrders().clear();
        if (pool.isEmpty()) return;

        TablaInsercion tabla = new TablaInsercion(solution.getRoutes(), pool, operatorIndex == 3);
        switch (operatorIndex) {
            case 1 -> insertarPorArrepentimiento(tabla, 2);
            case 2 -> repairUrgencyEDF(tabla);
            case 4 -> insertarPorArrepentimiento(tabla, 3);
            default -> insertarPorArrepentimiento(tabla, 1); // 0: greedy; 3: greedy con preferencia por unidades rápidas
        }
        for (int p = 0; p < pool.size(); p++) {
            if (!tabla.insertado[p]) solution.getUnassignedOrders().add(pool.get(p));
        }
    }

    /**
     * Operadores 1, 2, 4 y 5: inserción por arrepentimiento (regret-k). Con k = 1 es la inserción voraz (Greedy y
     * VehicleSpeedAware): en cada paso entra el pedido cuya mejor inserción sube menos el costo. Con k ≥ 2 entra primero
     * el pedido que más se perdería si no toma ya su mejor ruta (suma de las diferencias con sus k-1 siguientes
     * alternativas): los pedidos con plazo corto o con pocas unidades que lleguen a tiempo se ubican antes de que otros
     * les quiten el lugar. Si un pedido tiene menos de k alternativas, cada alternativa faltante cuenta como una pérdida
     * grande, así se prioriza.
     */
    private void insertarPorArrepentimiento(TablaInsercion tabla, int k) {
        int n = tabla.pedidos.size();
        int rutas = tabla.rutas.size();
        double[] mejores = new double[k];
        int[] rutaMejor = new int[1];
        while (true) {
            int elegido = -1, rutaElegida = -1;
            double mejorRegret = -Double.MAX_VALUE, mejorDelta = Double.MAX_VALUE;
            for (int p = 0; p < n; p++) {
                if (tabla.insertado[p]) continue;
                Arrays.fill(mejores, Double.MAX_VALUE);
                rutaMejor[0] = -1;
                for (int r = 0; r < rutas; r++) {
                    double d = tabla.delta[p][r];
                    if (d == Double.MAX_VALUE) continue;
                    for (int j = 0; j < k; j++) {
                        if (d < mejores[j]) {
                            System.arraycopy(mejores, j, mejores, j + 1, k - j - 1);
                            mejores[j] = d;
                            if (j == 0) rutaMejor[0] = r;
                            break;
                        }
                    }
                }
                if (rutaMejor[0] < 0) continue; // no cabe en ninguna unidad: queda sin asignar
                double regret = 0.0;
                for (int j = 1; j < k; j++) {
                    regret += mejores[j] == Double.MAX_VALUE ? SIN_ALTERNATIVA : mejores[j] - mejores[0];
                }
                boolean mejor = k == 1 ? mejores[0] < mejorDelta
                        : regret > mejorRegret + 1e-9 || (Math.abs(regret - mejorRegret) <= 1e-9 && mejores[0] < mejorDelta);
                if (mejor) {
                    elegido = p;
                    rutaElegida = rutaMejor[0];
                    mejorRegret = regret;
                    mejorDelta = mejores[0];
                }
            }
            if (elegido < 0) return;
            tabla.insertar(elegido, rutaElegida);
        }
    }

    /** Pérdida que cuenta cada alternativa faltante en el regret: equivale a varias horas de atraso. */
    private static final double SIN_ALTERNATIVA = 10.0 * Route.PESO_HORA_TARDE;

    /**
     * Operator 3: Urgency (Earliest Deadline First) Insertion.
     * Sorts unassigned orders by their deadline, then inserts each urgent order into its best position.
     */
    private void repairUrgencyEDF(TablaInsercion tabla) {
        Integer[] orden = new Integer[tabla.pedidos.size()];
        for (int i = 0; i < orden.length; i++) orden[i] = i;
        Arrays.sort(orden, Comparator.comparingDouble(i -> tabla.pedidos.get(i).getDeadlineHours()));
        for (int p : orden) {
            int mejorRuta = -1;
            double mejor = Double.MAX_VALUE;
            for (int r = 0; r < tabla.rutas.size(); r++) {
                if (tabla.delta[p][r] < mejor) {
                    mejor = tabla.delta[p][r];
                    mejorRuta = r;
                }
            }
            if (mejorRuta >= 0) tabla.insertar(p, mejorRuta);
        }
    }

    /** La unidad puede recibir el pedido: disponible, sin avería y con espacio. */
    private static boolean admite(Route r, Order order) {
        Vehicle v = r.getVehicle();
        return v.isAvailable() && v.getActiveBreakdown() == null
                && r.getTotalDemand() + order.getQuantity() <= v.getCapacity();
    }

    /**
     * Mejor inserción de cada pedido pendiente en cada ruta (aumento del costo de esa ruta y posición). Al insertar un
     * pedido solo cambia su ruta, así que solo esa columna se recalcula.
     */
    private static final class TablaInsercion {
        final List<Route> rutas;
        final List<Order> pedidos;
        final double[] costoRuta;
        /** Operator 4 (VehicleSpeedAware): favorece unidades rápidas (Auto 40 km/h > Moto 25 > Bici 12). */
        final double[] factor;
        final double[][] delta;
        final int[][] posicion;
        final boolean[] insertado;

        TablaInsercion(List<Route> rutas, List<Order> pedidos, boolean favorecerRapidas) {
            this.rutas = rutas;
            this.pedidos = pedidos;
            costoRuta = new double[rutas.size()];
            factor = new double[rutas.size()];
            for (int r = 0; r < rutas.size(); r++) {
                costoRuta[r] = rutas.get(r).costoObjetivo();
                double lentitud = Math.max(0.0, 1.0 - rutas.get(r).getVehicle().getSpeedKmH() / 40.0);
                factor[r] = favorecerRapidas ? 0.70 + 0.30 * lentitud : 1.0;
            }
            delta = new double[pedidos.size()][rutas.size()];
            posicion = new int[pedidos.size()][rutas.size()];
            insertado = new boolean[pedidos.size()];
            for (int p = 0; p < pedidos.size(); p++) {
                for (int r = 0; r < rutas.size(); r++) evaluar(p, r);
            }
        }

        void evaluar(int p, int r) {
            Route ruta = rutas.get(r);
            Order pedido = pedidos.get(p);
            delta[p][r] = Double.MAX_VALUE;
            posicion[p][r] = -1;
            if (!admite(ruta, pedido)) return;
            for (int pos = 0; pos <= ruta.getOrders().size(); pos++) {
                ruta.addOrderAt(pos, pedido);
                double d = (ruta.costoObjetivo() - costoRuta[r]) * factor[r];
                ruta.removeOrderAt(pos);
                if (d < delta[p][r]) {
                    delta[p][r] = d;
                    posicion[p][r] = pos;
                }
            }
        }

        void insertar(int p, int r) {
            Route ruta = rutas.get(r);
            ruta.addOrderAt(posicion[p][r], pedidos.get(p));
            insertado[p] = true;
            costoRuta[r] = ruta.costoObjetivo();
            for (int q = 0; q < pedidos.size(); q++) {
                if (!insertado[q]) evaluar(q, r);
            }
        }
    }

    // =========================================================================
    // BÚSQUEDA LOCAL FINAL (intensificación sobre la mejor solución)
    // =========================================================================

    /**
     * Pulido de la mejor solución con movimientos simples y evaluación incremental, hasta que ninguno mejore o se acabe
     * el tiempo: <b>relocate</b> (mover un pedido a su mejor posición, en su ruta o en otra) y <b>swap</b>
     * (intercambiar dos pedidos de rutas distintas). Corrige lo que la destrucción aleatoria deja a medio camino, por
     * ejemplo dos entregas cercanas en unidades distintas que caben en un solo viaje, o un pedido urgente al final de
     * una secuencia.
     */
    private void busquedaLocal(Solution solution, long hastaMs) {
        List<Route> rutas = solution.getRoutes();
        double[] costo = new double[rutas.size()];
        for (int r = 0; r < rutas.size(); r++) costo[r] = rutas.get(r).costoObjetivo();
        boolean mejoro = true;
        int pasadas = 0;
        while (mejoro && System.currentTimeMillis() < hastaMs && pasadas++ < 50) {
            mejoro = relocate(rutas, costo, hastaMs) | swap(rutas, costo, hastaMs);
        }
        evaluator.evaluate(solution);
    }

    private boolean relocate(List<Route> rutas, double[] costo, long hastaMs) {
        boolean mejoro = false;
        for (int a = 0; a < rutas.size(); a++) {
            Route origen = rutas.get(a);
            for (int i = 0; i < origen.getOrders().size(); i++) {
                if (System.currentTimeMillis() >= hastaMs) return mejoro;
                Order pedido = origen.removeOrderAt(i);
                double costoSinPedido = origen.costoObjetivo();
                double ahorro = costo[a] - costoSinPedido;
                int mejorRuta = -1, mejorPos = -1;
                double mejorGanancia = 1e-6;
                for (int b = 0; b < rutas.size(); b++) {
                    Route destino = rutas.get(b);
                    if (!admite(destino, pedido)) continue;
                    double base = b == a ? costoSinPedido : costo[b];
                    for (int pos = 0; pos <= destino.getOrders().size(); pos++) {
                        if (b == a && pos == i) continue; // volver a su lugar
                        destino.addOrderAt(pos, pedido);
                        double ganancia = ahorro - (destino.costoObjetivo() - base);
                        destino.removeOrderAt(pos);
                        if (ganancia > mejorGanancia) {
                            mejorGanancia = ganancia;
                            mejorRuta = b;
                            mejorPos = pos;
                        }
                    }
                }
                if (mejorRuta < 0) {
                    origen.addOrderAt(i, pedido);
                    continue;
                }
                rutas.get(mejorRuta).addOrderAt(mejorPos, pedido);
                costo[a] = origen.costoObjetivo();
                if (mejorRuta != a) costo[mejorRuta] = rutas.get(mejorRuta).costoObjetivo();
                mejoro = true;
                i = -1; // la ruta de origen cambió: se revisa de nuevo desde el principio
            }
        }
        return mejoro;
    }

    private boolean swap(List<Route> rutas, double[] costo, long hastaMs) {
        boolean mejoro = false;
        for (int a = 0; a < rutas.size(); a++) {
            Route ra = rutas.get(a);
            for (int b = a + 1; b < rutas.size(); b++) {
                Route rb = rutas.get(b);
                if (rb.getOrders().isEmpty() && ra.getOrders().isEmpty()) continue;
                for (int i = 0; i < ra.getOrders().size(); i++) {
                    for (int j = 0; j < rb.getOrders().size(); j++) {
                        if (System.currentTimeMillis() >= hastaMs) return mejoro;
                        Order oa = ra.getOrders().get(i), ob = rb.getOrders().get(j);
                        int cargaA = ra.getTotalDemand() - oa.getQuantity() + ob.getQuantity();
                        int cargaB = rb.getTotalDemand() - ob.getQuantity() + oa.getQuantity();
                        if (cargaA > ra.getVehicle().getCapacity() || cargaB > rb.getVehicle().getCapacity()) continue;
                        ra.getOrders().set(i, ob);
                        rb.getOrders().set(j, oa);
                        double nuevoA = ra.costoObjetivo(), nuevoB = rb.costoObjetivo();
                        if (nuevoA + nuevoB < costo[a] + costo[b] - 1e-6) {
                            costo[a] = nuevoA;
                            costo[b] = nuevoB;
                            mejoro = true;
                        } else {
                            ra.getOrders().set(i, oa);
                            rb.getOrders().set(j, ob);
                        }
                    }
                }
            }
        }
        return mejoro;
    }

    // =========================================================================
    // ADAPTIVE MECHANISMS (ROULETTE WHEEL & WEIGHT UPDATE)
    // =========================================================================

    private int selectRouletteOperator(List<OperatorStats> operators) {
        double totalWeight = 0.0;
        for (OperatorStats op : operators) {
            totalWeight += op.weight;
        }

        double r = rand.nextDouble() * totalWeight;
        double cumulative = 0.0;

        for (int i = 0; i < operators.size(); i++) {
            cumulative += operators.get(i).weight;
            if (r <= cumulative) {
                return i;
            }
        }

        return operators.size() - 1;
    }

    private void updateOperatorWeights(List<OperatorStats> operators) {
        for (OperatorStats op : operators) {
            if (op.usageCount > 0) {
                double avgScore = op.scoreSum / op.usageCount;
                op.weight = (1.0 - config.reactionFactor) * op.weight + config.reactionFactor * avgScore;
            }
            op.weight = Math.max(op.weight, config.weightMin);
            op.usageCount = 0;
            op.scoreSum = 0.0;
        }
    }

    // =========================================================================
    // HELPER STRUCTURES & UTILITIES
    // =========================================================================

    private static class OrderRef {
        Order order;
        Route route;
        int index;

        OrderRef(Order order, Route route, int index) {
            this.order = order;
            this.route = route;
            this.index = index;
        }
    }

    private static class OrderCostSaving {
        Order order;
        Route route;
        int index;
        double saving;

        OrderCostSaving(Order order, Route route, int index, double saving) {
            this.order = order;
            this.route = route;
            this.index = index;
            this.saving = saving;
        }
    }

    private static class OrderRelatedness {
        Order order;
        double score;

        OrderRelatedness(Order order, double score) {
            this.order = order;
            this.score = score;
        }
    }

    private static class OrderUrgency {
        Order order;
        double margin;

        OrderUrgency(Order order, double margin) {
            this.order = order;
            this.margin = margin;
        }
    }

    private List<OrderRef> getAllAssignedOrders(Solution solution) {
        List<OrderRef> list = new ArrayList<>();
        for (Route r : solution.getRoutes()) {
            List<Order> orders = r.getOrders();
            for (int i = 0; i < orders.size(); i++) {
                list.add(new OrderRef(orders.get(i), r, i));
            }
        }
        return list;
    }

    private int countTotalOrders(Solution solution) {
        return solution.getTotalServedOrders() + solution.getUnassignedOrders().size();
    }

    private void removeOrdersFromSolution(Solution solution, Set<Order> ordersToRemove, List<Order> removedOut) {
        for (Route r : solution.getRoutes()) {
            Iterator<Order> it = r.getOrders().iterator();
            while (it.hasNext()) {
                Order o = it.next();
                if (ordersToRemove.contains(o)) {
                    it.remove();
                    removedOut.add(o);
                }
            }
        }
    }

    private double calculateRemovalCostSaving(Route route, int index) {
        List<Order> orders = route.getOrders();
        Location depot = route.getDepot();

        Location prev = (index == 0) ? depot : orders.get(index - 1).getDestination();
        Location curr = orders.get(index).getDestination();
        Location next = (index == orders.size() - 1) ? depot : orders.get(index + 1).getDestination();

        double distBefore = prev.distanceTo(curr) + curr.distanceTo(next);
        double distAfter = prev.distanceTo(next);
        double deltaDist = distBefore - distAfter;

        return deltaDist * route.getVehicle().getCostPerKm();
    }

    private void log(String msg) {
        logs.add(msg);
        if (config.verboseLogging) {
            System.out.println(msg);
        }
    }
}
