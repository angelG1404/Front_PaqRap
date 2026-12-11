package com.paqrap.simulacion;

import com.paqrap.config.ScenarioDefaults;
import com.paqrap.model.VehicleType;
import com.paqrap.planificador.AlgorithmSelector;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/** Flota por defecto (28/52/64) y cambio en vivo de la cantidad de unidades en la operación diaria. */
class FlotaEnVivoTest {

    private static SimulationEngine diario() {
        ScenarioConfig config = new ScenarioConfig(ScenarioConfig.DIARIO, 1, 5, 300, 100, 60, 60, 30);
        return new SimulationEngine(config, AlgorithmSelector.seleccionar("GREEDY", 100), new Directo(),
                LocalDate.of(2026, 12, 10).atStartOfDay(), 10.0, null, List.of(), List.of(), null);
    }

    private static long cuantas(SimulationEngine m, VehicleType tipo) {
        return m.vehiculos.stream().filter(v -> v.tipo == tipo).count();
    }

    @Test
    void laFlotaPorDefectoEsDe28Autos52Motos64Bicicletas() {
        assertEquals(Map.of("auto", 28, "moto", 52, "bicicleta", 64), ScenarioDefaults.FLOTA);
        SimulationEngine m = diario();
        assertEquals(Map.of("auto", 28, "moto", 52, "bicicleta", 64), m.flotaActual());
        assertTrue(m.vehiculos.stream().anyMatch(v -> v.id.equals("TA28")));
        assertTrue(m.vehiculos.stream().anyMatch(v -> v.id.equals("TB64")));
    }

    @Test
    void lasUnidadesNuevasAparecenLibresEnElCentralConElSiguienteNumero() {
        SimulationEngine m = diario();
        m.ajustarFlota(Map.of("auto", 30));
        assertEquals(30, cuantas(m, VehicleType.AUTO));
        for (String id : List.of("TA29", "TA30")) {
            VehiculoSim v = m.buscarVehiculo(id);
            assertNotNull(v, id);
            assertEquals(VehiculoSim.Estado.LIBRE, v.estado);
            assertEquals("CENTRAL", v.almacen.id);
            assertEquals(27, v.x, 1e-9);
            assertEquals(14, v.y, 1e-9);
        }
        assertEquals(52, cuantas(m, VehicleType.MOTO), "los tipos no enviados no cambian");
        // Una unidad nueva recibe pedidos como cualquier otra.
        m.ajustarFlota(Map.of("auto", 1, "moto", 0, "bicicleta", 0));
        m.registrarPedido("c1", 40, 20, 10, 8);
        m.tick(0.05);
        assertTrue(m.pedidos.values().stream().allMatch(p -> p.estado != PedidoSim.Estado.PENDIENTE));
    }

    @Test
    void alReducirSeRetiranLasLibresYLasOcupadasAlTerminar() {
        SimulationEngine m = diario();
        m.ajustarFlota(Map.of("auto", 2, "moto", 0, "bicicleta", 0));
        assertEquals(Map.of("auto", 2, "moto", 0, "bicicleta", 0), m.flotaActual());
        assertEquals(2, m.vehiculos.size(), "las libres se retiran de inmediato");

        m.registrarPedido("c1", 40, 14, 20, 8);
        m.registrarPedido("c2", 27, 30, 20, 8);
        m.tick(0.05);
        assertTrue(m.vehiculos.stream().allMatch(v -> v.estado == VehiculoSim.Estado.EN_RUTA), "las dos salieron");

        m.ajustarFlota(Map.of("auto", 1));
        assertEquals(1, m.flotaActual().get("auto"));
        assertEquals(2, m.vehiculos.size(), "la ocupada termina lo que lleva");
        VehiculoSim saliente = m.vehiculos.stream().filter(v -> v.deBaja).findFirst().orElseThrow();
        assertEquals("TA02", saliente.id, "se da de baja la de número más alto");

        for (int i = 0; i < 300 && m.vehiculos.size() > 1; i++) m.tick(0.02);
        assertEquals(1, m.vehiculos.size(), "se retiró al quedar libre");
        assertTrue(m.pedidos.values().stream().allMatch(p -> p.estado == PedidoSim.Estado.ENTREGADO), "entregó lo que llevaba");

        // Volver a subir reincorpora antes de crear.
        m.ajustarFlota(Map.of("auto", 3));
        assertEquals(List.of("TA01", "TA02", "TA03"), m.vehiculos.stream().map(v -> v.id).sorted().toList());
    }

    @Test
    void cantidadesInvalidasSeRechazan() {
        SimulationEngine m = diario();
        assertThrows(IllegalArgumentException.class, () -> m.ajustarFlota(Map.of("auto", -1)));
        assertThrows(IllegalArgumentException.class, () -> m.ajustarFlota(Map.of("auto", 0, "moto", 0, "bicicleta", 0)));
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
