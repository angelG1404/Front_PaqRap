package com.paqrap.simulacion;

import com.paqrap.config.ScenarioDefaults;
import com.paqrap.ingesta.OrderRecordParser;
import com.paqrap.model.Order;
import com.paqrap.planificador.AlgorithmSelector;
import com.paqrap.planificador.InstanciaPlanificacion;
import com.paqrap.planificador.PlanResultado;
import com.paqrap.planificador.PlanningAlgorithm;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.TimeUnit;

/** Medición temporal del escenario de colapso (no corre en la suite normal: -Dbench=true). */
@EnabledIfSystemProperty(named = "bench", matches = "true")
class BenchColapsoTest {

    @Test
    void medirColapso() throws Exception {
        String archivo = System.getProperty("bench.archivo", "../data/pedidos_colapso.txt");
        long limite = Long.getLong("bench.limite", 1500);
        int iter = Integer.getInteger("bench.iter", 250);
        String algoritmo = System.getProperty("bench.alg", "ALNS");
        OrderRecordParser parser = new OrderRecordParser();
        List<Order> pedidos = new ArrayList<>();
        for (String l : Files.readAllLines(Path.of(archivo))) if (!l.isBlank()) pedidos.add(parser.parse(l.trim()));

        long[] tiempos = new long[1];
        int[] planes = new int[1];
        List<Long> duraciones = new ArrayList<>();
        PlanningAlgorithm base = AlgorithmSelector.seleccionar(algoritmo, iter);
        PlanningAlgorithm medido = new PlanningAlgorithm() {
            public String nombre() { return base.nombre(); }
            public PlanResultado planificar(InstanciaPlanificacion i, long ms) {
                long t = System.nanoTime();
                PlanResultado r = base.planificar(i, ms);
                long d = (System.nanoTime() - t) / 1_000_000;
                tiempos[0] += d; planes[0]++; duraciones.add(d);
                String traza = System.getProperty("bench.trace");
                if (traza != null) {
                    r.rutas().forEach((vid, ords) -> {
                        if (ords.stream().noneMatch(o -> o.getId().equals(traza))) return;
                        var vd = i.vehiculos().stream().filter(x -> x.id().equals(vid)).findFirst().orElseThrow();
                        System.out.printf("[BENCH] plan@%s %s desde %s(%d,%d) a las %s ruta=%s%n", SimTime.formato(i.ahoraHoras()), vid,
                                vd.almacenId(), vd.x(), vd.y(), SimTime.formato(vd.disponibleDesdeHoras()),
                                ords.stream().map(o -> o.getId() + "(" + (int) o.getDestination().getX() + "," + (int) o.getDestination().getY() + ")").toList());
                        for (var x : i.vehiculos()) {
                            var ro = r.rutas().getOrDefault(x.id(), List.of());
                            System.out.printf("[BENCH]    %s %s(%d,%d) desde %s -> %s%n", x.id(), x.almacenId(), x.x(), x.y(),
                                    SimTime.formato(x.disponibleDesdeHoras()),
                                    ro.stream().map(o -> o.getId() + "(" + (int) o.getDestination().getX() + "," + (int) o.getDestination().getY()
                                            + ",q" + o.getQuantity() + ",vence " + SimTime.formato(o.getDeadlineHours()) + ")").toList());
                        }
                        System.out.printf("[BENCH]    pedidos=%d sinAsignar=%s%n", i.pedidos().size(), r.noAsignados().stream().map(Order::getId).toList());
                    });
                    if (r.noAsignados().stream().anyMatch(o -> o.getId().equals(traza)))
                        System.out.printf("[BENCH] plan@%s %s sin asignar%n", SimTime.formato(i.ahoraHoras()), traza);
                }
                return r;
            }
        };
        ScenarioConfig config = new ScenarioConfig(ScenarioConfig.COLAPSO, 500, 5, limite, iter, 60, 60, 30);
        SimulationEngine m = new SimulationEngine(config, medido, new Directo(),
                LocalDate.of(2026, 12, 1).atStartOfDay(), 0, ScenarioDefaults.FLOTA, pedidos, List.of());
        long t0 = System.currentTimeMillis();
        for (int i = 0; i < 200_000 && m.enCurso(); i++) m.tick(500.0 / 3600.0);
        long real = System.currentTimeMillis() - t0;
        Collections.sort(duraciones);
        System.out.printf("%n[BENCH %s %s lim=%d iter=%d] estado=%s t=%s entregados=%d planes=%d planMedio=%dms p95=%dms max=%dms real=%ds%n",
                algoritmo, Path.of(archivo).getFileName(), limite, iter, m.estado, SimTime.formato(m.ahora), m.entregados, planes[0],
                planes[0] == 0 ? 0 : tiempos[0] / planes[0], duraciones.isEmpty() ? 0 : duraciones.get((int) (duraciones.size() * 0.95)),
                duraciones.isEmpty() ? 0 : duraciones.get(duraciones.size() - 1), real / 1000);
        System.out.println("[BENCH] causa=" + m.causa);
        for (PedidoSim p : m.pedidos.values()) {
            if (!p.atrasado(m.ahora)) continue;
            System.out.printf("[BENCH] vencido %s qty=%d reg=%s plazo=%s ventana=%.0fh estado=%s veh=%s despacho=%s llegada=%s dest=(%d,%d)%n",
                    p.id, p.cantidad, SimTime.formato(p.registroHoras), SimTime.formato(p.deadlineHoras), p.deadlineHoras - p.registroHoras,
                    p.estado, p.vehiculoId, p.despachoHoras < 0 ? "-" : SimTime.formato(p.despachoHoras),
                    p.llegadaHoras < 0 ? "-" : SimTime.formato(p.llegadaHoras),
                    (int) p.order.getDestination().getX(), (int) p.order.getDestination().getY());
            m.vehiculos.stream().filter(v -> v.id.equals(p.vehiculoId)).findFirst().ifPresent(v -> {
                StringBuilder sb = new StringBuilder();
                for (int k = 0; k < v.paradas.size(); k++) {
                    PedidoSim q = v.paradas.get(k);
                    sb.append(String.format(" %s%s(%d,%d) plazo=%s llegada=%s ent=%s;", k == v.indiceParada ? ">" : "", q.id, q.x, q.y,
                            SimTime.formato(q.deadlineHoras), q.llegadaHoras < 0 ? "-" : SimTime.formato(q.llegadaHoras),
                            q.entregadoHoras < 0 ? "-" : SimTime.formato(q.entregadoHoras)));
                }
                System.out.printf("[BENCH]   %s %s en (%.1f,%.1f) almacen=%s atendiendoHasta=%s paradas:%s%n", v.id, v.estado, v.x, v.y,
                        p.almacenDespacho, SimTime.formato(v.atendiendoHasta), sb);
            });
        }
        Map<String, Integer> estados = new TreeMap<>();
        for (VehiculoSim v : m.vehiculos) estados.merge(v.tipo + ":" + v.estado + (v.planPendiente.isEmpty() ? "" : "+plan"), 1, Integer::sum);
        System.out.println("[BENCH] flota=" + estados);
        long pendientes = m.pedidos.values().stream().filter(p -> p.estado == PedidoSim.Estado.PENDIENTE).count();
        long planificados = m.pedidos.values().stream().filter(p -> p.estado == PedidoSim.Estado.PLANIFICADO).count();
        long enRuta = m.pedidos.values().stream().filter(p -> p.estado == PedidoSim.Estado.EN_RUTA).count();
        System.out.printf("[BENCH] pendientes=%d planificados=%d enRuta=%d%n", pendientes, planificados, enRuta);
    }

    private static final class Directo extends AbstractExecutorService {
        private boolean cerrado;
        @Override public void execute(Runnable c) { c.run(); }
        @Override public void shutdown() { cerrado = true; }
        @Override public List<Runnable> shutdownNow() { cerrado = true; return List.of(); }
        @Override public boolean isShutdown() { return cerrado; }
        @Override public boolean isTerminated() { return cerrado; }
        @Override public boolean awaitTermination(long t, TimeUnit u) { return true; }
    }
}
