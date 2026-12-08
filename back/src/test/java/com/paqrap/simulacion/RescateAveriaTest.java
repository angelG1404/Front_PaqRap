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
 * Cuando una unidad se avería con paquetes a bordo, otra unidad con espacio va al lugar de la avería, recoge esos
 * paquetes y continúa con los pedidos que la averiada estaba atendiendo.
 */
class RescateAveriaTest {

    private static final double DT = 0.02;

    private static Order pedido(String id, int x, int y, int cantidad, double registro, double horizonte) {
        return new Order(id, new Location("c-" + id, "c-" + id, x, y, Location.LocationType.CUSTOMER), cantidad, registro, horizonte);
    }

    private static SimulationEngine motor(Map<String, Integer> flota, List<Order> pedidos) {
        ScenarioConfig config = new ScenarioConfig(ScenarioConfig.SIM_5D, 160, 5, 400, 250, 60, 60, 30);
        SimulationEngine m = new SimulationEngine(config, AlgorithmSelector.seleccionar("GREEDY", 250), new Directo(),
                LocalDate.of(2026, 1, 1).atStartOfDay(), 0, flota, pedidos, List.of());
        return m;
    }

    private static VehiculoSim unidad(SimulationEngine m, String id) {
        return m.vehiculos.stream().filter(v -> v.id.equals(id)).findFirst().orElseThrow();
    }

    /** Avanza hasta que la unidad que salió con {@code carga} paquetes esté a mitad de camino; la devuelve. */
    private static VehiculoSim hastaMitadDeRuta(SimulationEngine m, int carga) {
        m.tick(8.0);
        for (int i = 0; i < 300; i++) {
            m.tick(DT);
            for (VehiculoSim v : m.vehiculos) if (v.estado == VehiculoSim.Estado.EN_RUTA && v.carga == carga && v.kmRecorridos > 8) return v;
        }
        throw new AssertionError("ninguna unidad salió con " + carga + " paquetes");
    }

    @Test
    void otraUnidadRecogeLosPaquetesYSigueConLosPedidos() {
        // Un pedido lejano (6 paq.) sale en una unidad; la otra queda libre en otro almacén.
        List<Order> pedidos = List.of(pedido("P1", 60, 40, 6, 8, 24));
        SimulationEngine m = motor(Map.of("auto", 2), pedidos);
        VehiculoSim ta01 = hastaMitadDeRuta(m, 6);
        String almacenSalida = ta01.almacen.id;
        VehiculoSim ta02 = m.vehiculos.stream().filter(v -> v != ta01).findFirst().orElseThrow();
        assertEquals(6, ta01.carga);
        int x = ta01.nodoX(), y = ta01.nodoY();

        Map<String, Object> info = m.registrarAveria(ta01.id, 3);
        assertEquals(6, info.get("paquetesARescatar"));
        assertEquals(1, m.rescates.size());
        RescateSim r = m.rescates.get(0);
        assertSame(ta02, r.rescatador, "la otra unidad con espacio va al rescate");
        assertEquals(RescateSim.Estado.EN_CAMINO, r.estado);
        assertArrayEquals(new int[]{x, y}, r.punto(), "va al lugar de la avería");
        PedidoSim p1 = m.pedidos.get("P1");
        assertEquals(PedidoSim.Estado.EN_RUTA, p1.estado, "los pedidos no vuelven a pendientes: siguen en tránsito");
        assertEquals(ta02.id, p1.vehiculoId);
        assertEquals(6, ta01.carga, "los paquetes siguen a bordo de la averiada hasta el transbordo");

        // El snapshot lo muestra en la rescatadora, en la averiada, en los pedidos y en la avería.
        Corrida corrida = new Corrida("run", ScenarioConfig.SIM_5D, m, new SimulationClock(160));
        Map<String, Object> snap = SnapshotMapper.map(corrida);
        Map<?, ?> vTa02 = vehiculo(snap, ta02.id), vTa01 = vehiculo(snap, ta01.id);
        assertEquals(ta01.id, ((Map<?, ?>) vTa02.get("rescate")).get("vehiculoAveriadoId"));
        assertEquals(1, ((List<?>) vTa01.get("rescatadaPor")).size());
        assertEquals(1, ((List<?>) vTa02.get("paradas")).size(), "tras el rescate seguirá con P1");
        Map<?, ?> pSnap = ((List<?>) snap.get("pedidos")).stream().map(o -> (Map<?, ?>) o).filter(o -> o.get("id").equals("P1")).findFirst().orElseThrow();
        assertEquals(true, pSnap.get("enRescate"));
        assertNotNull(p1.etaHoras, "el pedido rescatado tiene ETA");

        // Llega, transborda y entrega el pedido.
        for (int i = 0; i < 1000 && r.estado != RescateSim.Estado.RECOGIDO; i++) m.tick(DT);
        assertEquals(RescateSim.Estado.RECOGIDO, r.estado);
        assertEquals(0, ta01.carga, "la averiada quedó vacía");
        assertEquals(6, ta02.carga, "los paquetes pasaron a la rescatadora");
        assertNull(p1.rescate);
        assertTrue(r.recogidoHoras - r.asignadoHoras >= SimulationEngine.HORAS_TRANSBORDO - 1e-9);
        for (int i = 0; i < 1000 && m.entregados < 1; i++) m.tick(DT);
        assertEquals(PedidoSim.Estado.ENTREGADO, p1.estado);
        assertEquals(almacenSalida, p1.almacenDespacho, "conserva el almacén del que salió");
    }

    @Test
    void sinEspacioEnUnaSolaUnidadLosPaquetesSeRepartenEntreVarias() {
        // El auto lleva 3 pedidos vecinos de 5 paq. (15); el resto son motos de 8 paq.: cada una puede llevar uno.
        List<Order> pedidos = List.of(pedido("P1", 60, 40, 5, 8, 30), pedido("P2", 61, 40, 5, 8, 30), pedido("P3", 62, 40, 5, 8, 30));
        SimulationEngine m = motor(Map.of("auto", 1, "moto", 3), pedidos);
        // Las motos quedan fuera de servicio de 06:30 a 08:30 (avería tipo 1): a las 08:00 sale solo el auto con los 3.
        m.tick(6.5);
        for (String moto : List.of("TM01", "TM02", "TM03")) m.registrarAveria(moto, 1);
        m.tick(1.5);
        VehiculoSim ta01 = unidad(m, "TA01");
        for (int i = 0; i < 300 && !(m.getAhora() > 8.6 && ta01.estado == VehiculoSim.Estado.EN_RUTA); i++) m.tick(DT);
        assertEquals(15, ta01.carga, "el auto salió con los tres pedidos");
        assertTrue(m.vehiculos.stream().filter(v -> v != ta01).allMatch(v -> v.estado == VehiculoSim.Estado.LIBRE), "motos reparadas");

        m.registrarAveria(ta01.id, 3);
        List<RescateSim> activos = m.rescatesActivosDe(ta01);
        assertEquals(3, activos.size(), "un rescate por moto");
        assertTrue(activos.stream().allMatch(r -> r.rescatador != null && r.rescatador.tipo == com.paqrap.model.VehicleType.MOTO));
        assertEquals(3, activos.stream().map(r -> r.rescatador.id).distinct().count());
        for (int i = 0; i < 3000 && m.entregados < 3; i++) m.tick(DT);
        assertEquals(3, m.entregados, "las tres motos entregan lo rescatado");
    }

    @Test
    void siNadieTieneEspacioElRescateEsperaYSeAsignaCuandoHay() {
        // M (8 paq.) llega a las 07:00 con el auto fuera de servicio: sale en la moto, que va llena.
        // A (6 paq.) llega a las 08:30 con la moto ocupada: sale en el auto, ya reparado.
        List<Order> pedidos = List.of(pedido("M", 2, 48, 8, 7, 30), pedido("A", 60, 40, 6, 8.5, 30));
        SimulationEngine m = motor(Map.of("auto", 1, "moto", 1), pedidos);
        m.tick(6.0);
        m.registrarAveria("TA01", 1); // 06:00–08:00
        m.tick(1.0);
        VehiculoSim ta01 = unidad(m, "TA01"), tm01 = unidad(m, "TM01");
        for (int i = 0; i < 300 && !(ta01.estado == VehiculoSim.Estado.EN_RUTA && ta01.kmRecorridos > 8); i++) m.tick(DT);
        assertEquals(6, ta01.carga);
        assertEquals(8, tm01.carga, "la moto va llena");
        m.registrarAveria(ta01.id, 3);
        RescateSim r = m.rescates.get(0);
        assertEquals(RescateSim.Estado.SIN_UNIDAD, r.estado, "la moto va llena: no puede ir todavía");
        for (int i = 0; i < 3000 && r.estado == RescateSim.Estado.SIN_UNIDAD; i++) m.tick(DT);
        assertSame(tm01, r.rescatador, "al entregar y quedar con espacio, la moto va por los paquetes");
        for (int i = 0; i < 3000 && m.entregados < 2; i++) m.tick(DT);
        assertEquals(PedidoSim.Estado.ENTREGADO, m.pedidos.get("A").estado);
    }

    @Test
    void siLaAveriadaSeReparaAntesDelRescateSigueEllaConSusPedidos() {
        List<Order> pedidos = List.of(pedido("P1", 60, 40, 3, 8, 24));
        SimulationEngine m = motor(Map.of("auto", 1), pedidos); // no hay otra unidad
        VehiculoSim ta01 = hastaMitadDeRuta(m, 3);
        m.registrarAveria(ta01.id, 1); // 2 h
        RescateSim r = m.rescates.get(0);
        assertEquals(RescateSim.Estado.SIN_UNIDAD, r.estado);
        for (int i = 0; i < 200 && ta01.estado == VehiculoSim.Estado.AVERIADO; i++) m.tick(DT);
        assertEquals(RescateSim.Estado.CANCELADO, r.estado);
        assertEquals(VehiculoSim.Estado.EN_RUTA, ta01.estado, "reparada, retoma su ruta con el paquete");
        for (int i = 0; i < 1000 && m.entregados < 1; i++) m.tick(DT);
        assertEquals("TA01", m.pedidos.get("P1").vehiculoId);
        assertEquals(PedidoSim.Estado.ENTREGADO, m.pedidos.get("P1").estado);
    }

    @Test
    void siLaRescatadoraSeAveriaOtraUnidadTomaElRescate() {
        List<Order> pedidos = List.of(pedido("P1", 60, 40, 3, 8, 30));
        SimulationEngine m = motor(Map.of("auto", 3), pedidos);
        VehiculoSim ta01 = hastaMitadDeRuta(m, 3);
        m.registrarAveria(ta01.id, 3);
        RescateSim r = m.rescates.get(0);
        VehiculoSim primera = r.rescatador;
        m.registrarAveria(primera.id, 3);
        assertNotNull(r.rescatador);
        assertNotSame(primera, r.rescatador, "otra unidad toma el rescate");
        for (int i = 0; i < 2000 && m.entregados < 1; i++) m.tick(DT);
        assertEquals(PedidoSim.Estado.ENTREGADO, m.pedidos.get("P1").estado);
    }

    private static Map<?, ?> vehiculo(Map<String, Object> snap, String id) {
        return ((List<?>) snap.get("vehiculos")).stream().map(o -> (Map<?, ?>) o).filter(v -> v.get("id").equals(id)).findFirst().orElseThrow();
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
