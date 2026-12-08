package com.paqrap.model;

import java.util.ArrayList;
import java.util.List;

/**
 * Full operational solution containing a collection of vehicle routes.
 */
public class Solution {
    private final List<Route> routes;
    private final List<Order> unassignedOrders;
    private double fitness; // Objective evaluation (cost + penalties)

    public Solution() {
        this.routes = new ArrayList<>();
        this.unassignedOrders = new ArrayList<>();
        this.fitness = Double.MAX_VALUE;
    }

    public Solution(List<Route> routes, List<Order> unassignedOrders) {
        this.routes = new ArrayList<>();
        for (Route r : routes) {
            this.routes.add(r.cloneRoute());
        }
        this.unassignedOrders = new ArrayList<>(unassignedOrders);
        this.fitness = Double.MAX_VALUE;
    }

    public List<Route> getRoutes() {
        return routes;
    }

    public List<Order> getUnassignedOrders() {
        return unassignedOrders;
    }

    public double getFitness() {
        return fitness;
    }

    public void setFitness(double fitness) {
        this.fitness = fitness;
    }

    //CAMBIO ITERACION 01
    /**
     * Valida si la solución cumple con las restricciones duras.
     */
    public boolean isFeasible(List<Maintenance> maintenances, List<Breakdown> breakdowns) {
        for (Route r : routes) {
            // Si la ruta no tiene pedidos, el vehículo está libre, así que es factible
            if (r.getOrders().isEmpty()) continue;

            // 1. Capacidad
            if (r.isCapacityExceeded()) return false;

            // 2. Disponibilidad Vehículo (Averías/Mantenimiento)
            Vehicle v = r.getVehicle();
            if (!v.isAvailable() || v.getActiveBreakdown() != null) return false;
            for (Maintenance m : maintenances) {
                if (m.vehicleId.equals(v.getId())) return false; // Simple check
            }
            
            // 3. Ventanas de tiempo: restricción blanda. El atraso se penaliza fuertemente en el fitness
            //    ({@link Route#costoObjetivo}); si fuera dura, cuando un atraso es inevitable la búsqueda
            //    descartaría todo vecino y no podría ni siquiera reducirlo.
        }
        return true;
    }

    /** Penalidad por pedido que queda sin unidad en este plan (se reintenta en la siguiente planificación). */
    public static final double PENALIDAD_SIN_ASIGNAR = 50_000.0;

    /**
     * Fitness (menor es mejor): suma del {@link Route#costoObjetivo() costo de cada ruta} —atraso, km, salidas y
     * horas ponderadas por urgencia— más una penalidad por pedido sin asignar. Antes era solo la suma de horas de
     * llegada, que premiaba repartir un pedido por unidad e ignoraba qué pedidos estaban por vencer.
     */
    public void calculateFitness() {
        double total = 0.0;
        double ahora = Double.POSITIVE_INFINITY;
        for (Route r : routes) {
            total += r.costoObjetivo();
            ahora = Math.min(ahora, r.getStartTimeHours());
        }
        // Dejar fuera un pedido por vencer cuesta más que dejar uno holgado: este espera mejor a la próxima planificación.
        for (Order o : unassignedOrders) {
            double urgencia = Double.isInfinite(ahora) ? 1.0 : Route.pesoUrgencia(o, ahora);
            total += PENALIDAD_SIN_ASIGNAR * urgencia + o.getQuantity();
        }
        this.fitness = total;
    }

    public double getTotalDistanceKm() {
        double dist = 0.0;
        for (Route r : routes) {
            dist += r.getTotalDistanceKm();
        }
        return dist;
    }

    public double getTotalMonetaryCost() {
        double cost = 0.0;
        for (Route r : routes) {
            cost += r.getCost();
        }
        return cost;
    }

    public int getTotalServedOrders() {
        int count = 0;
        for (Route r : routes) {
            count += r.getOrders().size();
        }
        return count;
    }

    public Solution cloneSolution() {
        Solution copy = new Solution(this.routes, this.unassignedOrders);
        copy.fitness = this.fitness;
        return copy;
    }

    @Override
    public String toString() {
        return String.format("Solucion[Rutas: %d | Atendidos: %d | Sin Asignar: %d | Dist: %.2f km | Costo Operativo: S/%.2f | Fitness: %.2f]",
                routes.size(), getTotalServedOrders(), unassignedOrders.size(),
                getTotalDistanceKm(), getTotalMonetaryCost(), fitness);
    }
}
