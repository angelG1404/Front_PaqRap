package com.paqrap.simulacion;

import com.paqrap.planificador.AlgorithmSelector;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Stock de los intermedios: una unidad que termina no vuelve a un intermedio que no puede llenarla, y el planificador
 * no cuenta con salidas desde un intermedio agotado (antes el pedido pasaba de una unidad a otra hasta vencer).
 */
class StockIntermedioTest {

    private static SimulationEngine motor(Map<String, Integer> flota) {
        ScenarioConfig config = new ScenarioConfig(ScenarioConfig.DIARIO, 1, 5, 300, 100, 60, 60, 30);
        return new SimulationEngine(config, AlgorithmSelector.seleccionar("GREEDY", 100), new Directo(),
                LocalDate.of(2026, 12, 10).atStartOfDay(), 8.0, flota, List.of(), List.of(), null);
    }

    private static AlmacenSim almacen(SimulationEngine m, String id) {
        return m.almacenes.stream().filter(a -> a.id.equals(id)).findFirst().orElseThrow();
    }

    @Test
    void vuelveAlMasCercanoQuePuedaLlenarla() {
        SimulationEngine m = motor(Map.of("auto", 2, "moto", 0, "bicicleta", 0));
        AlmacenSim este = almacen(m, "INTERMEDIO_ESTE");
        VehiculoSim a = m.vehiculos.get(0), b = m.vehiculos.get(1);
        a.x = 60; a.y = 30;
        assertSame(este, m.almacenDeRegreso(a), "con stock, el más cercano");

        este.stock = 20; // no llena un auto (24)
        assertNotSame(este, m.almacenDeRegreso(a));

        este.stock = 30; // llena uno, pero ya va otro hacia él
        b.estado = VehiculoSim.Estado.REGRESANDO;
        b.destinoAlmacen = este;
        assertNotSame(este, m.almacenDeRegreso(a), "el stock que va a retirar la otra unidad no cuenta");
    }

    @Test
    void unPedidoJuntoAUnIntermedioAgotadoSaleDeOtroAlmacenYLlegaATiempo() {
        SimulationEngine m = motor(Map.of("auto", 1, "moto", 0, "bicicleta", 0));
        AlmacenSim este = almacen(m, "INTERMEDIO_ESTE");
        VehiculoSim auto = m.vehiculos.get(0);
        // El auto está libre en el Almacén Este, que se agotó.
        auto.almacen = este; auto.x = este.x; auto.y = este.y;
        este.stock = 0;
        m.registrarPedido("c1", 60, 27, 10, 6);
        for (int i = 0; i < 400 && m.pedidos.values().stream().anyMatch(p -> p.estado != PedidoSim.Estado.ENTREGADO); i++) m.tick(0.02);
        PedidoSim p = m.pedidos.values().iterator().next();
        assertEquals(PedidoSim.Estado.ENTREGADO, p.estado);
        assertNotEquals("INTERMEDIO_ESTE", p.almacenDespacho, "no puede salir de un almacén sin stock");
        assertTrue(p.llegadaHoras <= p.deadlineHoras + 1e-9, "llega a tiempo");
    }

    private static final class Directo extends AbstractExecutorService {
        private boolean cerrado;
        @Override public void execute(Runnable command) { command.run(); }
        @Override public void shutdown() { cerrado = true; }
        @Override public List<Runnable> shutdownNow() { cerrado = true; return List.of(); }
        @Override public boolean isShutdown() { return cerrado; }
        @Override public boolean isTerminated() { return cerrado; }
        @Override public boolean awaitTermination(long timeout, TimeUnit unit) { return true; }
    }
}
