package com.paqrap.planificador;

import com.paqrap.model.*;
import com.paqrap.solver.SolutionEvaluator;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Solución inicial por inserción EDF (Earliest Deadline First) que respeta la hora y el almacén
 * desde los que cada vehículo queda disponible. Los pedidos más próximos a vencer se insertan primero y cada
 * inserción se evalúa con {@link Route#costoObjetivo()}: si el pedido cabe y llega a tiempo, conviene sumarlo a
 * un viaje que ya sale (varios pedidos por viaje) antes que sacar otra unidad.
 */
final class ConstructorSolucionInicial {

    private ConstructorSolucionInicial() {
    }

    static Solution construir(InstanciaPlanificacion instancia) {
        List<Route> rutas = new ArrayList<>();
        for (VehiculoDisponible v : instancia.vehiculos()) {
            Location.LocationType tipo = "CENTRAL".equals(v.almacenId())
                    ? Location.LocationType.CENTRAL_WAREHOUSE : Location.LocationType.INTERMEDIATE_WAREHOUSE;
            Location deposito = new Location(v.almacenId(), v.almacenId(), v.x(), v.y(), tipo);
            Vehicle unidad = new Vehicle(v.id(), v.tipo(), deposito);
            if (!instancia.capacidades().isEmpty()) unidad.setCapacities(instancia.capacidades());
            if (!instancia.velocidades().isEmpty()) unidad.setSpeeds(instancia.velocidades());
            unidad.setComidas(v.comidas());
            Route ruta = new Route(unidad, deposito, v.disponibleDesdeHoras());
            ruta.setRoadblocks(instancia.bloqueos());
            ruta.setLimiteHoras(v.disponibleHastaHoras());
            ruta.setReferenciaHoras(instancia.ahoraHoras());
            rutas.add(ruta);
        }

        List<Order> ordenados = new ArrayList<>(instancia.pedidos());
        ordenados.sort(Comparator.comparingDouble(Order::getDeadlineHours));
        List<Order> sinAsignar = new ArrayList<>();

        for (Order pedido : ordenados) {
            Route mejorRuta = null;
            int mejorPosicion = -1;
            double mejorDelta = Double.MAX_VALUE;
            for (Route ruta : rutas) {
                if (ruta.getTotalDemand() + pedido.getQuantity() > ruta.getVehicle().getCapacity()) continue;
                double base = costo(ruta);
                for (int pos = 0; pos <= ruta.getOrders().size(); pos++) {
                    ruta.addOrderAt(pos, pedido);
                    double delta = costo(ruta) - base;
                    ruta.removeOrderAt(pos);
                    if (delta < mejorDelta) {
                        mejorDelta = delta;
                        mejorRuta = ruta;
                        mejorPosicion = pos;
                    }
                }
            }
            if (mejorRuta == null) sinAsignar.add(pedido);
            else mejorRuta.addOrderAt(mejorPosicion, pedido);
        }

        Solution solucion = new Solution(rutas, sinAsignar);
        new SolutionEvaluator().evaluate(solucion);
        return solucion;
    }

    /** Mismo objetivo que la metaheurística: atraso, km, salidas de unidad y horas ponderadas por urgencia. */
    private static double costo(Route ruta) {
        return ruta.costoObjetivo();
    }
}
