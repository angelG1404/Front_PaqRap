package com.paqrap.planificador;

import com.paqrap.model.Location;
import com.paqrap.model.Order;
import com.paqrap.model.VehicleType;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Observaciones del cliente sobre el algoritmo:
 * (1) debe priorizar los pedidos próximos a vencer;
 * (2) una unidad debe atender varios pedidos en un viaje mientras su capacidad lo permita.
 * Se verifica con los tres planificadores (GREEDY, ALNS, ATS).
 */
class ObjetivoPlanificadorTest {

    private static final double AHORA = 8.0; // día 1, 08:00 (lejos de las paradas de comida)

    private static Order pedido(String id, int x, int y, int cantidad, double ventanaHoras) {
        Location destino = new Location("C-" + id, "C-" + id, x, y, Location.LocationType.CUSTOMER);
        return new Order(id, destino, cantidad, AHORA, ventanaHoras);
    }

    private static VehiculoDisponible auto(String id) {
        return new VehiculoDisponible(id, VehicleType.AUTO, "CENTRAL", 12, 8, AHORA);
    }

    private static List<PlanningAlgorithm> algoritmos() {
        return List.of(new GreedyPlanner(), new AlnsPlanner(200), new AtsPlanner(60));
    }

    private static long unidadesUsadas(PlanResultado r) {
        return r.rutas().values().stream().filter(l -> !l.isEmpty()).count();
    }

    @Test
    void conUnidadesLibresRepartePedidosParaEntregarAntes() {
        // Cuatro pedidos vecinos, holgados (24 h), que suman 20 paquetes, y cinco autos libres. El negocio prioriza
        // el tiempo de entrega: encadenarlos en un auto haría esperar 1 h de descarga más a cada cliente siguiente.
        List<Order> pedidos = List.of(
                pedido("P1", 30, 20, 5, 24), pedido("P2", 31, 20, 5, 24),
                pedido("P3", 31, 21, 5, 24), pedido("P4", 30, 21, 5, 24));
        InstanciaPlanificacion inst = new InstanciaPlanificacion(AHORA,
                List.of(auto("A1"), auto("A2"), auto("A3"), auto("A4"), auto("A5")), pedidos, List.of());
        for (PlanningAlgorithm alg : algoritmos()) {
            PlanResultado r = alg.planificar(inst, 1_500);
            assertTrue(r.noAsignados().isEmpty(), alg.nombre() + ": no debe dejar pedidos sin asignar");
            assertEquals(4, unidadesUsadas(r), alg.nombre() + ": un pedido por unidad, rutas=" + r.rutas());
        }
    }

    @Test
    void conMenosUnidadesQuePedidosConsolidaRespetandoLaCapacidad() {
        // 4 pedidos de 10 paquetes y 3 autos de 24: salen los 3 autos y uno lleva 2 pedidos (20 ≤ 24).
        List<Order> pedidos = List.of(
                pedido("P1", 30, 20, 10, 24), pedido("P2", 31, 20, 10, 24),
                pedido("P3", 31, 21, 10, 24), pedido("P4", 30, 21, 10, 24));
        InstanciaPlanificacion inst = new InstanciaPlanificacion(AHORA,
                List.of(auto("A1"), auto("A2"), auto("A3")), pedidos, List.of(), Map.of());
        for (PlanningAlgorithm alg : algoritmos()) {
            PlanResultado r = alg.planificar(inst, 1_500);
            assertTrue(r.noAsignados().isEmpty(), alg.nombre());
            assertEquals(3, unidadesUsadas(r), alg.nombre() + ": rutas=" + r.rutas());
            r.rutas().values().forEach(l -> assertTrue(l.stream().mapToInt(Order::getQuantity).sum() <= 24, alg.nombre()));
        }
    }

    @Test
    void atiendePrimeroElPedidoProximoAVencer() {
        // Una sola unidad. "LEJOS" vence en 3 h y está lejos; "CERCA" está al lado pero tiene 30 h.
        // Atender primero lo cercano haría llegar tarde a "LEJOS": debe ir primero el urgente.
        Order cerca = pedido("CERCA", 14, 8, 2, 30);
        Order urgente = pedido("URGENTE", 50, 30, 2, 3);
        InstanciaPlanificacion inst = new InstanciaPlanificacion(AHORA, List.of(auto("A1")),
                List.of(cerca, urgente), List.of());
        for (PlanningAlgorithm alg : algoritmos()) {
            PlanResultado r = alg.planificar(inst, 1_500);
            List<Order> ruta = r.rutas().get("A1");
            assertEquals(2, ruta.size(), alg.nombre());
            assertEquals("URGENTE", ruta.get(0).getId(), alg.nombre() + ": el pedido por vencer va primero, ruta=" + ruta);
        }
    }

    @Test
    void conPocasUnidadesElPedidoPorVencerSeLlevaLaUnidad() {
        // 1 moto (8 paq.) y 2 pedidos que no caben juntos: solo uno sale ahora; debe ser el que vence antes.
        Order holgado = pedido("HOLGADO", 20, 10, 6, 36);
        Order porVencer = pedido("POR_VENCER", 25, 12, 6, 4);
        InstanciaPlanificacion inst = new InstanciaPlanificacion(AHORA,
                List.of(new VehiculoDisponible("M1", VehicleType.MOTO, "CENTRAL", 12, 8, AHORA)),
                List.of(holgado, porVencer), List.of());
        for (PlanningAlgorithm alg : algoritmos()) {
            PlanResultado r = alg.planificar(inst, 1_500);
            assertEquals(List.of("POR_VENCER"), r.rutas().get("M1").stream().map(Order::getId).toList(), alg.nombre());
            assertEquals(List.of("HOLGADO"), r.noAsignados().stream().map(Order::getId).toList(), alg.nombre());
        }
    }
}
