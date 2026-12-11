package com.paqrap.simulacion;

import com.paqrap.planificador.AlgorithmSelector;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Replanificación (prueba de operación día a día): con la flota en ruta llevando pedidos de 36 h al extremo noreste,
 * entran pedidos de 4 h en el extremo noroeste. Las unidades cuya carga puede esperar dejan su ruta, vuelven al almacén
 * que más les conviene, salen con los urgentes, y lo que llevaban se reparte después, a tiempo.
 */
class DesvioPorUrgenciaTest {

    private static final double DT = 0.02;

    private static SimulationEngine diario(String algoritmo) {
        ScenarioConfig config = new ScenarioConfig(ScenarioConfig.DIARIO, 1, 5, 300, 100, 300, 60, 30);
        return new SimulationEngine(config, AlgorithmSelector.seleccionar(algoritmo, 100), new Directo(),
                LocalDate.of(2026, 12, 10).atStartOfDay(), 23.5, null, List.of(), List.of(), null);
    }

    private static void correr(SimulationEngine m, double hasta) {
        while (m.ahora < hasta - 1e-9) m.tick(Math.min(DT, hasta - m.ahora));
    }

    /** Primera ronda: 16 pedidos de 90 paquetes, 36 h, en (62–69, 47/49). */
    private static void primeraRonda(SimulationEngine m) {
        for (int y : new int[]{49, 47}) for (int x = 62; x <= 69; x++) m.registrarPedido("c" + x + y, x, y, 90, 36);
    }

    /** Segunda ronda: 16 pedidos de 70 paquetes, 4 h, en (1–8, 47/49). */
    private static void segundaRonda(SimulationEngine m) {
        for (int y : new int[]{49, 47}) for (int x = 1; x <= 8; x++) m.registrarPedido("u" + x + y, x, y, 70, 4);
    }

    @Test
    void lasUnidadesEnRutaSeDesvianPorLosUrgentesYSuCargaSeEntregaATiempoDespues() {
        SimulationEngine m = diario("GREEDY");
        primeraRonda(m);
        correr(m, 23.9); // ~20 min: la flota va camino al noreste (los autos, a ~16 km del central)
        assertTrue(m.vehiculos.stream().filter(v -> v.estado == VehiculoSim.Estado.EN_RUTA).count() >= 20, "la flota salió");
        double registroUrgentes = m.ahora;
        segundaRonda(m);
        correr(m, registroUrgentes + 0.1);

        assertTrue(m.desvios > 0, "se desvió al menos una unidad");
        List<VehiculoSim> desviadas = m.vehiculos.stream().filter(v -> v.desvio != null).toList();
        assertFalse(desviadas.isEmpty());
        for (VehiculoSim v : desviadas) {
            assertEquals(VehiculoSim.Estado.REGRESANDO, v.estado, v.id + " vuelve a un almacén");
            assertTrue(v.desvio.lotesDevueltos() > 0);
            assertTrue(v.paradas.isEmpty(), "dejó su ruta");
        }
        // Lo que llevaban vuelve a la cola (no queda "en ruta" sin unidad).
        assertTrue(m.pedidos.values().stream().filter(p -> p.estado == PedidoSim.Estado.EN_RUTA)
                .allMatch(p -> m.buscarVehiculo(p.vehiculoId).paradas.contains(p)));

        correr(m, registroUrgentes + 4.0);
        long urgentesATiempo = m.pedidos.values().stream()
                .filter(p -> p.clienteId.startsWith("u") && p.estado == PedidoSim.Estado.ENTREGADO && !p.atrasado(m.ahora)).count();
        assertTrue(urgentesATiempo > 0, "parte de los urgentes llega dentro de sus 4 h: " + urgentesATiempo);
        System.out.printf("[DESVIO] desvios=%d urgentesATiempo=%d de %d lotes%n", m.desvios, urgentesATiempo,
                m.pedidos.values().stream().filter(p -> p.clienteId.startsWith("u")).count());

        // Los pedidos de 36 h (incluidos los devueltos por el desvío) se entregan todos a tiempo.
        correr(m, 23.5 + 36);
        assertTrue(m.pedidos.values().stream().filter(p -> p.clienteId.startsWith("c"))
                        .allMatch(p -> p.estado == PedidoSim.Estado.ENTREGADO && !p.atrasado(m.ahora)),
                "la primera ronda se entrega completa y a tiempo");
    }

    @Test
    void noSeDesviaSiNoHayUrgentesEnRiesgo() {
        SimulationEngine m = diario("GREEDY");
        primeraRonda(m);
        correr(m, 23.9);
        m.registrarPedido("u1", 30, 16, 4, 4); // urgente cerca del central: lo atiende una unidad libre
        correr(m, 24.5);
        assertEquals(0, m.desvios);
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
