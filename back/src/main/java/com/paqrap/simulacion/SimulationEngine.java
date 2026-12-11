package com.paqrap.simulacion;

import com.paqrap.config.ConfiguracionCorrida;
import com.paqrap.config.ScenarioDefaults;
import com.paqrap.model.HorarioComidas;
import com.paqrap.model.Location;
import com.paqrap.model.Order;
import com.paqrap.model.Roadblock;
import com.paqrap.model.VehicleType;
import com.paqrap.planificador.InstanciaPlanificacion;
import com.paqrap.planificador.PlanResultado;
import com.paqrap.planificador.PlanningAlgorithm;
import com.paqrap.planificador.VehiculoDisponible;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;

/**
 * Motor de una corrida (SimulationEngine de la arquitectura). En cada tick avanza el reloj, ingresa
 * pedidos, mueve las unidades por la grilla, aplica la última planificación, lanza la siguiente en
 * un hilo aparte y evalúa la condición de parada. Todo el estado vivo se protege con el candado del
 * propio motor; el algoritmo trabaja sobre una copia inmutable.
 * El tiempo se mide en horas desde el día 01 a las 00:00 de la corrida.
 */
public class SimulationEngine {

    private static final Logger log = LoggerFactory.getLogger(SimulationEngine.class);
    private static final double HORAS_ENTREGA = 1.0;
    private static final double HORIZONTE_BLOQUEOS_PLAN = 12.0;
    private static final int MAX_ENTREGADOS_EN_SNAPSHOT = 80;

    public static final String EN_CURSO = "EN_CURSO";
    public static final String FINALIZADO = "FINALIZADO";
    public static final String COLAPSADO = "COLAPSADO";
    public static final String DETENIDA = "DETENIDA";

    final ScenarioConfig config;
    final PlanningAlgorithm algoritmo;
    private final ExecutorService planificador;
    final LocalDateTime fechaBase;
    final double inicioHoras;
    double ahora;

    final List<AlmacenSim> almacenes = new ArrayList<>();
    final List<VehiculoSim> vehiculos = new ArrayList<>();
    final Map<String, PedidoSim> pedidos = new LinkedHashMap<>();
    final ArrayDeque<PedidoSim> entregadosRecientes = new ArrayDeque<>();
    /** Todas las averías de la corrida (activas y resueltas), de la más antigua a la más reciente. */
    final List<AveriaSim> averias = new ArrayList<>();
    private final List<Order> pedidosFuturos;
    private int siguienteFuturo;
    final List<BloqueoSim> bloqueos = new ArrayList<>();
    List<BloqueoSim> bloqueosVigentes = List.of();
    private String firmaBloqueos = "";
    final GridPathfinder rutas = new GridPathfinder();
    private int capacidadMaxima;
    /** Reglas de avería, ubicación/capacidad de almacenes y capacidad por tipo de unidad; modificable en caliente. */
    private ConfiguracionCorrida cfg;
    private Map<VehicleType, Integer> capacidades = Map.of();
    /** Velocidad (km/h) por tipo de unidad: parámetro de la corrida, modificable en caliente. */
    private Map<VehicleType, Double> velocidades = Map.of();

    private Future<?> planEnCurso;
    /** Identifica la planificación en curso; el resultado de una planificación cancelada o reemplazada se descarta. */
    private Object planToken;
    private List<String> vehiculosDelPlan = List.of();
    private double ultimaPlanificacion = Double.NEGATIVE_INFINITY;
    private boolean replanificarYa;
    PlanResultado ultimoPlan;
    int planificaciones;
    /** Hay un plan recién aplicado: al cerrar el tick (con ETAs al día) se evalúa si conviene un desvío por urgencia. */
    private boolean planRecienAplicado;
    /** Unidades desviadas por urgencia en la corrida. */
    int desvios;

    double costoTotal;
    double distanciaTotal;
    int entregados;
    int entregadosTarde;
    private int contadorPedidos;
    private int contadorBloqueos;
    private int contadorAverias;

    String estado = EN_CURSO;
    String causa;

    public SimulationEngine(ScenarioConfig config, PlanningAlgorithm algoritmo, ExecutorService planificador,
                            LocalDateTime fechaBase, double inicioHoras, Map<String, Integer> flota,
                            List<Order> pedidosArchivo, List<BloqueoSim> bloqueosIniciales) {
        this(config, algoritmo, planificador, fechaBase, inicioHoras, flota, pedidosArchivo, bloqueosIniciales, null);
    }

    public SimulationEngine(ScenarioConfig config, PlanningAlgorithm algoritmo, ExecutorService planificador,
                            LocalDateTime fechaBase, double inicioHoras, Map<String, Integer> flota,
                            List<Order> pedidosArchivo, List<BloqueoSim> bloqueosIniciales, ConfiguracionCorrida configuracion) {
        this.config = config;
        this.cfg = ConfiguracionCorrida.combinar(ConfiguracionCorrida.porDefecto(), configuracion);
        this.capacidades = capacidadesDe(cfg);
        this.velocidades = velocidadesDe(cfg);
        this.algoritmo = algoritmo;
        this.planificador = planificador;
        this.fechaBase = fechaBase;
        this.inicioHoras = inicioHoras;
        this.ahora = inicioHoras;

        for (ScenarioDefaults.AlmacenDef def : ScenarioDefaults.ALMACENES) almacenes.add(new AlmacenSim(cfg.almacen(def.id()), def.central()));
        crearFlota(flota == null || flota.isEmpty() ? ScenarioDefaults.FLOTA : flota);
        for (VehiculoSim v : vehiculos) v.comidas.considerarAlmorzadoAntesDe(inicioHoras);
        this.capacidadMaxima = capacidadMaximaActual();

        List<Order> futuros = new ArrayList<>(pedidosArchivo == null ? List.of() : pedidosArchivo);
        futuros.sort(Comparator.comparingDouble(Order::getPlacementTimeHours));
        this.pedidosFuturos = futuros;
        if (bloqueosIniciales != null) bloqueos.addAll(bloqueosIniciales);
        actualizarBloqueos();
    }

    private static Map<VehicleType, Integer> capacidadesDe(ConfiguracionCorrida c) {
        Map<VehicleType, Integer> mapa = new EnumMap<>(VehicleType.class);
        for (Map.Entry<String, VehicleType> e : ScenarioDefaults.TIPOS_FLOTA.entrySet()) mapa.put(e.getValue(), c.capacidadDe(e.getKey()));
        return Map.copyOf(mapa);
    }

    private static Map<VehicleType, Double> velocidadesDe(ConfiguracionCorrida c) {
        Map<VehicleType, Double> mapa = new EnumMap<>(VehicleType.class);
        for (Map.Entry<String, VehicleType> e : ScenarioDefaults.TIPOS_FLOTA.entrySet()) mapa.put(e.getValue(), c.velocidadDe(e.getKey()));
        return Map.copyOf(mapa);
    }

    double velocidadDe(VehicleType tipo) {
        return velocidades.getOrDefault(tipo, tipo.getSpeedKmH());
    }

    int capacidadDe(VehicleType tipo) {
        return capacidades.getOrDefault(tipo, tipo.getCapacity());
    }

    private int capacidadMaximaActual() {
        return vehiculos.stream().mapToInt(v -> capacidadDe(v.tipo)).max().orElse(capacidades.values().stream().mapToInt(Integer::intValue).max().orElse(1));
    }

    /**
     * Al inicio de cualquier escenario (fecha y hora de inicio) todas las unidades parten del almacén central
     * (TA = auto, TM = moto, TB = bicicleta). Luego cada una queda en el almacén al que regresa.
     */
    private void crearFlota(Map<String, Integer> flota) {
        String[][] tipos = {{"auto", "TA"}, {"moto", "TM"}, {"bicicleta", "TB"}};
        AlmacenSim central = central();
        for (String[] t : tipos) {
            int cantidad = Math.max(0, flota.getOrDefault(t[0], 0));
            VehicleType tipo = ScenarioDefaults.TIPOS_FLOTA.get(t[0]);
            for (int i = 0; i < cantidad; i++) {
                AlmacenSim base = central;
                // Hora preferida de almuerzo escalonada por unidad (TA01 desde la 2.ª hora del turno, TA02 desde la 3.ª…):
                // las unidades libres no almuerzan todas a la vez.
                vehiculos.add(new VehiculoSim(String.format("%s%02d", t[1], i + 1), tipo, base,
                        new HorarioComidas(vehiculos.size() % HorarioComidas.RANURAS)));
            }
        }
    }

    /** Unidades por tipo de la flota vigente (sin contar las dadas de baja que aún terminan su trabajo). */
    public synchronized Map<String, Integer> flotaActual() {
        Map<String, Integer> r = new LinkedHashMap<>();
        for (Map.Entry<String, VehicleType> e : List.of(Map.entry("auto", VehicleType.AUTO), Map.entry("moto", VehicleType.MOTO), Map.entry("bicicleta", VehicleType.BICI))) {
            r.put(e.getKey(), (int) vehiculos.stream().filter(v -> v.tipo == e.getValue() && !v.deBaja).count());
        }
        return r;
    }

    /**
     * Cambia en vivo la cantidad de unidades por tipo (operación diaria). Las nuevas aparecen libres en el almacén
     * central con el siguiente número (TA29, TA30…). Para reducir, se retiran primero las libres sin ruta asignada (las
     * de número más alto); si no alcanza, las demás quedan dadas de baja: terminan lo que llevan, no reciben rutas
     * nuevas y se retiran al quedar libres. Devuelve la flota resultante.
     */
    public synchronized Map<String, Integer> ajustarFlota(Map<String, Integer> objetivo) {
        if (!EN_CURSO.equals(estado)) throw new IllegalStateException("La corrida no está en curso.");
        String[][] tipos = {{"auto", "TA"}, {"moto", "TM"}, {"bicicleta", "TB"}};
        int total = 0;
        for (String[] t : tipos) {
            Integer n = objetivo.get(t[0]);
            if (n == null) n = flotaActual().get(t[0]);
            if (n < 0) throw new IllegalArgumentException("La cantidad de " + t[0] + " no puede ser negativa.");
            if (n > 999) throw new IllegalArgumentException("Como máximo 999 unidades de " + t[0] + ".");
            total += n;
        }
        if (total == 0) throw new IllegalArgumentException("La flota debe tener al menos una unidad.");
        for (String[] t : tipos) {
            if (!objetivo.containsKey(t[0])) continue;
            VehicleType tipo = ScenarioDefaults.TIPOS_FLOTA.get(t[0]);
            int deseado = objetivo.get(t[0]);
            List<VehiculoSim> activas = new ArrayList<>(vehiculos.stream().filter(v -> v.tipo == tipo && !v.deBaja).toList());
            if (deseado > activas.size()) {
                int faltan = deseado - activas.size();
                // Primero se reincorporan las dadas de baja que aún no se retiraron.
                for (VehiculoSim v : vehiculos) {
                    if (faltan == 0) break;
                    if (v.tipo == tipo && v.deBaja) { v.deBaja = false; faltan--; }
                }
                int numero = vehiculos.stream().filter(v -> v.tipo == tipo).mapToInt(v -> numeroDe(v.id)).max().orElse(0);
                AlmacenSim central = central();
                for (int i = 0; i < faltan; i++) {
                    HorarioComidas comidas = new HorarioComidas(vehiculos.size() % HorarioComidas.RANURAS);
                    comidas.considerarAlmorzadoAntesDe(ahora);
                    vehiculos.add(new VehiculoSim(String.format("%s%02d", t[1], ++numero), tipo, central, comidas));
                }
            } else if (deseado < activas.size()) {
                int sobran = activas.size() - deseado;
                activas.sort(Comparator.comparingInt((VehiculoSim v) -> numeroDe(v.id)).reversed());
                for (VehiculoSim v : activas) {
                    if (sobran == 0) break;
                    if (v.estado == VehiculoSim.Estado.LIBRE && v.planPendiente.isEmpty() && v.mantenimiento == null) {
                        vehiculos.remove(v);
                        sobran--;
                    }
                }
                for (VehiculoSim v : activas) {
                    if (sobran == 0) break;
                    if (!vehiculos.contains(v)) continue;
                    v.deBaja = true;
                    for (PedidoSim p : v.planPendiente) if (p.estado == PedidoSim.Estado.PLANIFICADO) p.liberar();
                    v.planPendiente.clear();
                    sobran--;
                }
            }
        }
        capacidadMaxima = capacidadMaximaActual();
        replanificarYa = true;
        return flotaActual();
    }

    private static int numeroDe(String id) {
        try {
            return Integer.parseInt(id.replaceAll("\\D", ""));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** Retira las unidades dadas de baja que ya quedaron libres (sin ruta ni mantenimiento). */
    private void retirarDadasDeBaja() {
        vehiculos.removeIf(v -> v.deBaja && v.estado == VehiculoSim.Estado.LIBRE && v.planPendiente.isEmpty()
                && v.mantenimiento == null && v.rescate == null);
    }

    // =====================================================================================
    // Ciclo del motor
    // =====================================================================================

    public synchronized void tick(double dtHoras) {
        if (!EN_CURSO.equals(estado)) return;
        double t0 = ahora;
        double t1 = ahora + Math.max(0, dtHoras);
        if (config.es5D()) t1 = Math.min(t1, inicioHoras + ScenarioDefaults.HORIZONTE_5D_HORAS);
        if (Math.floor(t0 / 24) < Math.floor(t1 / 24)) almacenes.forEach(AlmacenSim::recargar);
        ahora = t1;

        ingresarPedidos();
        actualizarBloqueos();
        // Los mantenimientos preventivos empiezan y terminan a las 00:00: si el tick cruza la medianoche, las unidades
        // avanzan hasta ella, se aplican los mantenimientos (retorno inmediato de las que estén en ruta) y siguen.
        double medianoche = Math.floor(t0 / 24) * 24 + 24;
        if (!mantenimientos.isEmpty() && medianoche > t0 + 1e-9 && medianoche < t1 - 1e-9) {
            for (VehiculoSim v : vehiculos) avanzar(v, t0, medianoche);
            ahora = medianoche;
            actualizarMantenimientos();
            ahora = t1;
            for (VehiculoSim v : vehiculos) avanzar(v, medianoche, t1);
        } else {
            for (VehiculoSim v : vehiculos) avanzar(v, t0, t1);
        }
        actualizarMantenimientos();
        retirarDadasDeBaja();
        asignarRescatesPendientes();
        // El plan se aplica apenas el algoritmo termina (desde su hilo, bajo el candado del motor). El tick lo espera un
        // momento SIN retener el candado, para que el snapshot de este tick ya muestre los pedidos despachados (antes se
        // veían "Pendiente" con unidades libres al lado) sin bloquear consultas ni registros mientras tanto.
        lanzarPlanificacionSiCorresponde();
        esperarPlanSinCandado();
        almorzarUnidadesLibres(); // después de aplicar el plan: una unidad que recibió ruta sale en vez de almorzar
        actualizarEtas();
        if (planRecienAplicado) {
            planRecienAplicado = false;
            desviarPorUrgencia();
        }
        evaluarParada();
    }

    private void ingresarPedidos() {
        double limite5D = inicioHoras + ScenarioDefaults.HORIZONTE_5D_HORAS;
        while (siguienteFuturo < pedidosFuturos.size()) {
            Order o = pedidosFuturos.get(siguienteFuturo);
            if (o.getPlacementTimeHours() > ahora) break;
            if (config.es5D() && o.getPlacementTimeHours() >= limite5D) break;
            siguienteFuturo++;
            agregarPedido(o, o.getDestination().getId());
        }
    }

    private List<PedidoSim> agregarPedido(Order o, String clienteId) {
        return agregarPedido(o, clienteId, o.getId());
    }

    /**
     * Entrega fraccionada: un pedido mayor que un lote se divide en lotes del tamaño de la unidad mediana (la moto,
     * {@link #tamanoLote()}) más un resto. Cada lote es un pedido para el planificador, así un pedido de 24 paquetes
     * puede salir en 3 motos a la vez, en un auto, o en cualquier combinación que cumpla el plazo. Los lotes que
     * viajan en la misma unidad se descargan juntos (una sola parada de 1 h).
     */
    private List<PedidoSim> agregarPedido(Order o, String clienteId, String origenId) {
        List<PedidoSim> partes = new ArrayList<>();
        int lote = tamanoLote();
        if (o.getQuantity() <= lote) {
            partes.add(new PedidoSim(o, clienteId, origenId, 1, 1));
        } else {
            int total = (o.getQuantity() + lote - 1) / lote;
            int restante = o.getQuantity(), k = 1;
            while (restante > 0) {
                int cantidad = Math.min(lote, restante);
                Order parte = new Order(o.getId() + "-" + k, o.getDestination(), cantidad,
                        o.getPlacementTimeHours(), o.getMaxDeliveryWindowHours());
                partes.add(new PedidoSim(parte, clienteId, origenId, k++, total));
                restante -= cantidad;
            }
        }
        for (PedidoSim p : partes) pedidos.put(p.id, p);
        return partes;
    }

    /**
     * Tamaño de lote al fraccionar: la mayor capacidad menor que la de la unidad más grande de la flota (con la flota
     * del enunciado, la moto: 8 paquetes). Si todas las unidades tienen la misma capacidad, esa capacidad.
     */
    int tamanoLote() {
        int lote = 0;
        for (VehiculoSim v : vehiculos) {
            int c = capacidadDe(v.tipo);
            if (c < capacidadMaxima && c > lote) lote = c;
        }
        return lote > 0 ? lote : capacidadMaxima;
    }

    private void actualizarBloqueos() {
        List<BloqueoSim> vigentes = new ArrayList<>();
        StringBuilder firma = new StringBuilder();
        for (BloqueoSim b : bloqueos) {
            if (b.vigente(ahora)) {
                vigentes.add(b);
                firma.append(b.id).append(';');
            }
        }
        if (firma.toString().equals(firmaBloqueos)) return;
        firmaBloqueos = firma.toString();
        bloqueosVigentes = List.copyOf(vigentes);
        List<int[]> nodos = new ArrayList<>();
        for (BloqueoSim b : vigentes) nodos.addAll(b.nodos);
        rutas.setBloqueados(nodos);
        // Re-ruteo en caliente: las unidades en movimiento rodean los tramos que se cerraron.
        for (VehiculoSim v : vehiculos) {
            if (v.estado == VehiculoSim.Estado.EN_RUTA || v.estado == VehiculoSim.Estado.REGRESANDO) {
                int[] destino = destinoTramo(v);
                if (destino != null) trazarCamino(v, destino[0], destino[1]);
            }
        }
        replanificarYa = true;
    }

    // =====================================================================================
    // Movimiento de unidades
    // =====================================================================================

    /**
     * Avanza una unidad de {@code t0} a {@code t1}. El almuerzo de la unidad ({@link HorarioComidas}: 1 h por turno, distinta para cada unidad) no
     * cuenta como tiempo de trabajo: la unidad no se mueve, la descarga en curso se pausa y nadie sale del almacén;
     * al terminar, cada una retoma lo que estaba haciendo. Las averías siguen su propio reloj.
     */
    private void avanzar(VehiculoSim v, double t0, double t1) {
        double t = t0;
        int guarda = 0;
        while (t < t1 - 1e-9 && guarda++ < 1000) {
            switch (v.estado) {
                case LIBRE:
                    // Ruta asignada durante la hora de almuerzo: sale del almacén cuando este termina.
                    if (v.planPendiente.isEmpty()) return;
                    double salida = v.comidas.finSiEnParada(t);
                    if (salida > t1 + 1e-9) return;
                    t = salida;
                    List<PedidoSim> asignados = new ArrayList<>(v.planPendiente);
                    v.planPendiente.clear();
                    despachar(v, asignados, t);
                    continue;
                case MANTENIMIENTO:
                    return;
                case AVERIADO:
                    if (v.remolqueEn >= 0 && v.remolqueEn <= t1) remolcarAlCentral(v);
                    if (v.averiaHasta <= t1) {
                        t = Math.max(t, v.averiaHasta);
                        terminarAveria(v, t);
                        continue;
                    }
                    return;
                case ATENDIENDO:
                    if (v.atendiendoHasta <= t1) {
                        t = Math.max(t, v.atendiendoHasta);
                        if (transbordando(v)) completarTransbordo(v, t);
                        else completarEntrega(v, t);
                        continue;
                    }
                    return;
                case EN_RUTA:
                case REGRESANDO:
                    double velocidad = velocidadDe(v.tipo);
                    // Solo se avanza en horas de trabajo: durante la hora de almuerzo no se recorre ni se consume la ruta.
                    double disponibles = v.comidas.horasDeTrabajo(t, t1) * velocidad;
                    double recorridos = mover(v, disponibles);
                    v.kmRecorridos += recorridos;
                    distanciaTotal += recorridos;
                    costoTotal += recorridos * v.tipo.getCostPerKm();
                    double llegada = v.comidas.sumarHorasDeTrabajo(t, recorridos / velocidad);
                    if (v.camino.isEmpty() && llegada <= t1 + 1e-9) {
                        t = llegada;
                        llegar(v, t);
                        continue;
                    }
                    return;
            }
        }
    }

    private double mover(VehiculoSim v, double kmDisponibles) {
        double usados = 0;
        while (!v.camino.isEmpty() && usados < kmDisponibles - 1e-12) {
            int[] siguiente = v.camino.peekFirst();
            double dx = siguiente[0] - v.x, dy = siguiente[1] - v.y;
            double d = Math.abs(dx) + Math.abs(dy);
            double paso = Math.min(d, kmDisponibles - usados);
            if (d > 0) {
                // Primero el eje X y luego el Y: el desplazamiento siempre es ortogonal.
                double px = Math.min(Math.abs(dx), paso);
                v.x += Math.signum(dx) * px;
                v.y += Math.signum(dy) * (paso - px);
            }
            usados += paso;
            if (paso >= d - 1e-9) {
                v.x = siguiente[0];
                v.y = siguiente[1];
                v.camino.pollFirst();
            }
        }
        return usados;
    }

    private void llegar(VehiculoSim v, double t) {
        if (v.estado == VehiculoSim.Estado.EN_RUTA) {
            if (v.rescate != null && v.rescate.estado == RescateSim.Estado.EN_CAMINO) {
                iniciarTransbordo(v, t);
                return;
            }
            PedidoSim p = v.paradaActual();
            if (p == null) {
                iniciarRegreso(v, almacenDeRegreso(v));
                return;
            }
            p.llegadaHoras = t;
            p.etaHoras = t;
            // Lotes del mismo punto que vienen a continuación: llegan con este y se descargan en la misma parada.
            for (int i = v.indiceParada + 1; i < v.paradas.size() && p.mismoPunto(v.paradas.get(i)); i++) {
                v.paradas.get(i).llegadaHoras = t;
                v.paradas.get(i).etaHoras = t;
            }
            v.estado = VehiculoSim.Estado.ATENDIENDO;
            // La descarga (1 h) se pausa si la alcanza una hora de almuerzo y se retoma al terminar.
            v.atendiendoHasta = v.comidas.sumarHorasDeTrabajo(t, HORAS_ENTREGA);
        } else if (v.estado == VehiculoSim.Estado.REGRESANDO) {
            AlmacenSim almacen = v.destinoAlmacen != null ? v.destinoAlmacen : almacenMasCercano(v.x, v.y);
            v.almacen = almacen;
            v.destinoAlmacen = null;
            // Si vuelve con carga (un desvío por urgencia), los paquetes quedan en el almacén y vuelven a su stock.
            if (v.carga > 0 && !almacen.central) almacen.stock = Math.min(almacen.capacidad, almacen.stock + v.carga);
            v.carga = 0;
            v.desvio = null;
            v.paradas = new ArrayList<>();
            v.indiceParada = 0;
            if (v.mantenimiento != null) {
                v.estado = VehiculoSim.Estado.MANTENIMIENTO;
                return;
            }
            // Si llega justo al empezar una hora de almuerzo, queda libre con su plan y sale al terminar la parada.
            if (!v.planPendiente.isEmpty() && !v.comidas.enParada(t)) {
                List<PedidoSim> plan = new ArrayList<>(v.planPendiente);
                v.planPendiente.clear();
                despachar(v, plan, t);
            } else {
                v.estado = VehiculoSim.Estado.LIBRE;
            }
        }
    }

    private void completarEntrega(VehiculoSim v, double t) {
        PedidoSim p = v.paradaActual();
        if (p != null) {
            entregar(v, p, t);
            v.indiceParada++;
            // Los demás lotes del mismo punto se descargaron en esta misma parada.
            while (p.mismoPunto(v.paradaActual())) {
                entregar(v, v.paradaActual(), t);
                v.indiceParada++;
            }
        } else {
            v.indiceParada++;
        }
        PedidoSim siguiente = v.paradaActual();
        if (siguiente != null) {
            v.estado = VehiculoSim.Estado.EN_RUTA;
            trazarCamino(v, siguiente.x, siguiente.y);
        } else {
            iniciarRegreso(v, almacenDeRegreso(v));
        }
    }

    private void entregar(VehiculoSim v, PedidoSim p, double t) {
        if (p.llegadaHoras < 0) p.llegadaHoras = t;
        p.estado = PedidoSim.Estado.ENTREGADO;
        p.entregadoHoras = t;
        v.carga = Math.max(0, v.carga - p.cantidad);
        entregados++;
        if (p.atrasado(t)) entregadosTarde++;
        entregadosRecientes.addFirst(p);
        while (entregadosRecientes.size() > MAX_ENTREGADOS_EN_SNAPSHOT) entregadosRecientes.removeLast();
    }

    private void iniciarRegreso(VehiculoSim v, AlmacenSim destino) {
        v.estado = VehiculoSim.Estado.REGRESANDO;
        v.destinoAlmacen = destino;
        trazarCamino(v, destino.x, destino.y);
    }

    /** Sale del almacén donde está con los pedidos indicados; si no hay stock, va a cargar al almacén con stock más cercano. */
    private void despachar(VehiculoSim v, List<PedidoSim> plan, double t) {
        int carga = plan.stream().mapToInt(p -> p.cantidad).sum();
        if (!v.almacen.retirar(carga)) {
            AlmacenSim conStock = almacenConStock(v.x, v.y, carga, a -> a == v.almacen ? -1 : a.stock - reservadoEn(a, v));
            for (PedidoSim p : plan) {
                p.estado = PedidoSim.Estado.PLANIFICADO;
                p.vehiculoId = v.id;
            }
            v.planPendiente.addAll(plan);
            iniciarRegreso(v, conStock);
            return;
        }
        v.paradas = new ArrayList<>(plan);
        v.indiceParada = 0;
        v.carga = carga;
        for (PedidoSim p : plan) {
            p.estado = PedidoSim.Estado.EN_RUTA;
            p.vehiculoId = v.id;
            p.almacenDespacho = v.almacen.id;
            p.despachoHoras = t;
        }
        v.estado = VehiculoSim.Estado.EN_RUTA;
        PedidoSim primero = plan.get(0);
        trazarCamino(v, primero.x, primero.y);
    }

    /**
     * Nodo desde el que se rutea una unidad: el que ocupa si está sobre uno; si va entre dos nodos, el siguiente,
     * salvo que ese acabe de cerrarse: entonces retrocede al nodo del que venía (nunca entra a un nodo bloqueado).
     */
    private int[] origenDeRuta(VehiculoSim v) {
        boolean enNodo = Math.abs(v.x - Math.rint(v.x)) < 1e-9 && Math.abs(v.y - Math.rint(v.y)) < 1e-9;
        if (v.camino.isEmpty() || enNodo) return new int[]{v.nodoX(), v.nodoY()};
        int[] siguiente = v.camino.peekFirst();
        if (!rutas.estaBloqueado(siguiente[0], siguiente[1])) return siguiente;
        double dx = siguiente[0] - v.x, dy = siguiente[1] - v.y;
        if (Math.abs(dx) > 1e-9) return new int[]{(int) (dx > 0 ? Math.floor(v.x) : Math.ceil(v.x)), (int) Math.rint(v.y)};
        return new int[]{(int) Math.rint(v.x), (int) (dy > 0 ? Math.floor(v.y) : Math.ceil(v.y))};
    }

    private void trazarCamino(VehiculoSim v, int x, int y) {
        int[] desde = origenDeRuta(v);
        List<int[]> nodos = rutas.camino(desde[0], desde[1], x, y);
        v.camino.clear();
        v.camino.addAll(nodos);
    }

    private int[] destinoTramo(VehiculoSim v) {
        if (v.estado == VehiculoSim.Estado.EN_RUTA) {
            if (v.rescate != null && v.rescate.estado == RescateSim.Estado.EN_CAMINO) return v.rescate.punto();
            PedidoSim p = v.paradaActual();
            return p == null ? null : new int[]{p.x, p.y};
        }
        if (v.estado == VehiculoSim.Estado.REGRESANDO && v.destinoAlmacen != null) {
            return new int[]{v.destinoAlmacen.x, v.destinoAlmacen.y};
        }
        return null;
    }

    AlmacenSim almacenMasCercano(double x, double y) {
        return almacenes.stream().min(Comparator.comparingInt(a -> a.distanciaManhattan(x, y))).orElseThrow();
    }

    /**
     * Almacén al que vuelve una unidad que terminó: el más cercano que pueda llenarla. Un intermedio cuenta solo si su
     * stock, descontando la capacidad de las unidades que ya van hacia él, alcanza para la capacidad de esta; el central
     * siempre alcanza. Así, cuando un intermedio se agota a mitad del día, las unidades dejan de volver a él para quedar
     * paradas sin poder cargar (y el planificador deja de contar con salidas desde ahí).
     */
    AlmacenSim almacenDeRegreso(VehiculoSim v) {
        int capacidad = capacidadDe(v.tipo);
        return almacenConStock(v.x, v.y, capacidad, a -> a.stock - reservadoEn(a, v));
    }

    /** Capacidad de las unidades (salvo {@code excepto}) que vuelven a {@code a}: es lo que van a retirar de su stock. */
    private int reservadoEn(AlmacenSim a, VehiculoSim excepto) {
        int r = 0;
        for (VehiculoSim o : vehiculos) {
            if (o != excepto && o.estado == VehiculoSim.Estado.REGRESANDO && o.destinoAlmacen == a) r += capacidadDe(o.tipo);
        }
        return r;
    }

    private AlmacenSim almacenConStock(double x, double y, int capacidad, java.util.function.ToIntFunction<AlmacenSim> libre) {
        return almacenes.stream()
                .filter(a -> a.central || libre.applyAsInt(a) >= capacidad)
                .min(Comparator.comparingInt(a -> a.distanciaManhattan(x, y)))
                .orElseGet(this::central);
    }

    private AlmacenSim central() {
        return almacenes.stream().filter(a -> a.central).findFirst().orElse(almacenes.get(0));
    }

    // =====================================================================================
    // Averías (tipo 1: 2 h; tipo 2: hasta el fin del turno siguiente; tipo 3: 48 h y vuelve en el turno 15:00)
    // =====================================================================================

    public synchronized Map<String, Object> registrarAveria(String vehiculoId, int tipo) {
        if (!EN_CURSO.equals(estado)) throw new IllegalStateException("La corrida no está en curso.");
        if (tipo < 1 || tipo > 3) throw new IllegalArgumentException("El tipo de avería debe ser 1, 2 o 3.");
        VehiculoSim v = vehiculos.stream().filter(u -> u.id.equalsIgnoreCase(vehiculoId)).findFirst()
                .orElseThrow(() -> new NoSuchElementException("No existe el vehículo " + vehiculoId + "."));
        if (v.estado == VehiculoSim.Estado.AVERIADO) {
            throw new IllegalStateException("El vehículo " + v.id + " ya tiene una avería activa.");
        }
        if (v.estado == VehiculoSim.Estado.MANTENIMIENTO) {
            throw new IllegalStateException("El vehículo " + v.id + " está en mantenimiento preventivo.");
        }

        int reasignados = 0;
        boolean estabaTransbordando = transbordando(v);
        // Si iba a rescatar los paquetes de otra unidad averiada, ese rescate vuelve a buscar unidad.
        if (v.rescate != null) devolverRescateALaCola(v.rescate);
        if (v.estado == VehiculoSim.Estado.ATENDIENDO && !estabaTransbordando) {
            // La entrega en curso ya llegó al cliente: se completa.
            completarEntregaPorAveria(v);
        }
        // Lo que ya iba a bordo no vuelve al almacén: otra unidad con espacio va a recogerlo y sigue con esos pedidos.
        List<PedidoSim> aBordo = new ArrayList<>();
        for (int i = v.indiceParada; i < v.paradas.size(); i++) {
            PedidoSim p = v.paradas.get(i);
            if (p.estado != PedidoSim.Estado.ENTREGADO) {
                aBordo.add(p);
                reasignados++;
            }
        }
        // Lo planificado que aún no cargó sigue en el almacén: vuelve a planificarse como antes.
        for (PedidoSim p : v.planPendiente) {
            p.liberar();
            reasignados++;
        }
        v.planPendiente.clear();
        v.paradas = new ArrayList<>();
        v.indiceParada = 0;
        v.camino.clear();
        v.carga = aBordo.stream().mapToInt(p -> p.cantidad).sum();
        v.destinoAlmacen = null;

        // Atributos de la avería: el operador solo elige la unidad y el tipo; el resto lo fija el motor.
        //  - ocurrencia = momento simulado actual; ubicación = la de la unidad en ese instante.
        //  - fin: tipo 1 = ocurrencia + 2 h; tipo 2 = fin del turno siguiente; tipo 3 = primer inicio de turno 15:00 tras 48 h.
        //  - remolque al central (tipos 2 y 3): ocurrencia + 4 h.
        ConfiguracionCorrida.AveriasCfg reglas = cfg.averias();
        double fin = switch (tipo) {
            case 1 -> ahora + reglas.tipo1().duracionHoras();
            case 2 -> finDelTurnoSiguiente(ahora, reglas.tipo2().turnosEspera());
            default -> inicioTurnoTardeTras(ahora + reglas.tipo3().horasMinimas(), reglas.tipo3().horaRetorno());
        };
        double horasRemolque = switch (tipo) {
            case 2 -> reglas.tipo2().horasRemolque();
            case 3 -> reglas.tipo3().horasRemolque();
            default -> -1;
        };
        // Sin remolque si no lo requiere el tipo o si la unidad vuelve al servicio antes de que corresponda.
        double remolque = horasRemolque < 0 || ahora + horasRemolque >= fin ? -1 : ahora + horasRemolque;
        AveriaSim averia = new AveriaSim(String.format("AV-%04d", ++contadorAverias), v.id, tipo, ahora, fin, remolque,
                v.nodoX(), v.nodoY(), reasignados);
        averias.add(averia);

        v.estado = VehiculoSim.Estado.AVERIADO;
        v.averia = averia;
        v.averiaTipo = tipo;
        v.averiaDesde = ahora;
        v.averiaHasta = fin;
        v.remolqueEn = remolque;
        replanificarYa = true;

        if (!aBordo.isEmpty()) {
            RescateSim rescate = new RescateSim(String.format("RES-%04d", ++contadorRescates), v, averia, aBordo);
            for (PedidoSim p : aBordo) {
                p.estado = PedidoSim.Estado.EN_RUTA;
                p.vehiculoId = v.id;
                p.etaHoras = null;
                p.rescate = rescate;
            }
            rescates.add(rescate);
            averia.rescates.add(rescate);
        }
        // También reasigna el rescate que llevaba esta unidad si era rescatadora.
        asignarRescatesPendientes();
        actualizarEtas();

        Map<String, Object> r = SnapshotMapper.averia(this, averia);
        r.put("remolqueAlCentral", remolque >= 0);
        r.put("paquetesARescatar", aBordo.stream().mapToInt(p -> p.cantidad).sum());
        // Claves del contrato anterior (la respuesta sigue siendo compatible).
        r.put("desde", SimTime.formato(averia.ocurrenciaHoras));
        r.put("hasta", SimTime.formato(averia.finHoras));
        r.put("hastaIso", SimTime.iso(fechaBase, averia.finHoras));
        return r;
    }

    private void completarEntregaPorAveria(VehiculoSim v) {
        PedidoSim p = v.paradaActual();
        if (p == null) return;
        // La descarga ya empezó: se da por entregado el lote en curso y los demás lotes de ese mismo punto.
        do {
            PedidoSim actual = v.paradaActual();
            actual.estado = PedidoSim.Estado.ENTREGADO;
            actual.entregadoHoras = ahora;
            if (actual.llegadaHoras < 0) actual.llegadaHoras = p.llegadaHoras;
            v.carga = Math.max(0, v.carga - actual.cantidad);
            entregados++;
            if (actual.atrasado(actual.llegadaHoras)) entregadosTarde++;
            entregadosRecientes.addFirst(actual);
            v.indiceParada++;
        } while (p.mismoPunto(v.paradaActual()));
    }

    private void remolcarAlCentral(VehiculoSim v) {
        AlmacenSim central = central();
        // Si nadie alcanzó a recoger los paquetes, viajan con la grúa al central y se vuelven a despachar desde ahí.
        for (RescateSim r : rescatesActivosDe(v)) {
            cancelarRescate(r, "La unidad averiada se remolcó al almacén central antes del rescate; sus pedidos se despachan desde ahí.");
            for (PedidoSim p : r.pedidos) p.liberar();
            replanificarYa = true;
        }
        v.carga = 0;
        v.x = central.x;
        v.y = central.y;
        v.almacen = central;
        v.remolqueEn = -1;
        if (v.averia != null) {
            v.averia.x = central.x;
            v.averia.y = central.y;
            v.averia.remolcada = true;
        }
    }

    private void terminarAveria(VehiculoSim v, double t) {
        if (v.averia != null) {
            v.averia.estado = AveriaSim.Estado.RESUELTA;
            v.averia.resueltaHoras = t;
            v.averia = null;
        }
        v.averiaTipo = 0;
        v.remolqueEn = -1;
        replanificarYa = true;
        // Reparada antes de que la rescataran: sigue ella misma con los paquetes que aún lleva.
        List<PedidoSim> propios = new ArrayList<>();
        for (RescateSim r : rescatesActivosDe(v)) {
            cancelarRescate(r, "La unidad se reparó antes del rescate y continuó con sus pedidos.");
            propios.addAll(r.pedidos);
        }
        if (!propios.isEmpty()) {
            propios.sort(Comparator.comparingDouble(p -> p.deadlineHoras));
            for (PedidoSim p : propios) {
                p.rescate = null;
                p.vehiculoId = v.id;
            }
            v.paradas = propios;
            v.indiceParada = 0;
            v.carga = propios.stream().mapToInt(p -> p.cantidad).sum();
            v.estado = VehiculoSim.Estado.EN_RUTA;
            trazarCamino(v, propios.get(0).x, propios.get(0).y);
            return;
        }
        AlmacenSim aqui =almacenes.stream().filter(a -> a.x == v.x && a.y == v.y).findFirst().orElse(null);
        if (aqui != null) {
            v.almacen = aqui;
            v.estado = VehiculoSim.Estado.LIBRE;
        } else {
            iniciarRegreso(v, almacenDeRegreso(v));
        }
        replanificarYa = true;
    }

    // =====================================================================================
    // Rescate de los paquetes de una unidad averiada
    // =====================================================================================

    /** Tiempo para pasar los paquetes de la unidad averiada a la rescatadora (se pausa en el almuerzo). */
    static final double HORAS_TRANSBORDO = 0.25;
    /** Todos los rescates de la corrida, en el orden en que se crearon. */
    final List<RescateSim> rescates = new ArrayList<>();
    private int contadorRescates;

    boolean transbordando(VehiculoSim v) {
        return v.estado == VehiculoSim.Estado.ATENDIENDO && v.rescate != null && v.rescate.estado == RescateSim.Estado.TRANSBORDANDO;
    }

    List<RescateSim> rescatesActivosDe(VehiculoSim averiado) {
        List<RescateSim> lista = new ArrayList<>();
        for (RescateSim r : rescates) if (r.averiado == averiado && r.activo()) lista.add(r);
        return lista;
    }

    /**
     * Busca unidad para cada rescate sin asignar. Puede rescatar una unidad que no esté averiada ni haciendo otro rescate
     * y que tenga espacio libre: libre o regresando (sin ruta pendiente de cargar en el almacén) o en ruta (lleva su carga
     * y luego sigue con sus pedidos). Se elige la que llega antes. Si ninguna tiene espacio para todos los paquetes, se
     * reparten entre varias, empezando por los pedidos que vencen primero. Lo que no quepa se reintenta en el siguiente tick.
     */
    void asignarRescatesPendientes() {
        for (RescateSim r : List.copyOf(rescates)) {
            if (r.estado != RescateSim.Estado.SIN_UNIDAD) continue;
            VehiculoSim unica = mejorRescatador(r, r.cantidad());
            if (unica != null) {
                asignarRescate(r, unica);
                continue;
            }
            // Nadie lleva todo: se reparte entre las unidades con espacio.
            r.pedidos.sort(Comparator.comparingDouble(p -> p.deadlineHoras));
            int menor = r.pedidos.stream().mapToInt(p -> p.cantidad).min().orElse(0);
            VehiculoSim parcial;
            while (!r.pedidos.isEmpty() && (parcial = mejorRescatador(r, menor)) != null) {
                int espacio = espacioLibre(parcial);
                List<PedidoSim> parte = new ArrayList<>();
                for (PedidoSim p : r.pedidos) {
                    if (p.cantidad <= espacio) {
                        parte.add(p);
                        espacio -= p.cantidad;
                    }
                }
                if (parte.isEmpty()) break;
                if (parte.size() == r.pedidos.size()) {
                    asignarRescate(r, parcial);
                    break;
                }
                r.pedidos.removeAll(parte);
                RescateSim nuevo = new RescateSim(String.format("RES-%04d", ++contadorRescates), r.averiado, r.averia, parte);
                for (PedidoSim p : parte) p.rescate = nuevo;
                rescates.add(nuevo);
                r.averia.rescates.add(nuevo);
                asignarRescate(nuevo, parcial);
                menor = r.pedidos.stream().mapToInt(p -> p.cantidad).min().orElse(0);
            }
        }
    }

    private int espacioLibre(VehiculoSim v) {
        return capacidadDe(v.tipo) - v.carga;
    }

    /** Unidad con al menos {@code espacio} libre que llega antes al lugar de la avería; null si no hay. */
    private VehiculoSim mejorRescatador(RescateSim r, int espacio) {
        int[] punto = r.punto();
        VehiculoSim mejor = null;
        double mejorHoras = Double.MAX_VALUE;
        for (VehiculoSim c : vehiculos) {
            if (c == r.averiado || c.rescate != null || c.deBaja || espacioLibre(c) < espacio) continue;
            boolean apta = switch (c.estado) {
                case LIBRE, REGRESANDO -> c.planPendiente.isEmpty() && c.mantenimiento == null;
                case EN_RUTA -> true;
                default -> false;
            };
            if (!apta) continue;
            int[] desde = origenDeRuta(c);
            // Hora de llegada al lugar de la avería, con el viaje detenido durante su almuerzo.
            double horas = c.comidas.sumarHorasDeTrabajo(ahora,
                    rutas.distancia(desde[0], desde[1], punto[0], punto[1]) / velocidadDe(c.tipo));
            if (horas < mejorHoras) {
                mejorHoras = horas;
                mejor = c;
            }
        }
        return mejor;
    }

    private void asignarRescate(RescateSim r, VehiculoSim c) {
        r.rescatador = c;
        r.estado = RescateSim.Estado.EN_CAMINO;
        r.asignadoHoras = ahora;
        c.rescate = r;
        for (PedidoSim p : r.pedidos) p.vehiculoId = c.id;
        if (c.estado != VehiculoSim.Estado.EN_RUTA) {
            // Libre o regresando: sale (o se desvía) hacia la unidad averiada.
            c.estado = VehiculoSim.Estado.EN_RUTA;
            c.destinoAlmacen = null;
            c.paradas = new ArrayList<>();
            c.indiceParada = 0;
        }
        int[] punto = r.punto();
        trazarCamino(c, punto[0], punto[1]);
        log.info("Rescate {}: {} va por {} paquetes de {} en ({}, {}).", r.id, c.id, r.cantidad(), r.averiado.id, punto[0], punto[1]);
    }

    private void iniciarTransbordo(VehiculoSim v, double t) {
        v.rescate.estado = RescateSim.Estado.TRANSBORDANDO;
        v.estado = VehiculoSim.Estado.ATENDIENDO;
        v.atendiendoHasta = v.comidas.sumarHorasDeTrabajo(t, HORAS_TRANSBORDO);
    }

    /** Paquetes a bordo: la rescatadora sigue con sus pedidos y los rescatados, primero los que vencen antes. */
    private void completarTransbordo(VehiculoSim v, double t) {
        RescateSim r = v.rescate;
        List<PedidoSim> ruta = paradasTrasRescate(v);
        r.estado = RescateSim.Estado.RECOGIDO;
        r.recogidoHoras = t;
        r.averiado.carga = Math.max(0, r.averiado.carga - r.cantidad());
        v.carga += r.cantidad();
        for (PedidoSim p : r.pedidos) {
            p.rescate = null;
            p.vehiculoId = v.id;
        }
        v.rescate = null;
        v.paradas = ruta;
        v.indiceParada = 0;
        if (ruta.isEmpty()) {
            iniciarRegreso(v, almacenDeRegreso(v));
        } else {
            v.estado = VehiculoSim.Estado.EN_RUTA;
            trazarCamino(v, ruta.get(0).x, ruta.get(0).y);
        }
    }

    /** Paradas que hará la rescatadora tras el transbordo: las suyas que faltan más las rescatadas, por plazo. */
    List<PedidoSim> paradasTrasRescate(VehiculoSim v) {
        List<PedidoSim> lista = new ArrayList<>();
        for (int i = v.indiceParada; i < v.paradas.size(); i++) {
            PedidoSim p = v.paradas.get(i);
            if (p.estado != PedidoSim.Estado.ENTREGADO) lista.add(p);
        }
        if (v.rescate != null) lista.addAll(v.rescate.pedidos);
        lista.sort(Comparator.comparingDouble(p -> p.deadlineHoras));
        return lista;
    }

    /** La rescatadora se averió: su rescate vuelve a la cola y otra unidad irá por esos paquetes. */
    private void devolverRescateALaCola(RescateSim r) {
        VehiculoSim c = r.rescatador;
        if (c != null) c.rescate = null;
        r.rescatador = null;
        r.estado = RescateSim.Estado.SIN_UNIDAD;
        for (PedidoSim p : r.pedidos) {
            p.vehiculoId = r.averiado.id;
            p.etaHoras = null;
        }
    }

    /** Cancela un rescate (remolque o reparación de la averiada); la rescatadora retoma lo suyo. */
    private void cancelarRescate(RescateSim r, String motivo) {
        VehiculoSim c = r.rescatador;
        r.estado = RescateSim.Estado.CANCELADO;
        r.motivoCancelacion = motivo;
        r.rescatador = null;
        if (c == null) return;
        c.rescate = null;
        PedidoSim siguiente = c.paradaActual();
        if (siguiente != null) {
            c.estado = VehiculoSim.Estado.EN_RUTA;
            trazarCamino(c, siguiente.x, siguiente.y);
        } else {
            iniciarRegreso(c, almacenDeRegreso(c));
        }
    }

    /** Turnos de 8 h que cambian a las 07:00, 15:00 y 23:00. */
    /** Fin del {@code n}-ésimo turno siguiente al de {@code t} (n = 1: el turno que sigue al actual). */
    static double finDelTurnoSiguiente(double t, int n) {
        return finDelTurnoSiguiente(t) + 8.0 * (Math.max(1, n) - 1);
    }

    static double finDelTurnoSiguiente(double t) {
        double dia = Math.floor(t / 24) * 24;
        double h = t - dia;
        double finActual = h < 7 ? dia + 7 : h < 15 ? dia + 15 : h < 23 ? dia + 23 : dia + 31;
        return finActual + 8;
    }

    /** Primer instante, desde {@code t}, en que inicia un turno a la hora {@code hora} (7, 15 o 23). */
    static double inicioTurnoTardeTras(double t, int hora) {
        double candidato = Math.floor(t / 24) * 24 + hora;
        return candidato < t ? candidato + 24 : candidato;
    }

    static double inicioTurnoTardeTras(double t) {
        double candidato = Math.floor(t / 24) * 24 + 15;
        return candidato < t ? candidato + 24 : candidato;
    }

    // =====================================================================================
    // Planificación por lotes (el algoritmo corre en otro hilo sobre una copia inmutable)
    // =====================================================================================

    private void lanzarPlanificacionSiCorresponde() {
        if (planToken != null) return;
        // También se replanifica lo PLANIFICADO que aún no salió (espera a una unidad que regresa o a que termine una
        // comida): si mientras tanto se libera una unidad que llega antes, el pedido pasa a ella. Antes solo se
        // replanificaba al entrar un pedido nuevo, y un pedido podía esperar horas a una unidad lejana con otras libres.
        boolean hayPorSalir = pedidos.values().stream()
                .anyMatch(p -> p.estado == PedidoSim.Estado.PENDIENTE || p.estado == PedidoSim.Estado.PLANIFICADO);
        if (!hayPorSalir) return;
        if (!replanificarYa && (ahora - ultimaPlanificacion) * 60 < config.intervaloPlanMin()) return;

        // Cada unidad lleva una copia de su horario de almuerzo: el planificador sabe si ya almorzó en este turno y, si
        // no, que se detendrá una hora (a más tardar a su hora límite, escalonada por unidad) y lo descuenta de sus llegadas.
        List<VehiculoDisponible> disponibles = new ArrayList<>();
        // Stock de cada intermedio que aún no está comprometido con una salida de esta instancia: una unidad cuenta con
        // salir de un intermedio solo si queda stock para llenarla; si no, sale desde el almacén con stock más cercano.
        Map<AlmacenSim, Integer> stockLibre = new HashMap<>();
        for (AlmacenSim a : almacenes) stockLibre.put(a, a.central ? Integer.MAX_VALUE : a.stock);
        for (VehiculoSim v : vehiculos) {
            if (v.mantenimiento != null || v.deBaja) continue; // en mantenimiento, volviendo a él o dada de baja: no se programa
            double hasta = proximoMantenimiento(v.id);
            if (v.estado == VehiculoSim.Estado.LIBRE) {
                disponibles.add(disponibleDesde(v, v.almacen, v.comidas.finSiEnParada(ahora), hasta, stockLibre));
            } else if (v.estado == VehiculoSim.Estado.REGRESANDO && v.destinoAlmacen != null) {
                double llegada = v.comidas.sumarHorasDeTrabajo(ahora, v.kmRestantesTramo() / velocidadDe(v.tipo));
                AlmacenSim a = v.destinoAlmacen;
                disponibles.add(disponibleDesde(v, a, llegada, hasta, stockLibre));
            } else {
                // Repartiendo: también puede recibir su próxima ruta, desde el almacén al que volverá y a la hora en que
                // quedará libre. Así el planificador puede preferir un auto que se libera en 20 min a comprometer
                // ahora una bicicleta en un viaje de 4 h (y la bicicleta queda para un pedido cercano).
                Liberacion l = liberacion(v);
                if (l != null) disponibles.add(disponibleDesde(v, l.almacen(), l.horas(), hasta, stockLibre));
            }
        }
        if (disponibles.isEmpty()) return;

        // Se replanifica lo pendiente y lo planificado que aún no salió (lo que va en ruta no se toca).
        List<PedidoSim> candidatos = pedidos.values().stream()
                .filter(p -> p.estado == PedidoSim.Estado.PENDIENTE || p.estado == PedidoSim.Estado.PLANIFICADO)
                .sorted(Comparator.comparingDouble(p -> p.deadlineHoras))
                .limit(config.maxPedidosPorPlan())
                .toList();
        List<Roadblock> bloqueosPlan = bloqueos.stream()
                .filter(b -> b.finHoras() > ahora && b.inicioHoras() < ahora + HORIZONTE_BLOQUEOS_PLAN)
                .map(b -> b.roadblock).toList();

        InstanciaPlanificacion instancia = new InstanciaPlanificacion(ahora, disponibles,
                candidatos.stream().map(p -> p.order).toList(), bloqueosPlan, capacidades, velocidades);
        vehiculosDelPlan = disponibles.stream().map(VehiculoDisponible::id).toList();
        ultimaPlanificacion = ahora;
        replanificarYa = false;
        long limite = config.limitePlanMs();
        Object token = new Object();
        planToken = token;
        Future<?> tarea = planificador.submit(() -> ejecutarPlan(token, instancia, limite));
        // Con un ejecutor directo (pruebas) el plan ya se aplicó dentro de submit.
        if (planToken == token) planEnCurso = tarea;
    }

    /** Almacén y hora en que una unidad que está repartiendo queda libre. */
    record Liberacion(AlmacenSim almacen, double horas) {
    }

    /**
     * Cuándo y dónde queda libre una unidad en ruta o descargando: termina sus paradas (viaje y 1 h de descarga por
     * punto, con su almuerzo) y vuelve al almacén más cercano a la última, como hace el motor. Null si no aplica
     * (rescate o transbordo en curso, o sin paradas por delante).
     */
    Liberacion liberacion(VehiculoSim v) {
        if (v.rescate != null) return null;
        double velocidad = velocidadDe(v.tipo);
        double t;
        int[] previo;
        int inicio;
        if (v.estado == VehiculoSim.Estado.EN_RUTA) {
            if (v.paradaActual() == null) return null;
            t = v.comidas.sumarHorasDeTrabajo(ahora, v.kmRestantesTramo() / velocidad);
            previo = null;
            inicio = v.indiceParada;
        } else if (v.estado == VehiculoSim.Estado.ATENDIENDO) {
            PedidoSim actual = v.paradaActual();
            if (actual == null) return null;
            t = v.atendiendoHasta;
            previo = new int[]{actual.x, actual.y};
            inicio = v.indiceParada + 1;
            while (inicio < v.paradas.size() && actual.mismoPunto(v.paradas.get(inicio))) inicio++; // se descargan con el actual
        } else {
            return null;
        }
        PedidoSim anterior = null;
        for (int i = inicio; i < v.paradas.size(); i++) {
            PedidoSim p = v.paradas.get(i);
            if (p.mismoPunto(anterior)) continue;
            if (previo != null) t = v.comidas.sumarHorasDeTrabajo(t, rutas.distancia(previo[0], previo[1], p.x, p.y) / velocidad);
            t = v.comidas.sumarHorasDeTrabajo(t, HORAS_ENTREGA);
            previo = new int[]{p.x, p.y};
            anterior = p;
        }
        if (previo == null) return null;
        AlmacenSim almacen = almacenMasCercano(previo[0], previo[1]);
        t = v.comidas.sumarHorasDeTrabajo(t, rutas.distancia(previo[0], previo[1], almacen.x, almacen.y) / velocidad);
        return new Liberacion(almacen, t);
    }

    /**
     * Unidad disponible para el planificador desde el almacén {@code a} a la hora {@code desde}. Si {@code a} es un
     * intermedio sin stock libre para llenarla, sale del almacén con stock más cercano, tras el viaje hasta él (es lo
     * que hará: {@link #despachar} la manda a cargar si no puede retirar). Descuenta su capacidad del stock libre.
     */
    private VehiculoDisponible disponibleDesde(VehiculoSim v, AlmacenSim a, double desde, double hasta, Map<AlmacenSim, Integer> stockLibre) {
        int capacidad = capacidadDe(v.tipo);
        AlmacenSim origen = a;
        double t = desde;
        if (!a.central && stockLibre.get(a) < capacidad) {
            origen = almacenConStock(a.x, a.y, capacidad, stockLibre::get);
            t = v.comidas.sumarHorasDeTrabajo(desde, rutas.distancia(a.x, a.y, origen.x, origen.y) / velocidadDe(v.tipo));
        }
        if (!origen.central) stockLibre.merge(origen, -capacidad, Integer::sum);
        return new VehiculoDisponible(v.id, v.tipo, origen.id, origen.x, origen.y, t, hasta, v.comidas.copia());
    }

    /** Tiempo real máximo (ms) que el tick espera al plan recién lanzado; si tarda más, se aplica al terminar. */
    static final long ESPERA_PLAN_MS = 400;

    private void esperarPlanSinCandado() {
        long limite = System.nanoTime() + ESPERA_PLAN_MS * 1_000_000;
        try {
            while (planToken != null) {
                long resta = (limite - System.nanoTime()) / 1_000_000;
                if (resta <= 0) return;
                wait(resta); // libera el candado del motor mientras espera
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Corre en el hilo del planificador: calcula el plan sin el candado y lo aplica apenas termina. */
    private void ejecutarPlan(Object token, InstanciaPlanificacion instancia, long limite) {
        PlanResultado resultado = null;
        Throwable error = null;
        try {
            resultado = algoritmo.planificar(instancia, limite);
        } catch (Throwable e) {
            error = e;
        }
        synchronized (this) {
            if (planToken != token) return; // cancelada (fin de la corrida) o reemplazada
            planToken = null;
            planEnCurso = null;
            try {
                if (error != null) log.warn("La planificación falló: {}", error.getMessage(), error);
                else if (EN_CURSO.equals(estado)) aplicarPlan(resultado);
            } finally {
                notifyAll(); // despierta al tick que espera el plan
            }
        }
    }

    private void aplicarPlan(PlanResultado resultado) {
        ultimoPlan = resultado;
        planificaciones++;
        planRecienAplicado = true;

        for (String vehiculoId : vehiculosDelPlan) {
            VehiculoSim v = buscarVehiculo(vehiculoId);
            if (v == null || v.mantenimiento != null || v.rescate != null || v.deBaja) continue;
            boolean repartiendo = v.estado == VehiculoSim.Estado.EN_RUTA || v.estado == VehiculoSim.Estado.ATENDIENDO;
            if (v.estado != VehiculoSim.Estado.LIBRE && v.estado != VehiculoSim.Estado.REGRESANDO && !repartiendo) continue;

            List<PedidoSim> nuevos = new ArrayList<>();
            int carga = 0;
            for (Order o : resultado.rutas().getOrDefault(vehiculoId, List.of())) {
                PedidoSim p = pedidos.get(o.getId());
                if (p == null || (p.estado != PedidoSim.Estado.PENDIENTE && p.estado != PedidoSim.Estado.PLANIFICADO)) continue;
                // La capacidad se valida con el tipo real de la unidad (ATS puede proponer otro tipo).
                if (carga + p.cantidad > capacidadDe(v.tipo)) continue;
                if (p.estado == PedidoSim.Estado.PLANIFICADO && p.vehiculoId != null && !p.vehiculoId.equals(vehiculoId)) {
                    VehiculoSim anterior = buscarVehiculo(p.vehiculoId);
                    if (anterior != null) anterior.planPendiente.remove(p);
                }
                carga += p.cantidad;
                nuevos.add(p);
            }
            for (PedidoSim p : v.planPendiente) {
                if (!nuevos.contains(p) && vehiculoId.equals(p.vehiculoId) && p.estado == PedidoSim.Estado.PLANIFICADO) p.liberar();
            }
            v.planPendiente.clear();
            if (nuevos.isEmpty()) continue;

            // Prioridad del negocio: atender al cliente lo antes posible. Una unidad libre sale apenas recibe pedidos,
            // sin esperar a llenarse; el planificador ya agrupa en un viaje los pedidos que no conviene repartir.
            // Si empezó a almorzar en el almacén mientras se calculaba este plan (el planificador la creía libre), deja
            // el almuerzo para después y sale ya: almorzará en otro momento libre o, a más tardar, a su hora límite.
            if (v.estado == VehiculoSim.Estado.LIBRE) v.comidas.cancelarAlmuerzoIniciadoDesde(ahora, ultimaPlanificacion);
            if (v.estado == VehiculoSim.Estado.LIBRE && !v.comidas.enParada(ahora)) {
                despachar(v, nuevos, ahora);
            } else {
                // Regresando, o libre en plena hora de almuerzo: sale con estos pedidos al llegar o al terminar la parada.
                for (PedidoSim p : nuevos) {
                    p.estado = PedidoSim.Estado.PLANIFICADO;
                    p.vehiculoId = vehiculoId;
                }
                v.planPendiente.addAll(nuevos);
            }
        }
    }

    // =====================================================================================
    // Replanificación por urgencia: desvío de unidades en ruta
    // =====================================================================================

    /** Solo se desvía por lotes cuyo plazo vence dentro de estas horas (los urgentes). */
    static final double HORIZONTE_URGENCIA_HORAS = 8.0;
    /** Una unidad se desvía solo si a cada lote que lleva le quedan al menos estas horas de plazo (puede esperar). */
    static final double HOLGURA_CARGA_DESVIO_HORAS = 12.0;

    /**
     * Si el plan recién aplicado deja lotes urgentes sin llegar a tiempo (sin unidad, o con una llegada estimada
     * posterior a su plazo), desvía unidades que van en ruta con carga que puede esperar: dejan su ruta, vuelven al
     * almacén desde el que llegan antes a un lote urgente, dejan ahí su carga (vuelve a la cola de pendientes, y al
     * stock si es un intermedio) y quedan disponibles para salir con los urgentes. Se desvían, de la que llega antes a
     * la que llega después, solo las que llegarían a tiempo y hasta cubrir los paquetes urgentes en riesgo; luego se
     * replanifica de inmediato. No se desvía una unidad que está descargando, rescatando o yendo a mantenimiento.
     */
    private void desviarPorUrgencia() {
        List<PedidoSim> enRiesgo = new ArrayList<>();
        for (PedidoSim p : pedidos.values()) {
            if (p.estado != PedidoSim.Estado.PENDIENTE && p.estado != PedidoSim.Estado.PLANIFICADO) continue;
            if (p.rescate != null || p.deadlineHoras <= ahora || p.deadlineHoras - ahora > HORIZONTE_URGENCIA_HORAS) continue;
            if (p.etaHoras != null && p.etaHoras <= p.deadlineHoras + 1e-6) continue;
            enRiesgo.add(p);
        }
        if (enRiesgo.isEmpty()) return;
        enRiesgo.sort(Comparator.comparingDouble(p -> p.deadlineHoras));
        int necesario = enRiesgo.stream().mapToInt(p -> p.cantidad).sum();
        // Lo que ya cubren las unidades desviadas que todavía no recibieron su nueva ruta.
        for (VehiculoSim v : vehiculos) {
            if (v.desvio != null && v.estado == VehiculoSim.Estado.REGRESANDO && v.planPendiente.isEmpty()) necesario -= capacidadDe(v.tipo);
        }
        if (necesario <= 0) return;

        // Puntos distintos en riesgo, con el plazo más próximo de cada uno.
        Map<String, PedidoSim> puntos = new LinkedHashMap<>();
        for (PedidoSim p : enRiesgo) puntos.putIfAbsent(p.x + "," + p.y, p);

        record Opcion(VehiculoSim v, AlmacenSim almacen, double llegada, PedidoSim urgente) {
        }
        List<Opcion> opciones = new ArrayList<>();
        for (VehiculoSim v : vehiculos) {
            if (v.estado != VehiculoSim.Estado.EN_RUTA || v.rescate != null || v.mantenimiento != null || v.desvio != null) continue;
            boolean puedeEsperar = true;
            for (int i = v.indiceParada; i < v.paradas.size() && puedeEsperar; i++) {
                PedidoSim q = v.paradas.get(i);
                if (q.estado == PedidoSim.Estado.EN_RUTA && q.deadlineHoras - ahora < HOLGURA_CARGA_DESVIO_HORAS) puedeEsperar = false;
            }
            if (!puedeEsperar) continue;
            double velocidad = velocidadDe(v.tipo);
            int[] o = origenDeRuta(v);
            double kmHastaNodo = Math.abs(v.x - o[0]) + Math.abs(v.y - o[1]);
            Opcion mejor = null;
            for (AlmacenSim a : almacenes) {
                if (!a.central && a.stock <= 0) continue;
                double enAlmacen = v.comidas.sumarHorasDeTrabajo(ahora, (kmHastaNodo + rutas.distancia(o[0], o[1], a.x, a.y)) / velocidad);
                for (PedidoSim p : puntos.values()) {
                    double llegada = v.comidas.sumarHorasDeTrabajo(enAlmacen, rutas.distancia(a.x, a.y, p.x, p.y) / velocidad);
                    if (llegada > p.deadlineHoras) continue;
                    if (mejor == null || llegada < mejor.llegada()) mejor = new Opcion(v, a, llegada, p);
                }
            }
            if (mejor != null) opciones.add(mejor);
        }
        opciones.sort(Comparator.comparingDouble(Opcion::llegada));
        int cubierto = 0;
        for (Opcion op : opciones) {
            if (cubierto >= necesario) break;
            desviar(op.v(), op.almacen(), op.urgente());
            cubierto += capacidadDe(op.v().tipo);
        }
        if (cubierto > 0) replanificarYa = true;
    }

    /** Interrumpe la ruta de la unidad: sus lotes vuelven a la cola y ella regresa al almacén indicado. */
    private void desviar(VehiculoSim v, AlmacenSim almacen, PedidoSim urgente) {
        int devueltos = 0;
        for (int i = v.indiceParada; i < v.paradas.size(); i++) {
            PedidoSim p = v.paradas.get(i);
            if (p.estado == PedidoSim.Estado.ENTREGADO) continue;
            p.liberar();
            devueltos++;
        }
        for (PedidoSim p : v.planPendiente) if (p.estado == PedidoSim.Estado.PLANIFICADO) p.liberar();
        v.planPendiente.clear();
        v.paradas = new ArrayList<>();
        v.indiceParada = 0;
        v.desvio = new VehiculoSim.Desvio(almacen.id, ahora, devueltos, urgente.origenId, urgente.deadlineHoras);
        desvios++;
        iniciarRegreso(v, almacen);
        log.info("Desvío por urgencia: {} deja su ruta ({} lotes vuelven a la cola) y va a {} por {} (vence {}).",
                v.id, devueltos, almacen.id, urgente.origenId, SimTime.formato(urgente.deadlineHoras));
    }


    // =====================================================================================
    // ETA, semáforo y condición de parada
    // =====================================================================================

    /** ETA de cada parada; el viaje y la descarga se detienen durante el almuerzo de cada unidad. */
    private void actualizarEtas() {
        for (VehiculoSim v : vehiculos) {
            double velocidad = velocidadDe(v.tipo);
            switch (v.estado) {
                case EN_RUTA -> {
                    double t = v.comidas.sumarHorasDeTrabajo(ahora, v.kmRestantesTramo() / velocidad);
                    if (v.rescate != null) {
                        // Primero llega a la averiada y transborda; luego sigue con todas sus paradas.
                        estimarParadas(paradasTrasRescate(v), 0, v.comidas.sumarHorasDeTrabajo(t, HORAS_TRANSBORDO), v.rescate.punto(), velocidad, v.comidas);
                    } else {
                        estimarParadas(v.paradas, v.indiceParada, t, null, velocidad, v.comidas);
                    }
                }
                case ATENDIENDO -> {
                    if (transbordando(v)) {
                        estimarParadas(paradasTrasRescate(v), 0, v.atendiendoHasta, v.rescate.punto(), velocidad, v.comidas);
                        continue;
                    }
                    PedidoSim actual = v.paradaActual();
                    if (actual != null) {
                        estimarParadas(v.paradas, v.indiceParada + 1, v.atendiendoHasta, new int[]{actual.x, actual.y}, velocidad, v.comidas);
                    }
                }
                default -> {
                }
            }
            // Próxima ruta ya planificada para una unidad que todavía reparte: sale al volver al almacén.
            if ((v.estado == VehiculoSim.Estado.EN_RUTA || v.estado == VehiculoSim.Estado.ATENDIENDO) && !v.planPendiente.isEmpty()) {
                Liberacion l = liberacion(v);
                if (l != null) estimarParadas(v.planPendiente, 0, l.horas(), new int[]{l.almacen().x, l.almacen().y}, velocidad, v.comidas);
            }
            switch (v.estado) {
                case REGRESANDO -> {
                    if (!v.planPendiente.isEmpty() && v.destinoAlmacen != null) {
                        double t = v.comidas.sumarHorasDeTrabajo(ahora, v.kmRestantesTramo() / velocidad);
                        estimarParadas(v.planPendiente, 0, t, new int[]{v.destinoAlmacen.x, v.destinoAlmacen.y}, velocidad, v.comidas);
                    }
                }
                case LIBRE -> {
                    // Ruta asignada durante la hora de almuerzo: sale del almacén al terminar su almuerzo.
                    if (!v.planPendiente.isEmpty()) {
                        estimarParadas(v.planPendiente, 0, v.comidas.finSiEnParada(ahora),
                                new int[]{v.almacen.x, v.almacen.y}, velocidad, v.comidas);
                    }
                }
                default -> {
                }
            }
        }
    }

    /**
     * Si {@code desde} es null, {@code t} ya es la llegada a la primera parada; si no, {@code t} es la
     * hora de salida desde ese punto.
     */
    private void estimarParadas(List<PedidoSim> paradas, int inicio, double t, int[] desde, double velocidad, HorarioComidas comidas) {
        int[] previo = desde;
        PedidoSim anterior = null;
        for (int i = inicio; i < paradas.size(); i++) {
            PedidoSim p = paradas.get(i);
            // Lote del mismo punto que el anterior: llega y se descarga con él.
            if (p.mismoPunto(anterior)) {
                p.etaHoras = anterior.etaHoras;
                continue;
            }
            if (previo != null) t = comidas.sumarHorasDeTrabajo(t, rutas.distancia(previo[0], previo[1], p.x, p.y) / velocidad);
            p.etaHoras = t;
            t = comidas.sumarHorasDeTrabajo(t, HORAS_ENTREGA);
            previo = new int[]{p.x, p.y};
            anterior = p;
        }
    }

    String semaforo(PedidoSim p) {
        double ventana = Math.max(1e-6, p.deadlineHoras - p.registroHoras);
        double referencia = p.llegadaHoras >= 0 ? p.llegadaHoras : p.etaHoras != null ? Math.max(ahora, p.etaHoras) : ahora;
        double holgura = (p.deadlineHoras - referencia) / ventana * 100.0;
        if (holgura >= config.verdeMinPct()) return "VERDE";
        if (holgura >= config.ambarMinPct()) return "AMBAR";
        return "ROJO";
    }

    int atrasados() {
        int pendientesVencidos = 0;
        for (PedidoSim p : pedidos.values()) {
            if (p.estado != PedidoSim.Estado.ENTREGADO && p.atrasado(ahora)) pendientesVencidos++;
        }
        return entregadosTarde + pendientesVencidos;
    }

    private void evaluarParada() {
        if (config.es5D() && ahora >= inicioHoras + ScenarioDefaults.HORIZONTE_5D_HORAS - 1e-9) {
            finalizar(FINALIZADO, "Se completaron los 5 días simulados.");
            return;
        }
        if (config.esColapso()) {
            for (PedidoSim p : pedidos.values()) {
                if (p.atrasado(ahora)) {
                    finalizar(COLAPSADO, String.format("Colapso logístico: el pedido %s (cliente %s, %d paq.) incumplió su plazo de %.0f h; vencía %s.",
                            p.id, p.clienteId, p.cantidad, p.deadlineHoras - p.registroHoras, SimTime.formato(p.deadlineHoras)));
                    return;
                }
            }
            boolean todoAtendido = siguienteFuturo >= pedidosFuturos.size()
                    && pedidos.values().stream().allMatch(p -> p.estado == PedidoSim.Estado.ENTREGADO);
            if (todoAtendido) finalizar(FINALIZADO, "Sin colapso: se entregaron a tiempo todos los pedidos del archivo.");
        }
    }

    private void finalizar(String estadoFinal, String motivo) {
        estado = estadoFinal;
        causa = motivo;
        planToken = null;
        if (planEnCurso != null) planEnCurso.cancel(true);
        planEnCurso = null;
        notifyAll();
    }

    public synchronized void detener(String motivo) {
        if (EN_CURSO.equals(estado)) finalizar(DETENIDA, motivo);
    }

    // =====================================================================================
    // Operación diaria: registro de pedidos y bloqueos en vivo
    // =====================================================================================

    public synchronized Map<String, Object> registrarPedido(String clienteId, int x, int y, int cantidad, double horizonteHoras) {
        if (!EN_CURSO.equals(estado)) throw new IllegalStateException("La corrida no está en curso.");
        String id = String.format("ORD-%05d", ++contadorPedidos);
        Location destino = new Location(clienteId, clienteId, x, y, Location.LocationType.CUSTOMER);
        Order order = new Order(id, destino, cantidad, ahora, horizonteHoras);
        List<PedidoSim> partes = agregarPedido(order, clienteId);
        replanificarYa = true;

        Map<String, Object> r = new LinkedHashMap<>();
        r.put("id", id);
        r.put("clienteId", clienteId);
        r.put("x", x);
        r.put("y", y);
        r.put("cantidad", cantidad);
        r.put("registradoEn", SimTime.iso(fechaBase, ahora));
        r.put("deadline", SimTime.iso(fechaBase, ahora + horizonteHoras));
        r.put("estado", "PENDIENTE");
        r.put("partes", partes.size());
        return r;
    }

    /** Mes calendario del momento actual de la corrida (en la operación diaria, el mes real del servidor). */
    public synchronized java.time.YearMonth mesActual() {
        return java.time.YearMonth.from(fechaBase.plusSeconds(Math.round(ahora * 3600)));
    }

    /** Hora de la corrida en que empieza el día 1 de {@code mes} (negativa si ese día es anterior al inicio de la corrida). */
    public double horaInicioDelMes(java.time.YearMonth mes) {
        return java.time.temporal.ChronoUnit.MILLIS.between(fechaBase, mes.atDay(1).atStartOfDay()) / 3_600_000.0;
    }

    /**
     * Registra en la operación diaria los pedidos de un archivo con el formato de ventas ({@code ##d##h##m:x,y,cliente,
     * cantidad,plazo}). El día y la hora de cada registro son del mes {@code mes}: si ese momento ya pasó (o es ahora),
     * el pedido se registra en este instante y su plazo corre desde ahora, como uno ingresado a mano; si es futuro,
     * queda programado y entra a esa hora. Devuelve cuántos entraron ahora y cuántos quedaron programados.
     */
    public synchronized Map<String, Integer> registrarPedidosArchivo(List<Order> pedidosDelMes, java.time.YearMonth mes) {
        if (!EN_CURSO.equals(estado)) throw new IllegalStateException("La corrida no está en curso.");
        double inicioMes = horaInicioDelMes(mes);
        int inmediatos = 0, programados = 0;
        for (Order o : pedidosDelMes) {
            String id = String.format("ORD-%05d", ++contadorPedidos);
            Location d = o.getDestination();
            String cliente = d.getId();
            Location destino = new Location(cliente, cliente, d.getX(), d.getY(), Location.LocationType.CUSTOMER);
            double momento = inicioMes + o.getPlacementTimeHours();
            if (momento <= ahora + 1e-9) {
                agregarPedido(new Order(id, destino, o.getQuantity(), ahora, o.getMaxDeliveryWindowHours()), cliente);
                inmediatos++;
            } else {
                Order futuro = new Order(id, destino, o.getQuantity(), momento, o.getMaxDeliveryWindowHours());
                int i = siguienteFuturo;
                while (i < pedidosFuturos.size() && pedidosFuturos.get(i).getPlacementTimeHours() <= momento) i++;
                pedidosFuturos.add(i, futuro);
                programados++;
            }
        }
        if (inmediatos > 0) replanificarYa = true;
        Map<String, Integer> r = new LinkedHashMap<>();
        r.put("registrados", inmediatos);
        r.put("programados", programados);
        return r;
    }

    public synchronized int agregarBloqueos(List<BloqueoSim> nuevos) {
        bloqueos.addAll(nuevos);
        actualizarBloqueos();
        return nuevos.size();
    }

    public synchronized String siguienteIdBloqueo() {
        return String.format("BLQ-%04d", ++contadorBloqueos);
    }

    /**
     * Actividad de un almacén en las últimas {@code horas} horas simuladas: envíos que salieron de él y paquetes
     * entregados cuyo origen es ese almacén, más lo que sigue en tránsito. Un pedido que vuelve a pendiente
     * (p. ej. por una avería) deja de contar como despachado desde ese almacén.
     */
    public synchronized Map<String, Object> actividadAlmacen(String almacenId, double horas) {
        AlmacenSim almacen = almacenes.stream().filter(a -> a.id.equalsIgnoreCase(almacenId)).findFirst()
                .orElseThrow(() -> new NoSuchElementException("No existe el almacén " + almacenId + "."));
        double desde = Math.max(inicioHoras, ahora - horas);
        List<PedidoSim> despachados = new ArrayList<>(), entregadosLista = new ArrayList<>(), transito = new ArrayList<>();
        int paqDespachados = 0, paqEntregados = 0, paqTransito = 0;
        for (PedidoSim p : pedidos.values()) {
            if (!almacen.id.equals(p.almacenDespacho)) continue;
            if (p.estado == PedidoSim.Estado.EN_RUTA) {
                transito.add(p);
                paqTransito += p.cantidad;
            }
            if (p.despachoHoras >= desde - 1e-9) {
                despachados.add(p);
                paqDespachados += p.cantidad;
            }
            if (p.estado == PedidoSim.Estado.ENTREGADO && p.entregadoHoras >= desde - 1e-9) {
                entregadosLista.add(p);
                paqEntregados += p.cantidad;
            }
        }
        // Lo más reciente primero.
        despachados.sort(Comparator.comparingDouble((PedidoSim p) -> p.despachoHoras).reversed());
        entregadosLista.sort(Comparator.comparingDouble((PedidoSim p) -> p.entregadoHoras).reversed());
        transito.sort(Comparator.comparingDouble((PedidoSim p) -> p.despachoHoras).reversed());

        Map<String, Object> r = new LinkedHashMap<>();
        r.put("almacenId", almacen.id);
        r.put("horas", horas);
        r.put("desde", SimTime.formato(desde));
        r.put("hasta", SimTime.formato(ahora));
        r.put("desdeIso", SimTime.iso(fechaBase, desde));
        r.put("hastaIso", SimTime.iso(fechaBase, ahora));
        r.put("enviosDespachados", despachados.size());
        r.put("paquetesDespachados", paqDespachados);
        r.put("enviosEntregados", entregadosLista.size());
        r.put("paquetesEntregados", paqEntregados);
        r.put("enTransito", transito.size());
        r.put("paquetesEnTransito", paqTransito);
        r.put("despachados", despachados.stream().map(p -> SnapshotMapper.pedido(this, p)).toList());
        r.put("entregados", entregadosLista.stream().map(p -> SnapshotMapper.pedido(this, p)).toList());
        r.put("transito", transito.stream().map(p -> SnapshotMapper.pedido(this, p)).toList());
        return r;
    }

    /** Conteo de la actividad de un almacén en la ventana por defecto, para el resumen del snapshot. */
    int[] resumenActividad(AlmacenSim almacen, double horas) {
        double desde = Math.max(inicioHoras, ahora - horas);
        int envios = 0, paqEnviados = 0, entregas = 0, paqEntregados = 0;
        for (PedidoSim p : pedidos.values()) {
            if (!almacen.id.equals(p.almacenDespacho)) continue;
            if (p.despachoHoras >= desde - 1e-9) { envios++; paqEnviados += p.cantidad; }
            if (p.estado == PedidoSim.Estado.ENTREGADO && p.entregadoHoras >= desde - 1e-9) { entregas++; paqEntregados += p.cantidad; }
        }
        return new int[]{envios, paqEnviados, entregas, paqEntregados};
    }

    public synchronized ConfiguracionCorrida configuracion() {
        return cfg;
    }

    /**
     * Modifica la configuración en caliente (parcial: lo que no se envía se conserva). Las reglas de avería rigen
     * para las averías que se registren desde ahora; la ubicación de un almacén mueve las unidades estacionadas en él y
     * recalcula el camino de las que regresan; la capacidad de un tipo de unidad rige para las rutas que salgan desde ahora.
     */
    public synchronized ConfiguracionCorrida aplicarConfiguracion(ConfiguracionCorrida parcial) {
        ConfiguracionCorrida nueva = ConfiguracionCorrida.combinar(cfg, parcial);
        boolean cambioLogistico = false;
        for (AlmacenSim a : almacenes) {
            ConfiguracionCorrida.AlmacenCfg c = nueva.almacen(a.id);
            if (c.x() != a.x || c.y() != a.y) {
                moverAlmacen(a, c.x(), c.y());
                cambioLogistico = true;
            }
            if (!a.central && c.capacidad() != a.capacidad) {
                a.capacidad = c.capacidad();
                a.stock = Math.min(a.stock, a.capacidad);
                cambioLogistico = true;
            }
        }
        Map<VehicleType, Integer> nuevasCapacidades = capacidadesDe(nueva);
        if (!nuevasCapacidades.equals(capacidades)) {
            capacidades = nuevasCapacidades;
            capacidadMaxima = capacidadMaximaActual();
            fraccionarPendientesGrandes();
            cambioLogistico = true;
        }
        Map<VehicleType, Double> nuevasVelocidades = velocidadesDe(nueva);
        if (!nuevasVelocidades.equals(velocidades)) {
            velocidades = nuevasVelocidades;
            cambioLogistico = true;
        }
        cfg = nueva;
        if (cambioLogistico) replanificarYa = true;
        return cfg;
    }

    private void moverAlmacen(AlmacenSim a, int x, int y) {
        a.x = x;
        a.y = y;
        for (VehiculoSim v : vehiculos) {
            if (v.almacen == a && (v.estado == VehiculoSim.Estado.LIBRE || (v.estado == VehiculoSim.Estado.AVERIADO && v.averia != null && v.averia.remolcada))) {
                v.x = x;
                v.y = y;
                if (v.averia != null) {
                    v.averia.x = x;
                    v.averia.y = y;
                }
            } else if (v.estado == VehiculoSim.Estado.REGRESANDO && v.destinoAlmacen == a) {
                trazarCamino(v, x, y);
            }
        }
    }

    /** Si al cambiar las capacidades un pedido pendiente queda mayor que un lote, se fracciona como al registrarlo. */
    private void fraccionarPendientesGrandes() {
        int lote = tamanoLote();
        for (PedidoSim p : List.copyOf(pedidos.values())) {
            boolean sinSalir = p.estado == PedidoSim.Estado.PENDIENTE || p.estado == PedidoSim.Estado.PLANIFICADO;
            if (sinSalir && p.cantidad > lote) {
                // Planificado (espera el fin de una comida o a una unidad que regresa): se quita de ese plan.
                for (VehiculoSim v : vehiculos) v.planPendiente.remove(p);
                pedidos.remove(p.id);
                agregarPedido(p.order, p.clienteId, p.origenId);
            }
        }
    }

    /** Conteo por pedido del cliente: los lotes de un pedido fraccionado cuentan como un solo pedido. */
    record ConteoPedidos(int total, int entregados, int enRuta, int pendientes, int atrasados) {
        double cumplimientoPct() {
            return total == 0 ? 100.0 : Math.round((total - atrasados) * 1000.0 / total) / 10.0;
        }
    }

    ConteoPedidos conteoPedidos() {
        // [lotes, entregados, en ruta, atrasados] por pedido del cliente
        Map<String, int[]> porPedido = new HashMap<>();
        for (PedidoSim p : pedidos.values()) {
            int[] c = porPedido.computeIfAbsent(p.origenId, k -> new int[4]);
            c[0]++;
            if (p.estado == PedidoSim.Estado.ENTREGADO) c[1]++;
            else if (p.estado == PedidoSim.Estado.EN_RUTA) c[2]++;
            if (p.atrasado(ahora)) c[3]++;
        }
        int entregadosPedidos = 0, enRuta = 0, pendientes = 0, atrasados = 0;
        for (int[] c : porPedido.values()) {
            if (c[1] == c[0]) entregadosPedidos++;
            else if (c[2] > 0) enRuta++;
            else pendientes++;
            if (c[3] > 0) atrasados++;
        }
        return new ConteoPedidos(porPedido.size(), entregadosPedidos, enRuta, pendientes, atrasados);
    }

    /** Averías de la corrida, activas y resueltas, de la más reciente a la más antigua. */
    public synchronized List<Map<String, Object>> listarAverias() {
        List<Map<String, Object>> lista = new ArrayList<>();
        for (int i = averias.size() - 1; i >= 0; i--) lista.add(SnapshotMapper.averia(this, averias.get(i)));
        return lista;
    }

    public synchronized Map<String, Object> buscarPedido(String id) {
        PedidoSim p = pedidos.get(id);
        if (p == null) return null;
        return SnapshotMapper.pedido(this, p);
    }

    // =====================================================================================
    // Consultas (el SnapshotMapper las usa bajo el candado del motor)
    // =====================================================================================

    public synchronized String getEstado() {
        return estado;
    }

    public synchronized boolean enCurso() {
        return EN_CURSO.equals(estado);
    }

    public synchronized double getAhora() {
        return ahora;
    }

    boolean planificando() {
        return planToken != null;
    }

    /** La unidad está en su hora de almuerzo (una averiada o en mantenimiento sigue figurando como tal). */
    boolean enParada(VehiculoSim v) {
        return v.comidas.enParada(ahora) && v.estado != VehiculoSim.Estado.AVERIADO && v.estado != VehiculoSim.Estado.MANTENIMIENTO;
    }

    /**
     * Almuerzo en el almacén: una unidad libre, sin ruta asignada, desde su hora preferida del turno, almuerza de
     * inmediato (aprovecha el tiempo sin trabajo). Las que no tengan un momento libre almuerzan a su hora límite
     * del turno (escalonada por unidad), donde estén ({@link HorarioComidas}).
     */
    private void almorzarUnidadesLibres() {
        for (VehiculoSim v : vehiculos) {
            if (v.estado != VehiculoSim.Estado.LIBRE || !v.planPendiente.isEmpty() || v.mantenimiento != null || v.rescate != null) continue;
            // Un plan en curso la cuenta como libre ya: se espera a ese plan antes de mandarla a almorzar.
            if (planToken != null && vehiculosDelPlan.contains(v.id)) continue;
            v.comidas.almorzarSiLibre(ahora);
        }
    }

    // =====================================================================================
    // Mantenimiento preventivo (archivo "mant preventivo.m1.m2": aaaammdd:TTNN)
    // =====================================================================================

    /** Mantenimientos programados de la corrida, en orden de inicio. */
    final List<MantenimientoSim> mantenimientos = new ArrayList<>();
    private int contadorMantenimientos;

    /**
     * Programa los mantenimientos del archivo. Las fechas son absolutas: se ubican respecto del día 01 de la corrida.
     * Se ignoran las unidades que no existen en la flota y los que ya terminaron antes del inicio.
     * @return cantidad programada
     */
    public synchronized int programarMantenimientos(List<MantenimientoSim.Registro> registros) {
        int programados = 0;
        for (MantenimientoSim.Registro r : registros) {
            if (buscarVehiculo(r.vehiculoId()) == null) continue;
            MantenimientoSim m = new MantenimientoSim(String.format("MP-%04d", ++contadorMantenimientos), r.vehiculoId(), r.fecha(),
                    fechaBase.toLocalDate());
            if (m.finHoras <= inicioHoras + 1e-9) continue;
            mantenimientos.add(m);
            programados++;
        }
        mantenimientos.sort(Comparator.comparingDouble(m -> m.inicioHoras));
        actualizarMantenimientos();
        replanificarYa = true;
        return programados;
    }

    /** Inicio del próximo mantenimiento aún no iniciado de la unidad; infinito si no tiene. */
    double proximoMantenimiento(String vehiculoId) {
        for (MantenimientoSim m : mantenimientos) {
            if (m.estado == MantenimientoSim.Estado.PROGRAMADO && m.vehiculoId.equalsIgnoreCase(vehiculoId)) return m.inicioHoras;
        }
        return Double.POSITIVE_INFINITY;
    }

    private void actualizarMantenimientos() {
        for (MantenimientoSim m : mantenimientos) {
            if (m.estado == MantenimientoSim.Estado.CUMPLIDO) continue;
            VehiculoSim v = buscarVehiculo(m.vehiculoId);
            if (v == null) continue;
            if (m.estado == MantenimientoSim.Estado.PROGRAMADO && ahora >= m.inicioHoras - 1e-9) {
                if (ahora >= m.finHoras - 1e-9) {
                    m.estado = MantenimientoSim.Estado.CUMPLIDO;
                    continue;
                }
                m.estado = MantenimientoSim.Estado.EN_CURSO;
                v.mantenimiento = m;
                replanificarYa = true;
            }
            if (m.estado != MantenimientoSim.Estado.EN_CURSO) continue;
            if (ahora >= m.finHoras - 1e-9) {
                m.estado = MantenimientoSim.Estado.CUMPLIDO;
                if (v.mantenimiento == m) v.mantenimiento = null;
                if (v.estado == VehiculoSim.Estado.MANTENIMIENTO) v.estado = VehiculoSim.Estado.LIBRE;
                replanificarYa = true;
                continue;
            }
            retirarParaMantenimiento(v, m);
        }
    }

    /**
     * Saca de servicio a la unidad. Libre: queda en mantenimiento donde está. En ruta, entregando o regresando a otro
     * almacén: vuelve de inmediato al central, aunque no haya entregado; sus pedidos vuelven a pendientes y se replanifican.
     * Averiada: sigue averiada y entra en mantenimiento al quedar libre (si el mantenimiento aún dura).
     */
    private void retirarParaMantenimiento(VehiculoSim v, MantenimientoSim m) {
        switch (v.estado) {
            case LIBRE -> {
                for (PedidoSim p : v.planPendiente) if (p.estado == PedidoSim.Estado.PLANIFICADO) p.liberar();
                v.planPendiente.clear();
                v.estado = VehiculoSim.Estado.MANTENIMIENTO;
            }
            case EN_RUTA, ATENDIENDO -> {
                if (v.rescate != null) devolverRescateALaCola(v.rescate);
                for (int i = v.indiceParada; i < v.paradas.size(); i++) {
                    PedidoSim p = v.paradas.get(i);
                    if (p.estado == PedidoSim.Estado.ENTREGADO) continue;
                    p.liberar();
                    p.almacenDespacho = null;
                    p.despachoHoras = -1;
                    p.etaHoras = null;
                    m.pedidosDevueltos++;
                }
                for (PedidoSim p : v.planPendiente) if (p.estado == PedidoSim.Estado.PLANIFICADO) p.liberar();
                v.planPendiente.clear();
                v.paradas = new ArrayList<>();
                v.indiceParada = 0;
                m.retornoForzado = true;
                iniciarRegreso(v, central());
            }
            case REGRESANDO -> {
                for (PedidoSim p : v.planPendiente) if (p.estado == PedidoSim.Estado.PLANIFICADO) p.liberar();
                v.planPendiente.clear();
                if (v.destinoAlmacen != central()) {
                    m.retornoForzado = true;
                    iniciarRegreso(v, central());
                }
            }
            default -> {
                // AVERIADO o ya en MANTENIMIENTO: nada que hacer ahora.
            }
        }
    }

    VehiculoSim buscarVehiculo(String id) {
        for (VehiculoSim v : vehiculos) if (v.id.equals(id)) return v;
        return null;
    }

    List<int[]> caminoEntre(int x0, int y0, int x1, int y1) {
        return rutas.camino(x0, y0, x1, y1);
    }

    /** Los próximos {@code n} pedidos del archivo que aún no ingresan, en orden de llegada (para la lista "por llegar"). */
    List<Order> proximosPedidos(int n) {
        double limite5D = inicioHoras + ScenarioDefaults.HORIZONTE_5D_HORAS;
        List<Order> lista = new ArrayList<>();
        for (int i = siguienteFuturo; i < pedidosFuturos.size() && lista.size() < n; i++) {
            Order o = pedidosFuturos.get(i);
            if (config.es5D() && o.getPlacementTimeHours() >= limite5D) break;
            lista.add(o);
        }
        return lista;
    }

    int pedidosPorIngresar() {
        return pedidosFuturos.size() - siguienteFuturo;
    }
}
