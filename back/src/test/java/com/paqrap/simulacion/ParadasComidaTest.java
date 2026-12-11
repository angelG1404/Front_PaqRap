package com.paqrap.simulacion;

import com.paqrap.config.ScenarioDefaults;
import com.paqrap.ingesta.OrderRecordParser;
import com.paqrap.model.HorarioComidas;
import com.paqrap.model.Location;
import com.paqrap.model.Order;
import com.paqrap.planificador.AlgorithmSelector;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Almuerzo por unidad: no hay un horario común. En cada turno (07–15, 15–23, 23–07) cada unidad se detiene una hora,
 * en cualquier momento salvo la primera y la última hora del turno. Si está libre en el almacén desde su hora
 * preferida (escalonada por unidad), almuerza ahí; si está ocupada, a la última hora permitida, donde esté. Durante su
 * almuerzo no avanza, no descarga y no sale del almacén; las ETA y el planificador lo descuentan.
 */
class ParadasComidaTest {

    /** Paso de un tick a 160x con un tick por segundo: 2,67 minutos simulados. */
    private static final double DT_5D = 160.0 / 3600.0;
    private static final double EPS = 1e-6;

    // ------------------------------------------------------------------------------------------
    // Corrida 5D completa con los datos del caso
    // ------------------------------------------------------------------------------------------

    @Test
    void enLa5DCadaUnidadAlmuerzaUnaHoraPorTurnoDentroDeLoPermitidoYDetenida() throws IOException {
        SimulationEngine motor = motor(ScenarioDefaults.FLOTA, "ALNS", 0, pedidos("ventas.txt"), bloqueos("bloqueo.txt"));
        Map<String, Double> minutosPorTurno = new TreeMap<>(); // "TA01@turno" -> horas almorzando
        int maxSimultaneas = 0, ticksVerificados = 0;
        Set<String> almorzaronEnRuta = new TreeSet<>();
        for (int i = 0; i < 10_000 && motor.enCurso(); i++) {
            double t0 = motor.getAhora();
            Map<String, double[]> antes = estadoUnidades(motor);
            motor.tick(DT_5D);
            double t1 = motor.getAhora();
            int simultaneas = 0;
            for (VehiculoSim v : motor.vehiculos) {
                if (!motor.enParada(v)) continue;
                simultaneas++;
                int turno = HorarioComidas.turno(t1);
                double ini = HorarioComidas.inicioTurno(turno);
                assertTrue(t1 >= ini + 1 - EPS && t1 <= ini + 7 + EPS,
                        v.id + " almuerza fuera de lo permitido (" + SimTime.formato(t1) + ")");
                minutosPorTurno.merge(v.id + "@" + turno, t1 - t0, Double::sum);
                if (v.estado == VehiculoSim.Estado.EN_RUTA || v.estado == VehiculoSim.Estado.ATENDIENDO) almorzaronEnRuta.add(v.id);
                HorarioComidas.Ventana w0 = v.comidas.enCurso(t0);
                if (w0 != null && t1 < w0.fin() - EPS) {
                    ticksVerificados++;
                    assertArrayEquals(antes.get(v.id), new double[]{v.x, v.y, v.kmRecorridos}, EPS,
                            v.id + " se movió durante su almuerzo (" + SimTime.formato(t1) + ")");
                }
            }
            maxSimultaneas = Math.max(maxSimultaneas, simultaneas);
        }
        System.out.println("[ALMUERZO 5D] máx. unidades almorzando a la vez: " + maxSimultaneas + "/" + motor.vehiculos.size()
                + " | almorzaron en ruta: " + almorzaronEnRuta.size() + " | ticks verificados: " + ticksVerificados
                + " | entregados=" + motor.entregados + "/" + motor.pedidos.size() + " tarde=" + motor.entregadosTarde);

        assertEquals(SimulationEngine.FINALIZADO, motor.estado);
        for (Map.Entry<String, Double> e : minutosPorTurno.entrySet()) {
            assertTrue(e.getValue() <= 1.0 + DT_5D + EPS, "más de una hora de almuerzo en " + e.getKey() + ": " + e.getValue());
        }
        // Los 14 turnos completos de la corrida (de 07:00 del día 1 a 23:00 del día 5): una hora cada unidad.
        for (VehiculoSim v : motor.vehiculos) {
            for (int turno = 0; turno < 14; turno++) {
                double h = minutosPorTurno.getOrDefault(v.id + "@" + turno, 0.0);
                assertEquals(1.0, h, DT_5D + EPS, v.id + " no almorzó 1 h en el turno " + turno);
            }
        }
        assertTrue(maxSimultaneas < motor.vehiculos.size(), "no hay un almuerzo común: nunca almuerza toda la flota a la vez");
        assertTrue(ticksVerificados > 1000);

        for (PedidoSim p : motor.pedidos.values()) {
            if (p.estado != PedidoSim.Estado.ENTREGADO) continue;
            VehiculoSim v = motor.buscarVehiculo(p.vehiculoId);
            assertEquals(1.0, v.comidas.horasDeTrabajo(p.llegadaHoras, p.entregadoHoras), 1e-6,
                    p.id + ": la descarga dura 1 h sin contar el almuerzo de " + v.id);
            if (p.despachoHoras >= 0) {
                assertNull(v.comidas.enCurso(p.despachoHoras),
                        p.id + " salió del almacén en pleno almuerzo de " + v.id + ": " + SimTime.formato(p.despachoHoras));
            }
        }
    }

    // ------------------------------------------------------------------------------------------
    // Casos controlados (Almacén Central en (27,14), algoritmo goloso)
    // ------------------------------------------------------------------------------------------

    @Test
    void lasUnidadesLibresAlmuerzanEscalonadasDesdeSuHoraPreferida() {
        SimulationEngine motor = motor(Map.of("auto", 3), "GREEDY", 7.5, List.of(), List.of());
        Map<String, Double> inicio = new TreeMap<>();
        while (motor.getAhora() < 12.0) {
            motor.tick(1 / 60.0);
            for (VehiculoSim v : motor.vehiculos) if (motor.enParada(v)) inicio.putIfAbsent(v.id, motor.getAhora());
            if (Math.abs(motor.getAhora() - 8.5) < 1 / 120.0) {
                assertEquals(1, motor.vehiculos.stream().filter(motor::enParada).count(), "a las 08:30 almuerza solo TA01");
            }
        }
        assertEquals(8.0, inicio.get("TA01"), 0.02);
        assertEquals(9.0, inicio.get("TA02"), 0.02);
        assertEquals(10.0, inicio.get("TA03"), 0.02);
        for (VehiculoSim v : motor.vehiculos) assertFalse(v.comidas.enParada(13.5), v.id + " ya almorzó: no para a las 13:00");
    }

    @Test
    void unidadLibreNoSaleDelAlmacenHastaQueTerminaSuAlmuerzo() {
        // TA01 almuerza en el almacén desde las 08:00. Un pedido de las 08:20 se le planifica y sale a las 09:00.
        SimulationEngine motor = motor(Map.of("auto", 1), "GREEDY", 7.5, List.of(pedido("P1", 47, 14, 8 + 20 / 60.0, 12)), List.of());
        avanzarHasta(motor, 8 + 21 / 60.0);
        VehiculoSim auto = motor.vehiculos.get(0);
        PedidoSim p = motor.pedidos.get("P1");
        assertTrue(motor.enParada(auto));
        double fin = auto.comidas.enCurso(motor.getAhora()).fin();
        assertEquals(9.0, fin, 0.02);
        assertEquals("TA01", p.vehiculoId, "el pedido se planifica durante el almuerzo");
        assertEquals(fin + 0.5, p.etaHoras, EPS, "ETA = salida al terminar el almuerzo + 30 min de viaje");
        avanzarHasta(motor, fin - 0.01);
        assertEquals(0.0, auto.kmRecorridos, EPS);
        assertTrue(p.despachoHoras < 0, "no sale durante su almuerzo");
        avanzarHasta(motor, fin + 0.6);
        assertEquals(fin, p.despachoHoras, EPS, "sale apenas termina el almuerzo");
        assertEquals(fin + 0.5, p.llegadaHoras, EPS);
    }

    @Test
    void unidadOcupadaTodoElTurnoAlmuerzaEnRutaALaUltimaHoraPermitida() {
        // 07:00: una bicicleta (12 km/h) sale hacia (70,44), a 73 km: sin almuerzo llegaría a las 13:05. Nunca está libre,
        // así que almuerza a la última hora permitida del turno (13:00–14:00) donde esté y llega a las 14:05.
        SimulationEngine motor = motor(Map.of("bicicleta", 1), "GREEDY", 7.0, List.of(pedido("P1", 70, 44, 7.0, 24)), List.of());
        motor.tick(0);
        VehiculoSim bici = motor.vehiculos.get(0);
        PedidoSim p = motor.pedidos.get("P1");
        assertEquals(VehiculoSim.Estado.EN_RUTA, bici.estado);
        assertEquals(7.0, p.despachoHoras, EPS);
        assertEquals(14 + 5 / 60.0, p.etaHoras, EPS, "la ETA cuenta su almuerzo");

        avanzarHasta(motor, 13.0);
        assertEquals(72.0, bici.kmRecorridos, EPS, "72 km hasta las 13:00");
        double x = bici.x, y = bici.y;
        avanzarHasta(motor, 13.99);
        assertTrue(motor.enParada(bici));
        assertEquals(72.0, bici.kmRecorridos, EPS, "no avanza durante su almuerzo");
        assertEquals(x, bici.x, EPS);
        assertEquals(y, bici.y, EPS);
        assertEquals(VehiculoSim.Estado.EN_RUTA, bici.estado, "conserva su ruta");
        avanzarHasta(motor, 14.2);
        assertEquals(14 + 5 / 60.0, p.llegadaHoras, EPS, "llega a la hora estimada");
    }

    @Test
    void entregaEnCursoSePausaDuranteElAlmuerzo() {
        // 07:00: bicicleta a (70,37), 66 km: llega 12:30; la descarga (1 h) queda partida por su almuerzo de 13:00.
        SimulationEngine motor = motor(Map.of("bicicleta", 1), "GREEDY", 7.0, List.of(pedido("P1", 70, 37, 7.0, 24)), List.of());
        motor.tick(0);
        VehiculoSim bici = motor.vehiculos.get(0);
        PedidoSim p = motor.pedidos.get("P1");
        avanzarHasta(motor, 12.6);
        assertEquals(VehiculoSim.Estado.ATENDIENDO, bici.estado);
        assertEquals(12.5, p.llegadaHoras, EPS);
        avanzarHasta(motor, 14.4);
        assertNotEquals(PedidoSim.Estado.ENTREGADO, p.estado, "a las 14:24 aún le faltan 6 minutos de descarga");
        avanzarHasta(motor, 14.6);
        assertEquals(PedidoSim.Estado.ENTREGADO, p.estado);
        assertEquals(14.5, p.entregadoHoras, EPS, "30 min antes del almuerzo + 30 min después");
    }

    @Test
    void elSnapshotIndicaElAlmuerzoDeCadaUnidad() {
        SimulationEngine motor = motor(Map.of("bicicleta", 1), "GREEDY", 7.0, List.of(pedido("P1", 70, 44, 7.0, 24)), List.of());
        Corrida corrida = new Corrida("run-test", ScenarioConfig.SIM_5D, motor, new SimulationClock(160));
        motor.tick(0);
        avanzarHasta(motor, 12.0);

        Map<String, Object> antes = SnapshotMapper.map(corrida);
        assertNull(antes.get("paradaComida"), "ya no hay una parada común a toda la flota");
        Map<?, ?> almuerzo = (Map<?, ?>) vehiculo(antes, "TB01").get("almuerzo");
        assertEquals("PENDIENTE", almuerzo.get("estado"));
        assertEquals("01d13h00m", almuerzo.get("inicio"), "a más tardar a las 13:00");
        assertEquals("01d14h00m", almuerzo.get("fin"));
        assertEquals(false, vehiculo(antes, "TB01").get("enParada"));

        avanzarHasta(motor, 13.5);
        Map<String, Object> durante = SnapshotMapper.map(corrida);
        assertEquals("ALMORZANDO", ((Map<?, ?>) vehiculo(durante, "TB01").get("almuerzo")).get("estado"));
        assertEquals(true, vehiculo(durante, "TB01").get("enParada"));
        assertEquals("EN_RUTA", vehiculo(durante, "TB01").get("estado"), "el estado de la ruta se conserva");
        assertEquals(1, ((Map<?, ?>) durante.get("metricas")).get("vehiculosEnParada"));

        avanzarHasta(motor, 14.5);
        Map<String, Object> despues = SnapshotMapper.map(corrida);
        assertEquals("TOMADO", ((Map<?, ?>) vehiculo(despues, "TB01").get("almuerzo")).get("estado"));
        assertEquals(false, vehiculo(despues, "TB01").get("enParada"));
    }

    // ------------------------------------------------------------------------------------------

    private static Map<String, double[]> estadoUnidades(SimulationEngine m) {
        Map<String, double[]> r = new HashMap<>();
        for (VehiculoSim v : m.vehiculos) r.put(v.id, new double[]{v.x, v.y, v.kmRecorridos});
        return r;
    }

    private static Map<?, ?> vehiculo(Map<String, Object> snap, String id) {
        for (Object o : (List<?>) snap.get("vehiculos")) {
            Map<?, ?> v = (Map<?, ?>) o;
            if (id.equals(v.get("id"))) return v;
        }
        throw new AssertionError("No está " + id + " en el snapshot");
    }

    /** Avanza en pasos de 1 minuto simulado hasta {@code t}. */
    private static void avanzarHasta(SimulationEngine m, double t) {
        while (m.getAhora() < t - 1e-9) m.tick(Math.min(1 / 60.0, t - m.getAhora()));
    }

    private static Order pedido(String id, int x, int y, double registro, double horizonte) {
        return new Order(id, new Location("c-" + id, "c-" + id, x, y, Location.LocationType.CUSTOMER), 1, registro, horizonte);
    }

    private static SimulationEngine motor(Map<String, Integer> flota, String algoritmo, double inicio, List<Order> pedidos, List<BloqueoSim> bloqueos) {
        ScenarioConfig config = new ScenarioConfig(ScenarioConfig.SIM_5D, 160, 5, 400, 250, 60, 60, 30);
        return new SimulationEngine(config, AlgorithmSelector.seleccionar(algoritmo, 250), new EjecutorDirecto(),
                LocalDate.of(2026, 1, 1).atStartOfDay(), inicio, flota, pedidos, bloqueos);
    }

    private static List<Order> pedidos(String archivo) throws IOException {
        OrderRecordParser parser = new OrderRecordParser();
        List<Order> lista = new ArrayList<>();
        for (String linea : Files.readAllLines(data(archivo))) if (!linea.isBlank()) lista.add(parser.parse(linea.trim()));
        return lista;
    }

    private static List<BloqueoSim> bloqueos(String archivo) throws IOException {
        List<BloqueoSim> lista = new ArrayList<>();
        int n = 0;
        for (String linea : Files.readAllLines(data(archivo))) {
            if (!linea.isBlank()) lista.add(BloqueoSim.desdeLinea("BLQ-" + (++n), linea));
        }
        return lista;
    }

    private static Path data(String archivo) {
        Path p = Path.of("..", "data", archivo);
        return Files.exists(p) ? p : Path.of("data", archivo);
    }

    /** Ejecuta cada tarea en el hilo que la envía (planificación síncrona y reproducible). */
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
