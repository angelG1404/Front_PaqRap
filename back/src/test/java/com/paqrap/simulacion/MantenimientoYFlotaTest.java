package com.paqrap.simulacion;

import com.paqrap.config.ConfiguracionCorrida;
import com.paqrap.config.ConfiguracionCorrida.VehiculoCfg;
import com.paqrap.config.ScenarioDefaults;
import com.paqrap.model.Location;
import com.paqrap.model.Order;
import com.paqrap.model.VehicleType;
import com.paqrap.planificador.AlgorithmSelector;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Cambios del cliente sobre la flota:
 * (1) mantenimiento preventivo desde archivo ("mant preventivo.m1.m2", aaaammdd:TTNN): fuera de servicio todo el día
 *     (00:00 a 23:59); si está en ruta a esa hora vuelve de inmediato; el planificador evita rutas que crucen el inicio;
 * (2) velocidad de cada tipo de unidad como parámetro;
 * (3) al inicio de cualquier escenario todas las unidades parten del almacén central;
 * (4) al cambiar de turno el conductor releva en el punto donde está la unidad, sin tiempo perdido.
 */
class MantenimientoYFlotaTest {

    private static final LocalDate DIA_UNO = LocalDate.of(2026, 1, 1);
    private static final double DT = 0.02;

    private static Order pedido(String id, int x, int y, int cantidad, double registro, double horizonte) {
        return new Order(id, new Location("c-" + id, "c-" + id, x, y, Location.LocationType.CUSTOMER), cantidad, registro, horizonte);
    }

    private static SimulationEngine motor(Map<String, Integer> flota, double inicioHoras, List<Order> pedidos, ConfiguracionCorrida cfg) {
        ScenarioConfig config = new ScenarioConfig(ScenarioConfig.SIM_5D, 160, 5, 400, 250, 60, 60, 30);
        return new SimulationEngine(config, AlgorithmSelector.seleccionar("ALNS", 250), new Directo(),
                DIA_UNO.atStartOfDay(), inicioHoras, flota, pedidos, List.of(), cfg);
    }

    private static VehiculoSim unidad(SimulationEngine m, String id) {
        return m.vehiculos.stream().filter(v -> v.id.equals(id)).findFirst().orElseThrow();
    }

    private static void hasta(SimulationEngine m, double t) {
        while (m.getAhora() < t - 1e-9) m.tick(Math.min(DT, t - m.getAhora()));
    }

    // ---------------------------------------------------------------- archivo de mantenimiento

    @Test
    void elArchivoDeMantenimientoSeLeeConSuNombreYFormato() {
        MantenimientoSim.Registro r = MantenimientoSim.leer("20260915:TA01");
        assertEquals(LocalDate.of(2026, 9, 15), r.fecha());
        assertEquals("TA01", r.vehiculoId());
        assertEquals("TB12", MantenimientoSim.leer("20261003:tb12").vehiculoId());
        assertThrows(IllegalArgumentException.class, () -> MantenimientoSim.leer("2026-09-15:TA01"));
        assertThrows(IllegalArgumentException.class, () -> MantenimientoSim.leer("20260931:TA01"), "31 de setiembre no existe");
        assertThrows(IllegalArgumentException.class, () -> MantenimientoSim.leer("20260915:TX01"), "tipo desconocido");

    }

    @Test
    void unaUnidadLibreQuedaFueraDeServicioDe00a2359DelDia() {
        // TA01 tiene mantenimiento el 01/01: de 00:00 a 23:59 del día 1 (vuelve a las 00:00 del día 2). La corrida empieza a las 08:00.
        SimulationEngine m = motor(Map.of("auto", 2), 8.0, List.of(pedido("P1", 30, 20, 3, 8.0, 24)), null);
        assertEquals(1, m.programarMantenimientos(List.of(MantenimientoSim.leer("20260101:TA01"))));
        VehiculoSim ta01 = unidad(m, "TA01");
        assertEquals(VehiculoSim.Estado.MANTENIMIENTO, ta01.estado);
        m.tick(DT);
        assertEquals("TA02", m.pedidos.get("P1").vehiculoId, "la unidad en mantenimiento no recibe rutas");
        assertThrows(IllegalStateException.class, () -> m.registrarAveria("TA01", 1));

        Map<String, Object> mt = SnapshotMapper.mantenimiento(m.mantenimientos.get(0));
        assertEquals("01d00h00m", mt.get("desde"));
        assertEquals("01d23h59m", mt.get("hasta"), "el día completo, hasta las 23:59");

        hasta(m, 23.95);
        assertEquals(VehiculoSim.Estado.MANTENIMIENTO, ta01.estado, "sigue fuera de servicio hasta las 23:59");
        hasta(m, 24.1);
        assertEquals(VehiculoSim.Estado.LIBRE, ta01.estado);
        assertEquals(MantenimientoSim.Estado.CUMPLIDO, m.mantenimientos.get(0).estado);
    }

    @Test
    void siEstaEnRutaALas00VuelveDeInmediatoYOtraUnidadTomaSusPedidos() {
        // 23:00: el auto sale con P1 lejos (70,48), llegaría ~01:30. Luego se programa su mantenimiento del 02/01.
        SimulationEngine m = motor(Map.of("auto", 1, "moto", 1), 22.9, List.of(pedido("P1", 70, 48, 5, 23.0, 24)), null);
        hasta(m, 23.1);
        PedidoSim p1 = m.pedidos.get("P1");
        VehiculoSim auto = unidad(m, "TA01");
        assertEquals("TA01", p1.vehiculoId);
        assertEquals(PedidoSim.Estado.EN_RUTA, p1.estado);
        m.programarMantenimientos(List.of(MantenimientoSim.leer("20260102:TA01")));

        hasta(m, 24.01);
        assertEquals(VehiculoSim.Estado.REGRESANDO, auto.estado, "a las 00:00 vuelve aunque no entregó");
        assertEquals(m.almacenes.stream().filter(a -> a.central).findFirst().orElseThrow(), auto.destinoAlmacen);
        assertTrue(m.mantenimientos.get(0).retornoForzado);
        assertEquals(1, m.mantenimientos.get(0).pedidosDevueltos);
        assertNotEquals("TA01", p1.vehiculoId, "el pedido ya no es del auto");

        hasta(m, 30.0);
        assertEquals(VehiculoSim.Estado.MANTENIMIENTO, auto.estado, "al llegar al central queda en mantenimiento");
        assertEquals("TM01", p1.vehiculoId, "la moto toma el pedido devuelto");
        assertTrue(p1.estado == PedidoSim.Estado.EN_RUTA || p1.estado == PedidoSim.Estado.ENTREGADO);
    }

    @Test
    void elPlanificadorEvitaRutasQueCruzanElInicioDelMantenimiento() {
        // 22:00: P1 lejos (70,48) termina pasada la medianoche. TA01 tiene mantenimiento el 02/01: debe ir TA02.
        SimulationEngine m = motor(Map.of("auto", 2), 21.9, List.of(pedido("P1", 70, 48, 5, 22.0, 24)), null);
        m.programarMantenimientos(List.of(MantenimientoSim.leer("20260102:TA01")));
        assertEquals(24.0, m.proximoMantenimiento("TA01"), 1e-9);
        hasta(m, 22.1);
        assertEquals("TA02", m.pedidos.get("P1").vehiculoId);
        assertEquals(VehiculoSim.Estado.LIBRE, unidad(m, "TA01").estado);
    }

    // ---------------------------------------------------------------- velocidad, inicio y turnos

    @Test
    void laVelocidadDeCadaTipoEsUnParametroAjustable() {
        ConfiguracionCorrida cfg = new ConfiguracionCorrida(null, null, List.of(new VehiculoCfg("moto", null, 50.0, null)));
        SimulationEngine m = motor(Map.of("moto", 1), 8.0, List.of(pedido("P1", 52, 14, 2, 8.0, 24)), cfg);
        assertEquals(50.0, m.velocidadDe(VehicleType.MOTO), 1e-9);
        assertEquals(50.0, m.configuracion().velocidadDe("moto"), 1e-9);
        hasta(m, 9.5);
        PedidoSim p1 = m.pedidos.get("P1");
        // 25 km desde el central (27,14) a 50 km/h: 0,5 h (con la velocidad base de 25 km/h serían 1 h).
        assertEquals(p1.despachoHoras + 0.5, p1.llegadaHoras, 0.03);

        // También se cambia con la corrida en marcha.
        m.aplicarConfiguracion(new ConfiguracionCorrida(null, null, List.of(new VehiculoCfg("moto", null, 30.0, null))));
        assertEquals(30.0, m.velocidadDe(VehicleType.MOTO), 1e-9);
        assertThrows(IllegalArgumentException.class,
                () -> m.aplicarConfiguracion(new ConfiguracionCorrida(null, null, List.of(new VehiculoCfg("auto", null, 0.0, null)))));
    }

    @Test
    void alInicioTodasLasUnidadesPartenDelAlmacenCentral() {
        SimulationEngine m = motor(ScenarioDefaults.FLOTA, 7.5, List.of(), null);
        AlmacenSim central = m.almacenes.stream().filter(a -> a.central).findFirst().orElseThrow();
        assertFalse(m.vehiculos.isEmpty());
        for (VehiculoSim v : m.vehiculos) {
            assertSame(central, v.almacen, v.id);
            assertEquals(central.x, v.nodoX(), v.id);
            assertEquals(central.y, v.nodoY(), v.id);
        }
    }

    @Test
    void alCambiarDeTurnoLaUnidadSigueSinDetenerse() {
        // Sale 06:00 del central (27,14) hacia (70,48): 77 km a 40 km/h = 1,93 h. Cruza el cambio de turno de las 07:00: el nuevo
        // conductor la alcanza donde está y el relevo no toma tiempo, así que llega ~07:56 como si no hubiera turno.
        SimulationEngine m = motor(Map.of("auto", 1), 5.9, List.of(pedido("P1", 70, 48, 2, 6.0, 24)), null);
        hasta(m, 9.0);
        PedidoSim p1 = m.pedidos.get("P1");
        assertEquals(6.0, p1.despachoHoras, 0.03);
        assertEquals(p1.despachoHoras + 77 / 40.0, p1.llegadaHoras, 0.03);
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
