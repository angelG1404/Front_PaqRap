package com.paqrap.simulacion;

import com.paqrap.config.ScenarioDefaults;
import com.paqrap.model.Location;
import com.paqrap.model.Roadblock;
import com.paqrap.planificador.AlgorithmSelector;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Operación diaria: ninguna unidad en movimiento puede ocupar un nodo bloqueado ni trazar un camino que lo cruce.
 * Si un bloqueo aparece delante de una unidad en ruta, debe rodearlo y llegar (replanificar), no atravesarlo.
 */
class BloqueosOperacionDiariaTest {

    /** 0,1 km por tick para la unidad más rápida (40 km/h): cada nodo del recorrido se muestrea. */
    private static final double DT = 0.0025;
    private static final double TOL = 0.12;

    @Test
    void unBloqueoDelanteHaceRodearYLlegar() {
        SimulationEngine motor = motorDiario(10.0);
        motor.registrarPedido("c-sur", 45, 4, 3, 6);
        VehiculoSim v = esperarEnRuta(motor, 31);
        double kmAntes = v.kmRecorridos;

        // Muralla vertical x=38, y=5..25 que cruza la calle y=14 por la que va la unidad.
        motor.agregarBloqueos(List.of(bloqueo("BLQ-T1", motor.getAhora(), motor.getAhora() + 5, new int[][]{{38, 5}, {38, 25}})));
        Verificador verificador = new Verificador(motor);
        PedidoSim pedido = motor.pedidos.values().iterator().next();
        for (int i = 0; i < 4000 && pedido.estado != PedidoSim.Estado.ENTREGADO; i++) { motor.tick(DT); verificador.revisar(); }

        assertEquals(PedidoSim.Estado.ENTREGADO, pedido.estado, "El pedido debe llegar rodeando el bloqueo");
        assertTrue(v.kmRecorridos - kmAntes > 20, "El rodeo es más largo que el camino directo bloqueado");
        assertEquals(0, verificador.infracciones, verificador.detalle.toString());
    }

    @Test
    void siElSiguienteNodoSeCierraLaUnidadRetrocedeEnLugarDeEntrar() {
        SimulationEngine motor = motorDiario(10.0);
        motor.registrarPedido("c-sur", 45, 4, 3, 6);
        VehiculoSim v = esperarEnRuta(motor, 31);
        // Se detiene en un punto intermedio entre dos nodos y cierra justo el nodo que tiene delante.
        while (Math.abs(v.x - Math.rint(v.x)) < 0.3 || Math.abs(v.y - 14) > 1e-9) motor.tick(DT);
        int delante = (int) Math.ceil(v.x);
        motor.agregarBloqueos(List.of(bloqueo("BLQ-T2", motor.getAhora(), motor.getAhora() + 5, new int[][]{{delante, 10}, {delante, 18}})));

        Verificador verificador = new Verificador(motor);
        verificador.revisar();
        for (int i = 0; i < 4000 && !v.paradas.isEmpty() && v.paradas.get(0).estado != PedidoSim.Estado.ENTREGADO; i++) {
            motor.tick(DT); verificador.revisar();
        }
        assertEquals(0, verificador.infracciones, verificador.detalle.toString());
        assertEquals(PedidoSim.Estado.ENTREGADO, motor.pedidos.values().iterator().next().estado);
    }

    @Test
    void conLosBloqueosDelArchivoNingunaUnidadLosAtraviesa() throws IOException {
        // Operación diaria desde las 00:00 con data/bloqueo.txt: el día 01 del archivo es hoy.
        SimulationEngine motor = motorDiario(0.0);
        List<BloqueoSim> lista = new ArrayList<>();
        int n = 0;
        for (String linea : Files.readAllLines(data("bloqueo.txt"))) if (!linea.isBlank()) lista.add(BloqueoSim.desdeLinea("BLQ-" + (++n), linea));
        motor.agregarBloqueos(lista);

        Random azar = new Random(7);
        Verificador verificador = new Verificador(motor);
        boolean huboBloqueo = false;
        int pedidosRegistrados = 0;
        for (int i = 0; i < 6400 && motor.enCurso(); i++) { // 16 h
            if (i % 40 == 0 && pedidosRegistrados < 120) {
                motor.registrarPedido("c" + pedidosRegistrados, 1 + azar.nextInt(68), 1 + azar.nextInt(48), 1 + azar.nextInt(6), 6);
                pedidosRegistrados++;
            }
            motor.tick(DT);
            huboBloqueo |= !motor.bloqueosVigentes.isEmpty();
            verificador.revisar();
        }
        assertTrue(huboBloqueo);
        assertTrue(motor.entregados > 20, "La operación debió entregar pedidos (entregados=" + motor.entregados + ")");
        assertEquals(0, verificador.infracciones, verificador.detalle.toString());
        System.out.printf("[BLOQUEOS DIARIO] pedidos=%d entregados=%d tarde=%d km=%.1f verificaciones=%d%n",
                motor.pedidos.size(), motor.entregados, motor.entregadosTarde, motor.distanciaTotal, verificador.verificaciones);
    }

    // ------------------------------------------------------------------------------------------

    /**
     * Comprueba en cada tick que las unidades en movimiento no pisan ni planean pisar nodos bloqueados.
     * Se admiten dos excepciones físicas: el nodo desde el que arrancan (p. ej. un cliente ubicado sobre el
     * bloqueo) y los nodos que se cierran justo a su lado (deben poder salir por donde vinieron).
     */
    private static final class Verificador {
        private final SimulationEngine motor;
        private final int ancho = ScenarioDefaults.GRID_ANCHO + 1, alto = ScenarioDefaults.GRID_ALTO + 1;
        private boolean[] previo = new boolean[ancho * alto];
        private final Map<String, java.util.Set<Integer>> exentos = new HashMap<>();
        private final java.util.Set<String> enMarchaAntes = new java.util.HashSet<>();
        int infracciones, verificaciones;
        final StringBuilder detalle = new StringBuilder();

        Verificador(SimulationEngine motor) { this.motor = motor; snapshot(); }

        private void snapshot() {
            for (int y = 0; y < alto; y++) for (int x = 0; x < ancho; x++) previo[y * ancho + x] = motor.rutas.estaBloqueado(x, y);
        }

        void revisar() {
            for (VehiculoSim v : motor.vehiculos) {
                boolean enMarcha = v.estado == VehiculoSim.Estado.EN_RUTA || v.estado == VehiculoSim.Estado.REGRESANDO;
                if (!enMarcha) { enMarchaAntes.remove(v.id); exentos.remove(v.id); continue; }
                java.util.Set<Integer> libres = exentos.computeIfAbsent(v.id, k -> new java.util.HashSet<>());
                int nx = (int) Math.rint(v.x), ny = (int) Math.rint(v.y);
                if (enMarchaAntes.add(v.id)) libres.add(ny * ancho + nx); // arranca desde aquí
                // Nodos que se cerraron este tick a menos de 1 km de la unidad: puede salir por ellos.
                for (int y = Math.max(0, (int) Math.floor(v.y) - 1); y <= Math.min(alto - 1, (int) Math.ceil(v.y) + 1); y++)
                    for (int x = Math.max(0, (int) Math.floor(v.x) - 1); x <= Math.min(ancho - 1, (int) Math.ceil(v.x) + 1); x++)
                        if (!previo[y * ancho + x] && motor.rutas.estaBloqueado(x, y) && Math.abs(v.x - x) + Math.abs(v.y - y) < 1.0 + 1e-6) libres.add(y * ancho + x);
                verificaciones++;
                int[][] camino = v.camino.toArray(new int[0][]);
                for (int i = 0; i < camino.length - 1; i++) {
                    if (motor.rutas.estaBloqueado(camino[i][0], camino[i][1]) && !libres.contains(camino[i][1] * ancho + camino[i][0]))
                        falla(v, "camino pendiente cruza el nodo bloqueado " + camino[i][0] + "," + camino[i][1]);
                }
                boolean cercaDeNodo = Math.abs(v.x - nx) < TOL && Math.abs(v.y - ny) < TOL;
                if (cercaDeNodo && motor.rutas.estaBloqueado(nx, ny) && !libres.contains(ny * ancho + nx)) {
                    boolean esDestino = camino.length == 0 || (camino[camino.length - 1][0] == nx && camino[camino.length - 1][1] == ny);
                    if (!esDestino) falla(v, "entró al nodo bloqueado " + nx + "," + ny);
                }
            }
            snapshot();
        }

        private void falla(VehiculoSim v, String mensaje) {
            infracciones++;
            if (detalle.length() < 1500) detalle.append(v.id).append(" [").append(v.estado).append(" pos=").append(v.x).append(",").append(v.y)
                    .append(" camino=").append(v.camino.size()).append("] t=").append(SimTime.formato(motor.getAhora())).append(": ").append(mensaje).append('\n');
        }
    }

    private static VehiculoSim esperarEnRuta(SimulationEngine motor, double xMinima) {
        for (int i = 0; i < 6000; i++) {
            motor.tick(DT);
            for (VehiculoSim v : motor.vehiculos) {
                if (v.estado == VehiculoSim.Estado.EN_RUTA && v.x >= xMinima && v.x <= xMinima + 2 && Math.abs(v.y - 14) < 1e-9) return v;
            }
        }
        return fail("Ninguna unidad salió hacia el este");
    }

    private static BloqueoSim bloqueo(String id, double desde, double hasta, int[][] puntos) {
        List<Location> ruta = new ArrayList<>();
        List<int[]> vertices = new ArrayList<>();
        for (int[] p : puntos) {
            ruta.add(new Location("BLOCKED", "Blocked", p[0], p[1], Location.LocationType.CUSTOMER));
            vertices.add(p);
        }
        return new BloqueoSim(id, new Roadblock(ruta, desde, hasta), vertices);
    }

    private static SimulationEngine motorDiario(double inicioHoras) {
        ScenarioConfig config = new ScenarioConfig(ScenarioConfig.DIARIO, 1, 1, 400, 250, 60, 60, 30);
        return new SimulationEngine(config, AlgorithmSelector.seleccionar("ALNS", 250), new EjecutorDirecto(),
                LocalDate.of(2026, 1, 1).atStartOfDay(), inicioHoras, ScenarioDefaults.FLOTA, List.of(), List.of());
    }

    private static Path data(String archivo) {
        Path p = Path.of("..", "data", archivo);
        return Files.exists(p) ? p : Path.of("data", archivo);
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
