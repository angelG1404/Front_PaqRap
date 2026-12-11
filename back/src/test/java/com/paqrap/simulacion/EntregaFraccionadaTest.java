package com.paqrap.simulacion;

import com.paqrap.model.Location;
import com.paqrap.model.Order;
import com.paqrap.model.Route;
import com.paqrap.model.Vehicle;
import com.paqrap.model.VehicleType;
import com.paqrap.planificador.AlgorithmSelector;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Entrega fraccionada: un pedido grande se divide en lotes del tamaño de la moto (8) para que varias unidades lo
 * atiendan a la vez; los lotes que viajan juntos en una unidad se descargan en una sola parada.
 */
class EntregaFraccionadaTest {

    private static Order pedido(String id, int x, int y, int cantidad, double registro, double horizonte) {
        return new Order(id, new Location("c-" + id, "c-" + id, x, y, Location.LocationType.CUSTOMER), cantidad, registro, horizonte);
    }

    private static SimulationEngine motor(Map<String, Integer> flota, List<Order> pedidos) {
        ScenarioConfig config = new ScenarioConfig(ScenarioConfig.SIM_5D, 500, 5, 1500, 250, 60, 60, 30);
        return new SimulationEngine(config, AlgorithmSelector.seleccionar("ALNS", 250), new Directo(),
                LocalDate.of(2026, 1, 1).atStartOfDay(), 0, flota, pedidos, List.of());
    }

    private static void correrHasta(SimulationEngine m, double horas) {
        while (m.getAhora() < horas) m.tick(0.02);
    }

    @Test
    void unPedidoDe24SeDivideEnTresLotesDeMoto() {
        SimulationEngine m = motor(null, List.of(pedido("P1", 40, 14, 24, 8.0, 4)));
        assertEquals(8, m.tamanoLote(), "con la flota del enunciado el lote es la capacidad de la moto");
        m.tick(8.0);
        List<PedidoSim> lotes = m.pedidos.values().stream().filter(p -> p.origenId.equals("P1")).toList();
        assertEquals(List.of(8, 8, 8), lotes.stream().map(p -> p.cantidad).toList());
        assertTrue(lotes.stream().allMatch(p -> p.partes == 3));
        assertEquals(Set.of(1, 2, 3), lotes.stream().map(p -> p.parte).collect(Collectors.toSet()));

        SimulationEngine n = motor(null, List.of(pedido("P2", 40, 14, 10, 8.0, 4), pedido("P3", 40, 14, 6, 8.0, 4)));
        n.tick(8.0);
        assertEquals(List.of(2, 6, 8), n.pedidos.values().stream().map(p -> p.cantidad).sorted().toList(),
                "10 = 8 + 2 (el resto lo puede llevar una bicicleta); 6 cabe en un lote");
        assertEquals(2, n.conteoPedidos().total());
    }

    @Test
    void tresMotosAtiendenALaVezUnPedidoDe24() {
        // Solo motos (8 paquetes c/u): el pedido de 24 a 13 km del central sale en 3 motos a la vez y llega en ~0.5 h.
        // A las 11:30 las tres ya almorzaron en el almacén (desde las 08:00, 09:00 y 10:00, escalonadas).
        SimulationEngine m = motor(Map.of("moto", 3), List.of(pedido("P1", 40, 14, 24, 11.5, 3)));
        correrHasta(m, 13.5);
        List<PedidoSim> lotes = m.pedidos.values().stream().filter(p -> p.origenId.equals("P1")).toList();
        assertEquals(3, lotes.size());
        assertTrue(lotes.stream().allMatch(p -> p.estado == PedidoSim.Estado.ENTREGADO), "los 3 lotes se entregan");
        assertEquals(3, lotes.stream().map(p -> p.vehiculoId).distinct().count(), "cada lote en una moto distinta");
        for (PedidoSim p : lotes) {
            assertEquals(11.5 + 13.0 / 25.0, p.llegadaHoras, 0.05, "las tres salen juntas y llegan a la vez");
            assertFalse(p.atrasado(m.getAhora()));
        }
        SimulationEngine.ConteoPedidos conteo = m.conteoPedidos();
        assertEquals(1, conteo.total());
        assertEquals(1, conteo.entregados(), "un solo pedido del cliente, entregado");
        assertEquals(0, conteo.atrasados());
    }

    @Test
    void losLotesQueViajanEnLaMismaUnidadSeDescarganEnUnaSolaParada() {
        // Un auto (24) y una moto (lote de 8): el auto, más rápido, lleva los lotes; llegan juntos y la descarga dura
        // 1 h en total, no 1 h por lote. (Con una flota solo de autos el lote sería 24 y el pedido no se fraccionaría.)
        // A las 11:30 ambas ya almorzaron en el almacén.
        SimulationEngine m = motor(Map.of("auto", 1, "moto", 1), List.of(pedido("P1", 40, 14, 24, 11.5, 4)));
        correrHasta(m, 13.0);
        List<PedidoSim> lotes = m.pedidos.values().stream().filter(p -> p.origenId.equals("P1")).toList();
        assertEquals(3, lotes.size());
        assertTrue(lotes.stream().allMatch(p -> p.estado == PedidoSim.Estado.ENTREGADO));
        VehiculoSim auto = m.vehiculos.stream().filter(v -> v.tipo == VehicleType.AUTO).findFirst().orElseThrow();
        List<PedidoSim> enAuto = lotes.stream().filter(p -> p.vehiculoId.equals(auto.id)).toList();
        assertTrue(enAuto.size() >= 2, "el auto lleva varios lotes en una sola ruta");
        double llegada = 11.5 + 13.0 / 40.0;
        for (PedidoSim p : enAuto) {
            assertEquals(llegada, p.llegadaHoras, 0.05);
            assertEquals(llegada + 1.0, p.entregadoHoras, 0.05, "una sola hora de descarga para todos sus lotes");
        }
        assertEquals(1, m.conteoPedidos().entregados());
    }

    @Test
    void elPlanificadorNoCobraUnaDescargaPorCadaLoteDelMismoPunto() {
        Location central = new Location("CENTRAL", "Central", 27, 14, Location.LocationType.CUSTOMER);
        Vehicle auto = new Vehicle("TA01", VehicleType.AUTO, central);
        // Plazo de 0.5 h: si cada lote pagara su hora de descarga, el 2.º y el 3.º llegarían tarde.
        List<Order> lotes = List.of(pedido("P1-1", 40, 14, 8, 8.0, 0.5), pedido("P1-2", 40, 14, 8, 8.0, 0.5), pedido("P1-3", 40, 14, 8, 8.0, 0.5));
        Route ruta = new Route(auto, central, 8.0, lotes);
        double[] llegadas = new double[3];
        assertEquals(0.0, ruta.calculateDeliveryTimesAndLateCount(llegadas), 1e-9, "ningún lote llega tarde");
        assertEquals(llegadas[0], llegadas[1], 1e-9);
        assertEquals(llegadas[0], llegadas[2], 1e-9);
        assertTrue(ruta.costoObjetivo() < Route.PESO_HORA_TARDE, "el objetivo no ve atraso");
    }

    private static final class Directo extends AbstractExecutorService {
        @Override public void execute(Runnable c) { c.run(); }
        @Override public void shutdown() { }
        @Override public List<Runnable> shutdownNow() { return List.of(); }
        @Override public boolean isShutdown() { return false; }
        @Override public boolean isTerminated() { return false; }
        @Override public boolean awaitTermination(long t, TimeUnit u) { return true; }
    }
}
