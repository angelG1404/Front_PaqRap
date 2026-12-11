package com.paqrap.simulacion;

import com.paqrap.config.ScenarioDefaults;
import com.paqrap.model.Order;
import com.paqrap.planificador.AlgorithmSelector;
import com.paqrap.web.dto.EscenarioActivoDto;
import com.paqrap.web.dto.ParametrosCorridaDto;
import com.paqrap.web.ws.SnapshotPublisher;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.*;

/** Crea, consulta y detiene corridas: una por tipo de escenario, cada una con su motor y su topic. */
@Service
public class ScenarioRunner {

    private static final Logger log = LoggerFactory.getLogger(ScenarioRunner.class);
    private static final Set<String> TIPOS = Set.of(ScenarioConfig.DIARIO, ScenarioConfig.SIM_5D, ScenarioConfig.COLAPSO);

    @Autowired
    private SnapshotPublisher publisher;

    @Value("${paqrap.sim.tick-ms:1000}")
    private long tickMs;
    @Value("${paqrap.sim.factor.diario:1}")
    private double factorDiario;
    @Value("${paqrap.sim.factor.5d:160}")
    private double factor5d;
    @Value("${paqrap.sim.factor.colapso:500}")
    private double factorColapso;
    @Value("${paqrap.plan.intervalo-min.diario:1}")
    private double intervaloDiario;
    @Value("${paqrap.plan.intervalo-min.simulacion:5}")
    private double intervaloSimulacion;
    @Value("${paqrap.plan.limite-ms:1500}")
    private long limitePlanMs;
    @Value("${paqrap.plan.max-iteraciones:250}")
    private int maxIteraciones;
    @Value("${paqrap.plan.max-pedidos:300}")
    private int maxPedidosPorPlan;
    @Value("${paqrap.diario.auto-iniciar:true}")
    private boolean diarioAutomatico;
    @Value("${paqrap.diario.algoritmo:ALNS}")
    private String algoritmoDiario;

    private final Map<String, Corrida> activasPorTipo = new ConcurrentHashMap<>();
    private final Map<String, Corrida> porRunId = new ConcurrentHashMap<>();
    private final ScheduledExecutorService ticks = Executors.newScheduledThreadPool(3, hilo("paqrap-tick"));
    private final ExecutorService planificador = Executors.newFixedThreadPool(2, hilo("paqrap-plan"));

    @EventListener(ApplicationReadyEvent.class)
    public void iniciarDiarioAutomatico() {
        if (!diarioAutomatico) return;
        ParametrosCorridaDto params = new ParametrosCorridaDto();
        params.setAlgoritmo(algoritmoDiario);
        try {
            iniciarCorrida(ScenarioConfig.DIARIO, params, List.of(), List.of());
            log.info("Operación diaria iniciada automáticamente.");
        } catch (RuntimeException e) {
            log.warn("No se pudo iniciar la operación diaria automática: {}", e.getMessage());
        }
    }

    public synchronized Corrida iniciarCorrida(String tipo, ParametrosCorridaDto params, List<Order> pedidos, List<String> lineasBloqueos) {
        return iniciarCorrida(tipo, params, pedidos, lineasBloqueos, List.of());
    }

    public synchronized Corrida iniciarCorrida(String tipo, ParametrosCorridaDto params, List<Order> pedidos, List<String> lineasBloqueos,
                                               List<String> lineasMantenimiento) {
        return iniciarCorrida(tipo, params, pedidos, null, lineasBloqueos, lineasMantenimiento);
    }

    /**
     * @param mesPedidos mes del archivo ventasAAAAMM: los pedidos aparecen en su fecha real (día del registro en ese
     *                   mes) y se toman desde la fecha y hora de inicio. Si es null, el día 01 del archivo es la fecha
     *                   de inicio (formato anterior).
     */
    public synchronized Corrida iniciarCorrida(String tipo, ParametrosCorridaDto params, List<Order> pedidos, java.time.YearMonth mesPedidos,
                                               List<String> lineasBloqueos, List<String> lineasMantenimiento) {
        String clave = tipo == null ? "" : tipo.trim().toUpperCase();
        if (!TIPOS.contains(clave)) throw new IllegalArgumentException("Escenario desconocido: " + tipo + ". Usa DIARIO, 5D o COLAPSO.");
        Corrida existente = activasPorTipo.get(clave);
        if (existente != null && existente.getMotor().enCurso()) {
            throw new IllegalStateException("Ya hay una corrida activa para el escenario " + clave + ".");
        }
        boolean diario = ScenarioConfig.DIARIO.equals(clave);
        if (!diario && (pedidos == null || pedidos.isEmpty())) {
            throw new IllegalArgumentException("Sube un archivo de pedidos válido antes de iniciar la simulación.");
        }

        Map<String, Integer> flota = validarFlota(params.getFlota());
        double verde = umbral(params.getUmbralesSemaforo(), "verdeMinPct", ScenarioDefaults.VERDE_MIN_PCT);
        double ambar = umbral(params.getUmbralesSemaforo(), "ambarMinPct", ScenarioDefaults.AMBAR_MIN_PCT);
        if (ambar < 0 || verde > 100 || ambar >= verde) {
            throw new IllegalArgumentException("Umbrales de semáforo inválidos: se requiere 0 ≤ ámbar < verde ≤ 100.");
        }

        double factor = diario ? factorDiario : ScenarioConfig.SIM_5D.equals(clave) ? factor5d : factorColapso;
        ScenarioConfig config = new ScenarioConfig(clave, factor, diario ? intervaloDiario : intervaloSimulacion,
                limitePlanMs, maxIteraciones, maxPedidosPorPlan, verde, ambar);

        // En DIARIO el reloj es el real; en las simulaciones el día 01 del archivo es la fecha de inicio.
        LocalDateTime ahora = LocalDateTime.now();
        LocalDateTime inicio = diario ? ahora : fechaInicio(params.getFechaInicio());
        LocalDateTime base = inicio.toLocalDate().atStartOfDay();
        double inicioHoras = ChronoUnit.MILLIS.between(base, inicio) / 3_600_000.0;
        if (!diario && mesPedidos != null) {
            int total = pedidos.size();
            pedidos = com.paqrap.ingesta.ArchivoVentas.enLaCorrida(pedidos, mesPedidos, base, inicioHoras);
            if (pedidos.isEmpty()) {
                throw new IllegalArgumentException("El archivo de ventas de " + mesPedidos + " no tiene pedidos desde la fecha de inicio ("
                        + inicio.toLocalDate() + " " + inicio.toLocalTime() + "). Elige una fecha de inicio dentro de ese mes.");
            }
            log.info("Archivo de ventas {}: {} de {} pedidos desde el inicio de la corrida.", mesPedidos, pedidos.size(), total);
        }

        String runId = "run-" + clave.toLowerCase() + "-" + System.currentTimeMillis();
        List<BloqueoSim> bloqueos = new ArrayList<>();
        SimulationEngine motor = new SimulationEngine(config, AlgorithmSelector.seleccionar(params.getAlgoritmo(), maxIteraciones),
                planificador, base, inicioHoras, flota, pedidos, bloqueos, params.getConfiguracion());
        if (lineasBloqueos != null && !lineasBloqueos.isEmpty()) agregarBloqueos(motor, lineasBloqueos);
        int mantenimientos = 0;
        if (lineasMantenimiento != null && !lineasMantenimiento.isEmpty()) {
            mantenimientos = motor.programarMantenimientos(lineasMantenimiento.stream().map(MantenimientoSim::leer).toList());
        }

        Corrida corrida = new Corrida(runId, clave, motor, new SimulationClock(factor));
        corrida.setTarea(ticks.scheduleAtFixedRate(() -> ejecutarTick(corrida), 0, tickMs, TimeUnit.MILLISECONDS));
        activasPorTipo.put(clave, corrida);
        porRunId.put(runId, corrida);
        log.info("Corrida {} iniciada ({}, algoritmo {}, factor {}x, {} pedidos, {} bloqueos, {} mantenimientos).",
                runId, clave, motor.algoritmo.nombre(), factor, pedidos == null ? 0 : pedidos.size(),
                lineasBloqueos == null ? 0 : lineasBloqueos.size(), mantenimientos);
        return corrida;
    }

    private void ejecutarTick(Corrida corrida) {
        try {
            SimulationEngine motor = corrida.getMotor();
            motor.tick(corrida.getReloj().tomarDeltaHoras());
            if (!motor.enCurso()) corrida.marcarFin();
            publisher.publicar(corrida.getRunId(), SnapshotMapper.map(corrida));
            if (!motor.enCurso() && corrida.getTarea() != null) corrida.getTarea().cancel(false);
        } catch (Exception e) {
            // Una excepción no capturada cancelaría silenciosamente la tarea periódica.
            log.error("Error en el tick de {}: {}", corrida.getRunId(), e.getMessage(), e);
        }
    }

    /**
     * Cambia la velocidad de una simulación en curso. Solo se permiten las 5 velocidades de
     * {@link SimulationClock#VELOCIDADES_SIMULACION}; la operación diaria corre siempre en tiempo real.
     */
    public Corrida cambiarVelocidad(String runId, int factor) {
        Corrida corrida = porRunId.get(runId);
        if (corrida == null) return null;
        if (ScenarioConfig.DIARIO.equals(corrida.getEscenario())) {
            throw new IllegalStateException("La operación diaria corre en tiempo real; su velocidad no se modifica.");
        }
        if (!corrida.getMotor().enCurso()) throw new IllegalStateException("La simulación ya terminó.");
        if (!SimulationClock.VELOCIDADES_SIMULACION.contains(factor)) {
            throw new IllegalArgumentException("Velocidad no permitida: x" + factor + ". Usa " + SimulationClock.VELOCIDADES_SIMULACION + ".");
        }
        corrida.getReloj().cambiarVelocidad(factor);
        log.info("Corrida {}: velocidad cambiada a x{}.", runId, factor);
        publisher.publicar(runId, SnapshotMapper.map(corrida));
        return corrida;
    }

    public Corrida detener(String runId) {
        Corrida corrida = porRunId.get(runId);
        if (corrida == null) return null;
        corrida.getMotor().detener("Corrida detenida por el operador.");
        corrida.marcarFin();
        if (corrida.getTarea() != null) corrida.getTarea().cancel(false);
        publisher.publicar(runId, SnapshotMapper.map(corrida));
        return corrida;
    }

    public int agregarBloqueos(SimulationEngine motor, List<String> lineas) {
        List<BloqueoSim> nuevos = new ArrayList<>();
        // En la operación diaria el día del bloqueo es un día del mes en curso (01d01h10m = día 1 de este mes a las
        // 01:10), no un día contado desde que arrancó la operación; en las simulaciones, el día 01 es el de inicio.
        double desfase = motor.config.esDiario() ? motor.horaInicioDelMes(motor.mesActual()) : 0;
        for (String linea : lineas) {
            BloqueoSim b = BloqueoSim.desdeLinea(motor.siguienteIdBloqueo(), linea);
            b.roadblock.startTimeHours += desfase;
            b.roadblock.endTimeHours += desfase;
            nuevos.add(b);
        }
        return motor.agregarBloqueos(nuevos);
    }

    public List<EscenarioActivoDto> getActivos() {
        List<EscenarioActivoDto> lista = new ArrayList<>();
        for (Corrida c : activasPorTipo.values()) {
            if (c.getMotor().enCurso()) lista.add(new EscenarioActivoDto(c.getRunId(), c.getEscenario(), c.getEstado(), c.getTopic()));
        }
        lista.sort(Comparator.comparing(EscenarioActivoDto::getEscenario));
        return lista;
    }

    public Corrida getByRunId(String runId) {
        return porRunId.get(runId);
    }

    public Corrida getByType(String tipo) {
        return activasPorTipo.get(tipo.toUpperCase());
    }

    public Collection<Corrida> todas() {
        return porRunId.values();
    }

    private static Map<String, Integer> validarFlota(Map<String, Integer> flota) {
        if (flota == null || flota.isEmpty()) return ScenarioDefaults.FLOTA;
        Map<String, Integer> resultado = new LinkedHashMap<>();
        int total = 0;
        for (String tipo : List.of("auto", "moto", "bicicleta")) {
            int n = flota.getOrDefault(tipo, 0) == null ? 0 : flota.getOrDefault(tipo, 0);
            if (n < 0) throw new IllegalArgumentException("La cantidad de " + tipo + " no puede ser negativa.");
            resultado.put(tipo, n);
            total += n;
        }
        if (total == 0) throw new IllegalArgumentException("La flota debe tener al menos una unidad.");
        return resultado;
    }

    private static double umbral(Map<String, Double> umbrales, String clave, double defecto) {
        if (umbrales == null || umbrales.get(clave) == null) return defecto;
        return umbrales.get(clave);
    }

    static LocalDateTime fechaInicio(String texto) {
        if (texto == null || texto.isBlank()) return LocalDate.now().atStartOfDay();
        try {
            return (texto.length() == 10 ? LocalDate.parse(texto).atStartOfDay() : LocalDateTime.parse(texto)).truncatedTo(ChronoUnit.MINUTES);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("Fecha y hora de inicio inválidas.");
        }
    }

    private static ThreadFactory hilo(String prefijo) {
        return new ThreadFactory() {
            private int n;

            @Override
            public synchronized Thread newThread(Runnable r) {
                Thread t = new Thread(r, prefijo + "-" + (++n));
                t.setDaemon(true);
                return t;
            }
        };
    }

    @PreDestroy
    public void cerrar() {
        ticks.shutdownNow();
        planificador.shutdownNow();
    }
}
