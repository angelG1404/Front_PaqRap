package com.paqrap.simulacion;

import com.paqrap.config.ScenarioDefaults;
import com.paqrap.ingesta.OrderRecordParser;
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
 * Paradas de comida: todos los días, almuerzo de 14:00 a 15:00 (turno 07–15) y cena de 19:00 a 20:00 (turno 15–23).
 * Todas las unidades se detienen (no avanzan, no descargan y no salen del almacén) y retoman su ruta al terminar.
 * Las ETA y el planificador cuentan con esas horas. El oráculo es independiente de la implementación: solo usa las ventanas.
 */
class ParadasComidaTest {

    /** Ventanas [inicio, fin) en horas del día: almuerzo y cena. */
    private static final double[][] PARADAS = {{14.0, 15.0}, {19.0, 20.0}};
    /** Paso de un tick a 160x con un tick por segundo: 2,67 minutos simulados. */
    private static final double DT_5D = 160.0 / 3600.0;
    private static final double EPS = 1e-6;

    // ------------------------------------------------------------------------------------------
    // Corrida 5D completa con los datos del caso
    // ------------------------------------------------------------------------------------------

    @Test
    void enLa5DNingunaUnidadSeMueveNiEntregaEnAlmuerzoNiCena() throws IOException {
        SimulationEngine motor = motor(ScenarioDefaults.FLOTA, "ALNS", pedidos("ventas.txt"), bloqueos("bloqueo.txt"));
        Map<String, Integer> activasAlIniciar = new TreeMap<>();
        Map<String, Integer> reanudaron = new TreeMap<>();
        int ticksEnParada = 0;
        for (int i = 0; i < 10_000 && motor.enCurso(); i++) {
            double t0 = motor.getAhora();
            Map<String, double[]> antes = estadoUnidades(motor);
            Map<String, String> estadosAntes = estados(motor);
            double kmAntes = motor.distanciaTotal;
            int entregadosAntes = motor.entregados;

            motor.tick(DT_5D);
            double t1 = motor.getAhora();
            int dia = (int) Math.floor(t1 / 24);

            for (double[] w : PARADAS) {
                String clave = "d" + (dia + 1) + "@" + (int) w[0];
                if (cruza(t0, t1, dia * 24 + w[0])) {
                    int activas = (int) motor.vehiculos.stream().filter(v -> v.estado != VehiculoSim.Estado.LIBRE
                            && v.estado != VehiculoSim.Estado.AVERIADO).count();
                    activasAlIniciar.put(clave, activas);
                }
                if (cruza(t0, t1, dia * 24 + w[1] + 0.25)) {
                    // Un cuarto de hora después de la parada, alguna unidad ya está en movimiento.
                    reanudaron.put(clave, motor.vehiculos.stream().anyMatch(v -> v.estado == VehiculoSim.Estado.EN_RUTA
                            || v.estado == VehiculoSim.Estado.REGRESANDO) ? 1 : 0);
                }
            }
            if (ventana(t0) >= 0 && ventana(t0) == ventana(t1)) {
                ticksEnParada++;
                String hora = SimTime.formato(t1);
                for (VehiculoSim v : motor.vehiculos) {
                    assertArrayEquals(antes.get(v.id), new double[]{v.x, v.y, v.kmRecorridos}, EPS,
                            v.id + " se movió durante una parada de comida (" + hora + ")");
                    assertEquals(estadosAntes.get(v.id), v.estado.name(), v.id + " cambió de estado durante una parada de comida (" + hora + ")");
                }
                assertEquals(kmAntes, motor.distanciaTotal, EPS, "La flota sumó km durante una parada de comida (" + hora + ")");
                assertEquals(entregadosAntes, motor.entregados, "Se completó una entrega durante una parada de comida (" + hora + ")");
            }
        }
        System.out.println("[COMIDAS 5D] unidades activas detenidas al iniciar cada parada: " + activasAlIniciar
                + " | en movimiento 15 min después (1 = sí): " + reanudaron
                + " | ticks verificados dentro de paradas: " + ticksEnParada + " | entregados=" + motor.entregados
                + "/" + motor.pedidos.size() + " tarde=" + motor.entregadosTarde + " estado=" + motor.estado);

        assertEquals(SimulationEngine.FINALIZADO, motor.estado);
        assertEquals(10, activasAlIniciar.size(), "Almuerzo y cena deben verificarse los 5 días");
        assertTrue(ticksEnParada >= 10 * 20, "Cada parada dura 1 h (~22 ticks a 160x)");
        assertTrue(activasAlIniciar.entrySet().stream().anyMatch(e -> e.getKey().endsWith("@14") && e.getValue() > 0),
                "Alguna unidad debía estar en ruta a las 14:00");
        assertTrue(activasAlIniciar.entrySet().stream().anyMatch(e -> e.getKey().endsWith("@19") && e.getValue() > 0),
                "Alguna unidad debía estar en ruta a las 19:00");

        for (PedidoSim p : motor.pedidos.values()) {
            if (p.llegadaHoras >= 0) {
                assertFalse(estrictamenteDentroDeParada(p.llegadaHoras),
                        p.id + " llegó al cliente en plena parada de comida: " + SimTime.formato(p.llegadaHoras));
            }
            if (p.despachoHoras >= 0) {
                assertTrue(ventana(p.despachoHoras) < 0,
                        p.id + " salió del almacén en plena parada de comida: " + SimTime.formato(p.despachoHoras));
            }
            if (p.estado == PedidoSim.Estado.ENTREGADO) {
                assertEquals(1.0, horasFueraDeParadas(p.llegadaHoras, p.entregadoHoras), EPS,
                        p.id + ": la descarga dura 1 h sin contar las paradas (llegó " + SimTime.formato(p.llegadaHoras)
                                + ", terminó " + SimTime.formato(p.entregadoHoras) + ")");
            }
        }
    }

    // ------------------------------------------------------------------------------------------
    // Casos controlados: 1 auto (40 km/h) en el Almacén Central (27,14) y algoritmo goloso
    // ------------------------------------------------------------------------------------------

    @Test
    void unidadEnRutaSeDetieneALas14YRetomaALas15CadaDia() {
        for (int dia = 0; dia < 3; dia++) {
            double base = dia * 24;
            // Sale a las 13:30 hacia un cliente a 30 km (0,75 h): sin almuerzo llegaría a las 14:15.
            SimulationEngine motor = motorUnAuto(List.of(pedido("P1", 57, 14, base + 13.5, 12)));
            motor.tick(base + 13.5);
            motor.tick(0); // aplica el plan: sale del almacén
            VehiculoSim auto = motor.vehiculos.get(0);
            PedidoSim p = motor.pedidos.get("P1");
            assertEquals(VehiculoSim.Estado.EN_RUTA, auto.estado);
            assertEquals(base + 13.5, p.despachoHoras, EPS);
            assertEquals(base + 15.25, p.etaHoras, EPS, "La ETA suma la hora de almuerzo (día " + (dia + 1) + ")");

            avanzarHasta(motor, base + 14.0);
            assertEquals(20.0, auto.kmRecorridos, EPS, "Recorre 20 km hasta las 14:00");
            double x = auto.x, y = auto.y;
            avanzarHasta(motor, base + 14.99);
            assertEquals(20.0, auto.kmRecorridos, EPS, "No avanza durante el almuerzo (día " + (dia + 1) + ")");
            assertEquals(x, auto.x, EPS);
            assertEquals(y, auto.y, EPS);
            assertEquals(VehiculoSim.Estado.EN_RUTA, auto.estado, "Conserva su ruta durante el almuerzo");
            assertEquals(base + 15.25, p.etaHoras, EPS);

            avanzarHasta(motor, base + 15.1);
            assertEquals(24.0, auto.kmRecorridos, EPS, "Retoma la ruta a las 15:00");
            avanzarHasta(motor, base + 15.3);
            assertEquals(base + 15.25, p.llegadaHoras, EPS, "Llega a la hora estimada (día " + (dia + 1) + ")");
        }
    }

    @Test
    void entregaEnCursoSePausaDuranteElAlmuerzo() {
        // Sale a las 13:00 hacia un cliente a 20 km: llega 13:30 y la descarga (1 h) queda partida por el almuerzo.
        SimulationEngine motor = motorUnAuto(List.of(pedido("P1", 47, 14, 13.0, 12)));
        motor.tick(13.0);
        motor.tick(0);
        VehiculoSim auto = motor.vehiculos.get(0);
        PedidoSim p = motor.pedidos.get("P1");

        avanzarHasta(motor, 13.6);
        assertEquals(VehiculoSim.Estado.ATENDIENDO, auto.estado);
        assertEquals(13.5, p.llegadaHoras, EPS);
        avanzarHasta(motor, 15.4);
        assertEquals(VehiculoSim.Estado.ATENDIENDO, auto.estado, "A las 15:24 aún le faltan 6 minutos de descarga");
        assertNotEquals(PedidoSim.Estado.ENTREGADO, p.estado);
        avanzarHasta(motor, 15.6);
        assertEquals(PedidoSim.Estado.ENTREGADO, p.estado);
        assertEquals(15.5, p.entregadoHoras, EPS, "30 min antes del almuerzo + 30 min después");
    }

    @Test
    void unidadLibreNoSaleDelAlmacenHastaQueTerminaElAlmuerzo() {
        // Pedido registrado a las 14:20: se planifica, pero la unidad sale recién a las 15:00.
        SimulationEngine motor = motorUnAuto(List.of(pedido("P1", 47, 14, 14 + 20 / 60.0, 12)));
        motor.tick(14 + 20 / 60.0);
        motor.tick(0);
        VehiculoSim auto = motor.vehiculos.get(0);
        PedidoSim p = motor.pedidos.get("P1");
        assertEquals("TA01", p.vehiculoId, "El pedido se planifica durante el almuerzo");
        assertEquals(15.5, p.etaHoras, EPS, "ETA = salida a las 15:00 + 30 min de viaje");

        avanzarHasta(motor, 14.99);
        assertEquals(27.0, auto.x, EPS);
        assertEquals(14.0, auto.y, EPS);
        assertEquals(0.0, auto.kmRecorridos, EPS);
        assertTrue(p.despachoHoras < 0, "No debe salir del almacén durante el almuerzo");

        avanzarHasta(motor, 15.6);
        assertEquals(15.0, p.despachoHoras, EPS, "Sale exactamente al terminar el almuerzo");
        assertEquals(15.5, p.llegadaHoras, EPS);
    }

    @Test
    void unidadEnRutaSeDetieneALas19YRetomaALas20() {
        // Sale a las 18:30 hacia un cliente a 30 km (0,75 h): sin cena llegaría a las 19:15.
        SimulationEngine motor = motorUnAuto(List.of(pedido("P1", 57, 14, 18.5, 12)));
        motor.tick(18.5);
        motor.tick(0);
        VehiculoSim auto = motor.vehiculos.get(0);
        PedidoSim p = motor.pedidos.get("P1");
        assertEquals(VehiculoSim.Estado.EN_RUTA, auto.estado);
        assertEquals(20.25, p.etaHoras, EPS, "La ETA suma la hora de cena");

        avanzarHasta(motor, 19.0);
        assertEquals(20.0, auto.kmRecorridos, EPS, "Recorre 20 km hasta las 19:00");
        double x = auto.x, y = auto.y;
        avanzarHasta(motor, 19.99);
        assertEquals(20.0, auto.kmRecorridos, EPS, "No avanza durante la cena");
        assertEquals(x, auto.x, EPS);
        assertEquals(y, auto.y, EPS);
        assertEquals(VehiculoSim.Estado.EN_RUTA, auto.estado, "Conserva su ruta durante la cena");

        avanzarHasta(motor, 20.1);
        assertEquals(24.0, auto.kmRecorridos, EPS, "Retoma la ruta a las 20:00");
        avanzarHasta(motor, 20.3);
        assertEquals(20.25, p.llegadaHoras, EPS, "Llega a la hora estimada");
    }

    @Test
    void entregaEnCursoSePausaDuranteLaCena() {
        // Sale a las 18:00 hacia un cliente a 20 km: llega 18:30 y la descarga (1 h) queda partida por la cena.
        SimulationEngine motor = motorUnAuto(List.of(pedido("P1", 47, 14, 18.0, 12)));
        motor.tick(18.0);
        motor.tick(0);
        VehiculoSim auto = motor.vehiculos.get(0);
        PedidoSim p = motor.pedidos.get("P1");

        avanzarHasta(motor, 18.6);
        assertEquals(VehiculoSim.Estado.ATENDIENDO, auto.estado);
        assertEquals(18.5, p.llegadaHoras, EPS);
        avanzarHasta(motor, 20.4);
        assertEquals(VehiculoSim.Estado.ATENDIENDO, auto.estado, "A las 20:24 aún le faltan 6 minutos de descarga");
        avanzarHasta(motor, 20.6);
        assertEquals(PedidoSim.Estado.ENTREGADO, p.estado);
        assertEquals(20.5, p.entregadoHoras, EPS, "30 min antes de la cena + 30 min después");
    }

    @Test
    void unidadLibreNoSaleDelAlmacenHastaQueTerminaLaCena() {
        // Pedido registrado a las 19:20: se planifica, pero la unidad sale recién a las 20:00.
        SimulationEngine motor = motorUnAuto(List.of(pedido("P1", 47, 14, 19 + 20 / 60.0, 12)));
        motor.tick(19 + 20 / 60.0);
        motor.tick(0);
        VehiculoSim auto = motor.vehiculos.get(0);
        PedidoSim p = motor.pedidos.get("P1");
        assertEquals("TA01", p.vehiculoId, "El pedido se planifica durante la cena");
        assertEquals(20.5, p.etaHoras, EPS, "ETA = salida a las 20:00 + 30 min de viaje");

        avanzarHasta(motor, 19.99);
        assertEquals(0.0, auto.kmRecorridos, EPS);
        assertTrue(p.despachoHoras < 0, "No debe salir del almacén durante la cena");

        avanzarHasta(motor, 20.6);
        assertEquals(20.0, p.despachoHoras, EPS, "Sale exactamente al terminar la cena");
        assertEquals(20.5, p.llegadaHoras, EPS);
    }

    @Test
    void elSnapshotIndicaLaParadaDeComida() {
        SimulationEngine motor = motorUnAuto(List.of(pedido("P1", 57, 14, 13.5, 12)));
        Corrida corrida = new Corrida("run-test", ScenarioConfig.SIM_5D, motor, new SimulationClock(160));
        motor.tick(13.5);
        motor.tick(0);

        Map<String, Object> antes = SnapshotMapper.map(corrida);
        Map<?, ?> parada = (Map<?, ?>) antes.get("paradaComida");
        assertNotNull(parada, "El snapshot debe traer el bloque 'paradaComida'");
        assertEquals("ALMUERZO", parada.get("tipo"));
        assertEquals("Almuerzo", parada.get("nombre"));
        assertEquals(false, parada.get("activo"));
        assertEquals("01d14h00m", parada.get("inicio"));
        assertEquals("01d15h00m", parada.get("fin"));
        assertEquals(60, parada.get("duracionMin"));
        assertEquals(false, vehiculo(antes, "TA01").get("enParada"));

        avanzarHasta(motor, 14.5);
        Map<String, Object> durante = SnapshotMapper.map(corrida);
        parada = (Map<?, ?>) durante.get("paradaComida");
        assertEquals(true, parada.get("activo"));
        assertEquals("01d15h00m", parada.get("fin"));
        assertEquals("2026-01-01T15:00:00", parada.get("finIso"));
        assertEquals(true, vehiculo(durante, "TA01").get("enParada"));
        assertEquals("EN_RUTA", vehiculo(durante, "TA01").get("estado"), "El estado de la ruta se conserva");
        assertEquals(1, ((Map<?, ?>) durante.get("metricas")).get("vehiculosEnParada"));

        avanzarHasta(motor, 15.1);
        Map<String, Object> despues = SnapshotMapper.map(corrida);
        parada = (Map<?, ?>) despues.get("paradaComida");
        assertEquals(false, parada.get("activo"));
        assertEquals("CENA", parada.get("tipo"), "Después del almuerzo se informa la cena");
        assertEquals("Cena", parada.get("nombre"));
        assertEquals("01d19h00m", parada.get("inicio"));
        assertEquals(false, vehiculo(despues, "TA01").get("enParada"));

        avanzarHasta(motor, 19.5);
        Map<String, Object> cena = SnapshotMapper.map(corrida);
        parada = (Map<?, ?>) cena.get("paradaComida");
        assertEquals(true, parada.get("activo"));
        assertEquals("CENA", parada.get("tipo"));
        assertEquals("01d20h00m", parada.get("fin"));
        assertEquals(true, vehiculo(cena, "TA01").get("enParada"));

        avanzarHasta(motor, 20.1);
        parada = (Map<?, ?>) SnapshotMapper.map(corrida).get("paradaComida");
        assertEquals(false, parada.get("activo"));
        assertEquals("02d14h00m", parada.get("inicio"), "Después de la cena se informa el almuerzo del día siguiente");
    }

    // ------------------------------------------------------------------------------------------

    /** Índice de la parada (0 almuerzo, 1 cena) del día en que cae {@code t}, o -1 si está fuera de ellas. */
    private static int ventana(double t) {
        double h = t - Math.floor(t / 24) * 24;
        for (int i = 0; i < PARADAS.length; i++) {
            if (h >= PARADAS[i][0] - 1e-9 && h < PARADAS[i][1] - 1e-9) return (int) Math.floor(t / 24) * 10 + i;
        }
        return -1;
    }

    private static boolean estrictamenteDentroDeParada(double t) {
        double h = t - Math.floor(t / 24) * 24;
        for (double[] w : PARADAS) if (h > w[0] + 1e-6 && h < w[1] - 1e-6) return true;
        return false;
    }

    private static boolean cruza(double t0, double t1, double instante) {
        return t0 < instante && t1 >= instante;
    }

    /** Horas de [a, b] que no caen en ninguna parada de comida (14:00–15:00 y 19:00–20:00 de cada día). */
    private static double horasFueraDeParadas(double a, double b) {
        double total = b - a;
        for (int d = (int) Math.floor(a / 24) - 1; d <= (int) Math.floor(b / 24) + 1; d++) {
            for (double[] w : PARADAS) {
                double ini = d * 24 + w[0], fin = d * 24 + w[1];
                total -= Math.max(0, Math.min(b, fin) - Math.max(a, ini));
            }
        }
        return total;
    }

    private static Map<String, double[]> estadoUnidades(SimulationEngine m) {
        Map<String, double[]> r = new HashMap<>();
        for (VehiculoSim v : m.vehiculos) r.put(v.id, new double[]{v.x, v.y, v.kmRecorridos});
        return r;
    }

    private static Map<String, String> estados(SimulationEngine m) {
        Map<String, String> r = new HashMap<>();
        for (VehiculoSim v : m.vehiculos) r.put(v.id, v.estado.name());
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

    private static SimulationEngine motorUnAuto(List<Order> pedidos) {
        return motor(Map.of("auto", 1), "GREEDY", pedidos, List.of());
    }

    private static SimulationEngine motor(Map<String, Integer> flota, String algoritmo, List<Order> pedidos, List<BloqueoSim> bloqueos) {
        ScenarioConfig config = new ScenarioConfig(ScenarioConfig.SIM_5D, 160, 5, 400, 250, 60, 60, 30);
        SimulationEngine motor = new SimulationEngine(config, AlgorithmSelector.seleccionar(algoritmo, 250), new EjecutorDirecto(),
                LocalDate.of(2026, 1, 1).atStartOfDay(), 0, flota, pedidos, bloqueos);
        return motor;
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
