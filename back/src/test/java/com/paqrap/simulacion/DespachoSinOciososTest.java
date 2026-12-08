package com.paqrap.simulacion;

import com.paqrap.model.Location;
import com.paqrap.model.Order;
import com.paqrap.planificador.AlgorithmSelector;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Pedidos sin salir mientras hay unidades libres en los almacenes:
 * (1) el plan se aplica apenas termina, sin esperar al tick siguiente ni bloquear el tick;
 * (2) un pedido que espera a una unidad que regresa pasa a otra que se libera y llega antes, aunque no entren
 *     pedidos nuevos (antes solo se replanificaba al entrar un pedido).
 */
class DespachoSinOciososTest {

    private static Order pedido(String id, int x, int y, int cantidad, double registro, double horizonte) {
        return new Order(id, new Location("c-" + id, "c-" + id, x, y, Location.LocationType.CUSTOMER), cantidad, registro, horizonte);
    }

    private static SimulationEngine motor(Map<String, Integer> flota, List<Order> pedidos, ExecutorService ejecutor) {
        ScenarioConfig config = new ScenarioConfig(ScenarioConfig.SIM_5D, 500, 5, 1500, 250, 60, 60, 30);
        return new SimulationEngine(config, AlgorithmSelector.seleccionar("ALNS", 250), ejecutor,
                LocalDate.of(2026, 1, 1).atStartOfDay(), 0, flota, pedidos, List.of());
    }

    @Test
    void conElPlanificadorEnOtroHiloElPedidoSaleEnElMismoTick() throws Exception {
        ExecutorService hilo = Executors.newSingleThreadExecutor();
        try {
            SimulationEngine m = motor(Map.of("auto", 3, "moto", 3), List.of(pedido("P1", 30, 20, 3, 8.0, 24)), hilo);
            m.tick(8.0);  // a x500 un tick real avanza ~8 min simulados: entra el pedido y se lanza el plan
            // El tick no espera al plan (no bloquea el mapa): el plan se aplica desde su hilo apenas termina, antes del
            // tick siguiente, con la hora simulada de este tick.
            long limite = System.currentTimeMillis() + 3000;
            while (m.planificando() && System.currentTimeMillis() < limite) Thread.sleep(10);
            PedidoSim p1 = m.pedidos.get("P1");
            assertEquals(PedidoSim.Estado.EN_RUTA, p1.estado, "no queda pendiente hasta el tick siguiente");
            assertEquals(8.0, p1.despachoHoras, 1e-9);
        } finally {
            hilo.shutdownNow();
        }
    }

    @Test
    void unPedidoQueEsperaAUnaUnidadQueRegresaPasaAOtraQueSeLiberaAntes() {
        // Las dos unidades parten del central (27,14). Una lleva P1 lejos (70,2): sale 07:00, entrega y regresa al almacén
        // Este (57,27), adonde llega ~10:20. La otra se avería de 08:00 a 10:00 en el central. A las 09:45 entra P2 junto
        // al central (14,10): la única unidad disponible es la que regresa (llegaría ~11:50). Al repararse la otra
        // (10:00, a 17 km) debe tomar P2, sin que entren pedidos nuevos.
        List<Order> pedidos = List.of(pedido("P1", 70, 2, 5, 7.0, 24), pedido("P2", 14, 10, 3, 9.75, 24));
        SimulationEngine m = motor(Map.of("auto", 2), pedidos, new Directo());
        m.tick(7.0);
        String idLejana = m.pedidos.get("P1").vehiculoId;
        VehiculoSim lejana = m.vehiculos.stream().filter(v -> v.id.equals(idLejana)).findFirst().orElseThrow();
        VehiculoSim otra = m.vehiculos.stream().filter(v -> v != lejana).findFirst().orElseThrow();
        while (m.getAhora() < 8.0) m.tick(0.02);
        m.registrarAveria(otra.id, 1);
        while (m.getAhora() < 9.9) m.tick(0.02);
        PedidoSim p2 = m.pedidos.get("P2");
        assertEquals(VehiculoSim.Estado.REGRESANDO, lejana.estado);
        assertEquals(PedidoSim.Estado.PLANIFICADO, p2.estado, "espera a la unidad que regresa, la única disponible");
        assertEquals(lejana.id, p2.vehiculoId);

        while (m.getAhora() < 12.0 && p2.llegadaHoras < 0) m.tick(0.02);
        assertEquals(otra.id, p2.vehiculoId, "al repararse, la otra llega antes y toma el pedido");
        assertTrue(p2.llegadaHoras < 10.5, "llegó a las " + p2.llegadaHoras + " h; con la que regresaba habría llegado ~11:50");
        assertFalse(lejana.planPendiente.contains(p2) || lejana.paradas.contains(p2), "la que regresaba ya no lleva P2");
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
