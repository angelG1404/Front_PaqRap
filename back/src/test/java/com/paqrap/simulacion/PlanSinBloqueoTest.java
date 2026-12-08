package com.paqrap.simulacion;

import com.paqrap.model.Location;
import com.paqrap.model.Order;
import com.paqrap.model.Route;
import com.paqrap.model.Vehicle;
import com.paqrap.model.VehicleType;
import com.paqrap.planificador.AlgorithmSelector;
import com.paqrap.planificador.InstanciaPlanificacion;
import com.paqrap.planificador.PlanResultado;
import com.paqrap.planificador.PlanningAlgorithm;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

/**
 * (1) Mientras el planificador trabaja, el motor no queda bloqueado: consultas y registros responden de inmediato.
 * (2) El snapshot que sigue al tick ya muestra los pedidos despachados si el plan termina pronto.
 * (3) Esperar a una unidad que aún regresa cuenta como espera del cliente en el objetivo.
 */
class PlanSinBloqueoTest {

    private static Order pedido(String id, int x, int y, int cantidad, double registro, double horizonte) {
        return new Order(id, new Location("c-" + id, "c-" + id, x, y, Location.LocationType.CUSTOMER), cantidad, registro, horizonte);
    }

    private static SimulationEngine motor(PlanningAlgorithm algoritmo, ExecutorService ejecutor, List<Order> pedidos) {
        ScenarioConfig config = new ScenarioConfig(ScenarioConfig.SIM_5D, 500, 5, 1500, 250, 60, 60, 30);
        return new SimulationEngine(config, algoritmo, ejecutor, LocalDate.of(2026, 1, 1).atStartOfDay(), 0,
                java.util.Map.of("auto", 2), pedidos, List.of());
    }

    @Test
    void unPlanLentoNoBloqueaElMotor() throws Exception {
        CountDownLatch soltar = new CountDownLatch(1);
        PlanningAlgorithm base = AlgorithmSelector.seleccionar("ALNS", 50);
        PlanningAlgorithm lento = new PlanningAlgorithm() {
            @Override public String nombre() { return "LENTO"; }
            @Override public PlanResultado planificar(InstanciaPlanificacion instancia, long limiteMs) {
                try { soltar.await(5, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                return base.planificar(instancia, limiteMs);
            }
        };
        ExecutorService hilo = Executors.newSingleThreadExecutor();
        try {
            SimulationEngine m = motor(lento, hilo, List.of(pedido("P1", 30, 20, 3, 8.0, 24)));
            long t0 = System.nanoTime();
            m.tick(8.0);
            long tickMs = (System.nanoTime() - t0) / 1_000_000;
            assertTrue(tickMs < SimulationEngine.ESPERA_PLAN_MS + 300, "el tick espera al plan como mucho " + SimulationEngine.ESPERA_PLAN_MS + " ms");
            assertTrue(m.planificando());

            // Con el plan aún en curso, el motor responde de inmediato (antes el tick retenía el candado esperando).
            AtomicLong consultaMs = new AtomicLong(-1);
            Thread consulta = new Thread(() -> {
                long a = System.nanoTime();
                m.getAhora();
                SnapshotMapper.map(new Corrida("t", ScenarioConfig.SIM_5D, m, new SimulationClock(500)));
                consultaMs.set((System.nanoTime() - a) / 1_000_000);
            });
            consulta.start();
            consulta.join(2000);
            assertTrue(consultaMs.get() >= 0 && consultaMs.get() < 200, "consulta durante el plan: " + consultaMs.get() + " ms");

            soltar.countDown(); // el plan termina y se aplica desde su hilo, sin esperar al tick siguiente
            long limite = System.currentTimeMillis() + 3000;
            while (m.planificando() && System.currentTimeMillis() < limite) Thread.sleep(10);
            assertEquals(PedidoSim.Estado.EN_RUTA, m.pedidos.get("P1").estado);
            assertEquals(8.0, m.pedidos.get("P1").despachoHoras, 1e-9, "sale con la hora simulada del tick en que se planificó");
        } finally {
            soltar.countDown();
            hilo.shutdownNow();
        }
    }

    @Test
    void elSnapshotTrasElTickYaMuestraElPedidoDespachado() {
        ExecutorService hilo = Executors.newSingleThreadExecutor();
        try {
            SimulationEngine m = motor(AlgorithmSelector.seleccionar("ALNS", 50), hilo, List.of(pedido("P1", 30, 20, 3, 8.0, 24)));
            m.tick(8.0);
            // El plan (un pedido, dos autos) tarda pocos ms: el tick lo esperó sin retener el candado y ya está aplicado.
            assertEquals(PedidoSim.Estado.EN_RUTA, m.pedidos.get("P1").estado, "no se ve 'Pendiente' con unidades libres");
        } finally {
            hilo.shutdownNow();
        }
    }

    @Test
    void esperarAUnaUnidadQueRegresaCuentaComoEsperaDelCliente() {
        Location central = new Location("CENTRAL", "Central", 27, 14, Location.LocationType.CENTRAL_WAREHOUSE);
        Order o = pedido("P1", 40, 14, 3, 8.0, 12);
        Route libre = new Route(new Vehicle("TA01", VehicleType.AUTO, central), central, 8.0, List.of(o));
        Route regresa = new Route(new Vehicle("TA02", VehicleType.AUTO, central), central, 10.0, List.of(o));
        libre.setReferenciaHoras(8.0);
        regresa.setReferenciaHoras(8.0);
        // Antes la espera se medía desde la salida de cada ruta: ambas costaban casi lo mismo.
        assertTrue(regresa.costoObjetivo() > libre.costoObjetivo() + 100,
                "la unidad libre (sale 08:00) debe ser claramente mejor que la que llega al almacén a las 10:00");
    }
}
