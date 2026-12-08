package com.paqrap.simulacion;

import com.paqrap.model.Location;
import com.paqrap.model.Order;
import com.paqrap.planificador.AlgorithmSelector;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Observaciones del cliente verificadas sobre el motor completo:
 * despacho inmediato priorizando el tiempo de entrega, varios pedidos por viaje cuando no hay unidades para todos, velocidad configurable durante la simulación
 * y lista de pedidos por llegar del archivo subido.
 */
class ObservacionesClienteTest {

    private static Order pedido(String id, int x, int y, int cantidad, double registro, double horizonte) {
        return new Order(id, new Location("c-" + id, "c-" + id, x, y, Location.LocationType.CUSTOMER), cantidad, registro, horizonte);
    }

    private static SimulationEngine motor(Map<String, Integer> flota, String algoritmo, List<Order> pedidos) {
        ScenarioConfig config = new ScenarioConfig(ScenarioConfig.SIM_5D, 160, 5, 600, 250, 60, 60, 30);
        return new SimulationEngine(config, AlgorithmSelector.seleccionar(algoritmo, 250), new EjecutorDirecto(),
                LocalDate.of(2026, 1, 1).atStartOfDay(), 0, flota, pedidos, List.of());
    }

    @Test
    void conUnidadesLibresLosPedidosSalenEnParaleloParaEntregarAntes() {
        // A las 08:00 llegan 4 pedidos vecinos de 5 paquetes, con 24 h de plazo; hay 4 autos libres. El negocio
        // prioriza el tiempo de entrega: encadenarlos en un auto retrasaría 1 h de descarga a cada cliente siguiente.
        List<Order> pedidos = List.of(
                pedido("P1", 40, 30, 5, 8, 24), pedido("P2", 41, 30, 5, 8, 24),
                pedido("P3", 41, 31, 5, 8, 24), pedido("P4", 40, 31, 5, 8, 24));
        for (String alg : List.of("GREEDY", "ALNS", "ATS")) {
            SimulationEngine m = motor(Map.of("auto", 4), alg, pedidos);
            m.tick(8.0);  // ingresan los pedidos y se lanza la planificación
            m.tick(0.01); // se aplica el plan
            List<VehiculoSim> enRuta = m.vehiculos.stream().filter(v -> v.estado == VehiculoSim.Estado.EN_RUTA).toList();
            assertEquals(4, enRuta.size(), alg + ": cada pedido sale en su unidad, todos de inmediato");
            for (PedidoSim p : m.pedidos.values()) assertEquals(8.0, p.despachoHoras, 0.02, alg + " " + p.id);
        }
    }

    @Test
    void sinUnidadesParaTodosUnaUnidadLlevaVariosPedidosSiCaben() {
        // Los mismos 4 pedidos (20 paq.) con un solo auto (24 paq.): sale de inmediato con los 4 en un viaje.
        List<Order> pedidos = List.of(
                pedido("P1", 40, 30, 5, 8, 24), pedido("P2", 41, 30, 5, 8, 24),
                pedido("P3", 41, 31, 5, 8, 24), pedido("P4", 40, 31, 5, 8, 24));
        for (String alg : List.of("GREEDY", "ALNS", "ATS")) {
            SimulationEngine m = motor(Map.of("auto", 1), alg, pedidos);
            m.tick(8.0);
            m.tick(0.01);
            VehiculoSim auto = m.vehiculos.get(0);
            assertEquals(VehiculoSim.Estado.EN_RUTA, auto.estado, alg);
            assertEquals(4, auto.paradas.size(), alg);
            assertEquals(20, auto.carga, alg);
        }
    }

    @Test
    void unPedidoConMuchoPlazoSaleDeInmediatoSinEsperarAConsolidar() {
        // Un pedido solo, poca carga y 48 h de plazo: antes la unidad lo retenía para juntar más pedidos.
        for (String alg : List.of("GREEDY", "ALNS", "ATS")) {
            SimulationEngine m = motor(Map.of("auto", 2), alg, List.of(pedido("LARGO", 40, 30, 2, 8, 48)));
            m.tick(8.0);
            m.tick(0.01);
            assertEquals(PedidoSim.Estado.EN_RUTA, m.pedidos.get("LARGO").estado, alg);
            assertEquals(8.0, m.pedidos.get("LARGO").despachoHoras, 0.02, alg);
        }
    }

    @Test
    void elPlanEntregaPrimeroAlPedidoMasUrgente() {
        // Un solo auto y dos pedidos: URG vence en 5 h y HOLG en 40 h, HOLG más cerca del almacén. Por tiempo de
        // recepción y plazos, el auto debe ir primero a URG.
        List<Order> pedidos = List.of(pedido("HOLG", 15, 10, 2, 8, 40), pedido("URG", 30, 25, 2, 8, 5));
        for (String alg : List.of("GREEDY", "ALNS", "ATS")) {
            SimulationEngine m = motor(Map.of("auto", 1), alg, pedidos);
            m.tick(8.0);
            m.tick(0.01);
            for (int i = 0; i < 600 && m.entregados < 2; i++) m.tick(0.05);
            assertEquals(2, m.entregados, alg);
            assertTrue(m.pedidos.get("URG").llegadaHoras < m.pedidos.get("HOLG").llegadaHoras, alg + ": URG primero");
            assertEquals(0, m.entregadosTarde, alg);
        }
    }

    @Test
    void unPedidoProximoAVencerSaleDeInmediatoAunqueVayaPocaCarga() {
        SimulationEngine m = motor(Map.of("auto", 2), "ALNS", List.of(pedido("URG", 40, 30, 1, 8, 4)));
        m.tick(8.0);
        m.tick(0.01);
        assertEquals(PedidoSim.Estado.EN_RUTA, m.pedidos.get("URG").estado, "un pedido de 4 h no puede esperar");
        assertEquals(8.0, m.pedidos.get("URG").despachoHoras, 0.02);
    }

    @Test
    void elRelojCambiaDeVelocidadSinSaltos() throws InterruptedException {
        SimulationClock reloj = new SimulationClock(160);
        Thread.sleep(200);
        reloj.cambiarVelocidad(500);
        double delta = reloj.tomarDeltaHoras();
        // ~0,2 s a 160x (≈ 0,0089 h): lo anterior al cambio no se recalcula a 500x.
        assertTrue(delta > 0.2 * 160 / 3600 * 0.9 && delta < 0.2 * 500 / 3600, "delta=" + delta);
        assertEquals(500, reloj.getSpeedFactor());
        Thread.sleep(200);
        double siguiente = reloj.tomarDeltaHoras();
        assertTrue(siguiente > 0.2 * 500 / 3600 * 0.9, "tras el cambio corre a 500x: " + siguiente);
        assertThrows(IllegalArgumentException.class, () -> reloj.cambiarVelocidad(0));
    }

    @Test
    void lasCincoVelocidadesVanDe160A500() {
        assertEquals(List.of(160, 245, 330, 415, 500), SimulationClock.VELOCIDADES_SIMULACION);
    }

    @Test
    void elSnapshotListaLosPedidosPorLlegarDelArchivo() {
        List<Order> pedidos = List.of(pedido("P1", 10, 10, 1, 1, 24), pedido("P2", 20, 20, 2, 5, 24), pedido("P3", 30, 30, 3, 9.5, 12));
        SimulationEngine m = motor(Map.of("auto", 1), "GREEDY", pedidos);
        Corrida corrida = new Corrida("run-test", ScenarioConfig.SIM_5D, m, new SimulationClock(245));
        m.tick(2.0);
        Map<String, Object> snap = SnapshotMapper.map(corrida);
        assertEquals(245.0, snap.get("factorVelocidad"));
        assertEquals(SimulationClock.VELOCIDADES_SIMULACION, snap.get("velocidadesDisponibles"));
        List<?> proximos = (List<?>) snap.get("proximosPedidos");
        assertEquals(2, proximos.size(), "P1 ya ingresó; faltan P2 y P3");
        Map<?, ?> p2 = (Map<?, ?>) proximos.get(0);
        assertEquals("P2", p2.get("id"));
        assertEquals("01d05h00m", p2.get("llegada"));
        assertEquals(180, p2.get("faltanMin"));
        assertEquals(2, p2.get("cantidad"));
        assertEquals("P3", ((Map<?, ?>) proximos.get(1)).get("id"));
    }

    private static final class EjecutorDirecto extends AbstractExecutorService {
        private boolean cerrado;

        @Override public void execute(Runnable command) { command.run(); }
        @Override public void shutdown() { cerrado = true; }
        @Override public List<Runnable> shutdownNow() { cerrado = true; return List.of(); }
        @Override public boolean isShutdown() { return cerrado; }
        @Override public boolean isTerminated() { return cerrado; }
        @Override public boolean awaitTermination(long timeout, TimeUnit unit) { return true; }
    }
}
