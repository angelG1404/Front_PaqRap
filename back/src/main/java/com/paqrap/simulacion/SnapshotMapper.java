package com.paqrap.simulacion;

import com.paqrap.config.ScenarioDefaults;
import com.paqrap.model.HorarioComidas;
import com.paqrap.model.VehicleType;
import com.paqrap.planificador.PlanResultado;

import java.util.*;

/**
 * Convierte el estado del motor en el Snapshot del contrato (sección 6.1 de la arquitectura) para que
 * el dominio no dependa del JSON. Las rutas se envían como polilíneas comprimidas (solo vértices).
 */
public final class SnapshotMapper {

    private SnapshotMapper() {
    }

    public static Map<String, Object> map(Corrida corrida) {
        SimulationEngine m = corrida.getMotor();
        synchronized (m) {
            Map<String, Object> snap = new LinkedHashMap<>();
            snap.put("runId", corrida.getRunId());
            snap.put("escenario", corrida.getEscenario());
            snap.put("estado", m.estado);
            snap.put("simTime", SimTime.formato(m.ahora));
            snap.put("simTimeIso", SimTime.iso(m.fechaBase, m.ahora));
            snap.put("inicioIso", SimTime.iso(m.fechaBase, m.inicioHoras));
            snap.put("duracionSeg", corrida.segundosReales());
            snap.put("factorVelocidad", corrida.getReloj().getSpeedFactor());
            if (!m.config.esDiario()) snap.put("velocidadesDisponibles", SimulationClock.VELOCIDADES_SIMULACION);
            snap.put("algoritmo", m.algoritmo.nombre());
            snap.put("umbralesSemaforo", Map.of("verdeMinPct", m.config.verdeMinPct(), "ambarMinPct", m.config.ambarMinPct()));

            List<Map<String, Object>> vehiculos = new ArrayList<>();
            for (VehiculoSim v : m.vehiculos) vehiculos.add(vehiculo(m, v));
            snap.put("vehiculos", vehiculos);

            List<Map<String, Object>> mantenimientos = new ArrayList<>();
            for (MantenimientoSim mt : m.mantenimientos) mantenimientos.add(mantenimiento(mt));
            snap.put("mantenimientos", mantenimientos);

            List<Map<String, Object>> pedidos = new ArrayList<>();
            for (PedidoSim p : m.pedidos.values()) {
                if (p.estado != PedidoSim.Estado.ENTREGADO) pedidos.add(pedido(m, p));
            }
            for (PedidoSim p : m.entregadosRecientes) pedidos.add(pedido(m, p));
            snap.put("pedidos", pedidos);

            List<Map<String, Object>> almacenes = new ArrayList<>();
            for (AlmacenSim a : m.almacenes) {
                Map<String, Object> am = new LinkedHashMap<>();
                am.put("id", a.id);
                am.put("x", a.x);
                am.put("y", a.y);
                am.put("stock", a.central ? null : a.stock);
                am.put("capacidad", a.central ? null : a.capacidad);
                double ventana = ScenarioDefaults.VENTANA_ACTIVIDAD_HORAS;
                int[] act = m.resumenActividad(a, ventana);
                Map<String, Object> actividad = new LinkedHashMap<>();
                actividad.put("horas", ventana);
                actividad.put("enviosDespachados", act[0]);
                actividad.put("paquetesDespachados", act[1]);
                actividad.put("enviosEntregados", act[2]);
                actividad.put("paquetesEntregados", act[3]);
                am.put("actividad", actividad);
                almacenes.add(am);
            }
            snap.put("almacenes", almacenes);

            List<Map<String, Object>> bloqueos = new ArrayList<>();
            for (BloqueoSim b : m.bloqueosVigentes) {
                Map<String, Object> bm = new LinkedHashMap<>();
                bm.put("id", b.id);
                bm.put("puntos", b.vertices.stream().map(n -> List.of(n[0], n[1])).toList());
                bm.put("inicio", SimTime.formato(b.inicioHoras()));
                bm.put("fin", SimTime.formato(b.finHoras()));
                bloqueos.add(bm);
            }
            snap.put("bloqueos", bloqueos);

            List<Map<String, Object>> averias = new ArrayList<>();
            for (int i = m.averias.size() - 1; i >= 0; i--) averias.add(averia(m, m.averias.get(i)));
            snap.put("averias", averias);

            if (!m.config.esDiario()) snap.put("proximosPedidos", proximosPedidos(m));
            snap.put("metricas", metricas(m));
            snap.put("planificacion", planificacion(m));
            if (m.causa != null) snap.put("causa", m.causa);
            if (!SimulationEngine.EN_CURSO.equals(m.estado)) snap.put("resumen", resumen(m));
            return snap;
        }
    }

    /** Máximo de pedidos "por llegar" que viajan en cada snapshot (el total está en metricas.pedidosPorIngresar). */
    static final int MAX_PROXIMOS_EN_SNAPSHOT = 40;

    /** Pedidos del archivo subido que todavía no ingresan a la simulación, del más próximo al más lejano. */
    private static List<Map<String, Object>> proximosPedidos(SimulationEngine m) {
        List<Map<String, Object>> lista = new ArrayList<>();
        for (com.paqrap.model.Order o : m.proximosPedidos(MAX_PROXIMOS_EN_SNAPSHOT)) {
            Map<String, Object> pm = new LinkedHashMap<>();
            pm.put("id", o.getId());
            pm.put("clienteId", o.getDestination().getId());
            pm.put("x", (int) Math.round(o.getDestination().getX()));
            pm.put("y", (int) Math.round(o.getDestination().getY()));
            pm.put("cantidad", o.getQuantity());
            pm.put("llegada", SimTime.formato(o.getPlacementTimeHours()));
            pm.put("llegadaIso", SimTime.iso(m.fechaBase, o.getPlacementTimeHours()));
            pm.put("faltanMin", (int) Math.max(0, Math.round((o.getPlacementTimeHours() - m.ahora) * 60)));
            pm.put("plazoHoras", o.getMaxDeliveryWindowHours());
            pm.put("deadline", SimTime.formato(o.getDeadlineHours()));
            lista.add(pm);
        }
        return lista;
    }

    /** Todos los atributos de una avería (entidad Averia): se actualizan con el remolque y al resolverse. */
    static Map<String, Object> averia(SimulationEngine m, AveriaSim a) {
        Map<String, Object> am = new LinkedHashMap<>();
        am.put("id", a.id);
        am.put("vehiculoId", a.vehiculoId);
        am.put("tipo", a.tipo);
        am.put("estado", a.estado.name());
        am.put("ocurrencia", SimTime.formato(a.ocurrenciaHoras));
        am.put("ocurrenciaIso", SimTime.iso(m.fechaBase, a.ocurrenciaHoras));
        am.put("fin", SimTime.formato(a.finHoras));
        am.put("finIso", SimTime.iso(m.fechaBase, a.finHoras));
        am.put("duracionHoras", Math.round((a.finHoras - a.ocurrenciaHoras) * 100) / 100.0);
        am.put("origenX", a.origenX);
        am.put("origenY", a.origenY);
        am.put("x", a.x);
        am.put("y", a.y);
        am.put("remolqueEn", a.remolqueHoras < 0 ? null : SimTime.formato(a.remolqueHoras));
        am.put("remolcada", a.remolcada);
        am.put("resueltaEn", a.resueltaHoras < 0 ? null : SimTime.formato(a.resueltaHoras));
        am.put("pedidosReasignados", a.pedidosReasignados);
        am.put("rescates", a.rescates.stream().map(r -> rescate(m, r)).toList());
        return am;
    }

    /** Rescate de paquetes de una unidad averiada: quién va, qué pedidos lleva y en qué etapa está. */
    static Map<String, Object> rescate(SimulationEngine m, RescateSim r) {
        Map<String, Object> rm = new LinkedHashMap<>();
        int[] punto = r.punto();
        rm.put("id", r.id);
        rm.put("estado", r.estado.name());
        rm.put("vehiculoAveriadoId", r.averiado.id);
        rm.put("rescatadorId", r.rescatador == null ? null : r.rescatador.id);
        rm.put("x", punto[0]);
        rm.put("y", punto[1]);
        rm.put("cantidad", r.cantidad());
        rm.put("pedidos", r.pedidos.stream().map(p -> p.id).toList());
        rm.put("asignadoEn", r.asignadoHoras < 0 ? null : SimTime.formato(r.asignadoHoras));
        rm.put("recogidoEn", r.recogidoHoras < 0 ? null : SimTime.formato(r.recogidoHoras));
        rm.put("motivoCancelacion", r.motivoCancelacion);
        return rm;
    }

    static Map<String, Object> pedido(SimulationEngine m, PedidoSim p) {
        Map<String, Object> pm = new LinkedHashMap<>();
        pm.put("id", p.id);
        pm.put("clienteId", p.clienteId);
        pm.put("x", p.x);
        pm.put("y", p.y);
        pm.put("cantidad", p.cantidad);
        // Entrega fraccionada: lote k de n del pedido del cliente (1 de 1 si no se fraccionó).
        pm.put("pedidoOrigen", p.origenId);
        pm.put("parte", p.parte);
        pm.put("partes", p.partes);
        pm.put("registradoEn", SimTime.formato(p.registroHoras));
        pm.put("deadline", SimTime.formato(p.deadlineHoras));
        pm.put("estado", p.estado.name());
        pm.put("vehiculoId", p.vehiculoId);
        pm.put("almacenDespacho", p.almacenDespacho);
        pm.put("despachadoEn", p.despachoHoras >= 0 ? SimTime.formato(p.despachoHoras) : null);
        pm.put("semaforo", m.semaforo(p));
        pm.put("eta", p.etaHoras == null ? null : SimTime.formato(p.etaHoras));
        pm.put("entregadoEn", p.estado == PedidoSim.Estado.ENTREGADO && p.entregadoHoras >= 0 ? SimTime.formato(p.entregadoHoras) : null);
        pm.put("atrasado", p.atrasado(m.ahora));
        // Sigue a bordo de una unidad averiada esperando que otra lo recoja.
        pm.put("enRescate", p.rescate != null);
        pm.put("rescateDe", p.rescate == null ? null : p.rescate.averiado.id);
        return pm;
    }

    private static Map<String, Object> vehiculo(SimulationEngine m, VehiculoSim v) {
        Map<String, Object> vm = new LinkedHashMap<>();
        vm.put("id", v.id);
        vm.put("tipo", tipo(v.tipo));
        vm.put("x", redondear(v.x));
        vm.put("y", redondear(v.y));
        vm.put("estado", v.estado.name());
        // El estado de la ruta se conserva; este indicador dice que la unidad está detenida por su almuerzo.
        vm.put("enParada", m.enParada(v));
        vm.put("almuerzo", almuerzo(m, v));
        AlmacenSim base = v.estado == VehiculoSim.Estado.REGRESANDO && v.destinoAlmacen != null ? v.destinoAlmacen : v.almacen;
        vm.put("almacenBase", base.id);
        vm.put("carga", v.carga);
        vm.put("capacidad", m.capacidadDe(v.tipo));
        vm.put("kmRecorridos", redondear(v.kmRecorridos));

        List<PedidoSim> restantes = new ArrayList<>();
        if (v.rescate != null) {
            restantes.addAll(m.paradasTrasRescate(v));
        } else if (v.estado == VehiculoSim.Estado.EN_RUTA || v.estado == VehiculoSim.Estado.ATENDIENDO) {
            restantes.addAll(v.paradas.subList(Math.min(v.indiceParada, v.paradas.size()), v.paradas.size()));
            restantes.addAll(v.planPendiente); // su próxima ruta, que sale al volver al almacén
        } else if (v.estado == VehiculoSim.Estado.REGRESANDO || v.estado == VehiculoSim.Estado.LIBRE) {
            // Libre con plan: ruta asignada durante su almuerzo, sale al terminar.
            restantes.addAll(v.planPendiente);
        }
        vm.put("ruta", ruta(m, v));
        vm.put("paradas", restantes.stream().map(p -> {
            Map<String, Object> pm = new LinkedHashMap<>();
            pm.put("pedidoId", p.id);
            pm.put("x", p.x);
            pm.put("y", p.y);
            pm.put("cantidad", p.cantidad);
            pm.put("eta", p.etaHoras == null ? null : SimTime.formato(p.etaHoras));
            return pm;
        }).toList());

        PedidoSim proxima = v.rescate != null ? null
                : v.estado == VehiculoSim.Estado.EN_RUTA ? v.paradaActual()
                : v.estado == VehiculoSim.Estado.ATENDIENDO && v.indiceParada + 1 < v.paradas.size() ? v.paradas.get(v.indiceParada + 1)
                : null;
        if (proxima != null) {
            vm.put("proximaParada", Map.of("pedidoId", proxima.id, "x", proxima.x, "y", proxima.y,
                    "eta", proxima.etaHoras == null ? SimTime.formato(m.ahora) : SimTime.formato(proxima.etaHoras)));
        } else {
            vm.put("proximaParada", null);
        }

        String peor = "VERDE";
        for (PedidoSim p : restantes) peor = peor(peor, m.semaforo(p));
        vm.put("semaforo", v.estado == VehiculoSim.Estado.AVERIADO ? "ROJO" : peor);
        vm.put("rescate", v.rescate == null ? null : rescate(m, v.rescate));
        // En la unidad averiada: rescates activos de sus paquetes (quién va por ellos).
        vm.put("rescatadaPor", m.rescatesActivosDe(v).stream().map(r -> rescate(m, r)).toList());

        if (v.estado == VehiculoSim.Estado.AVERIADO) {
            Map<String, Object> am = new LinkedHashMap<>();
            am.put("id", v.averia == null ? null : v.averia.id);
            am.put("tipo", v.averiaTipo);
            am.put("desde", SimTime.formato(v.averiaDesde));
            am.put("hasta", SimTime.formato(v.averiaHasta));
            am.put("remolcado", v.averia != null ? v.averia.remolcada : v.remolqueEn < 0 && v.averiaTipo != 1);
            vm.put("averia", am);
        } else {
            vm.put("averia", null);
        }
        vm.put("deBaja", v.deBaja);
        vm.put("mantenimiento", v.mantenimiento == null ? null : mantenimiento(v.mantenimiento));
        if (v.desvio != null) {
            Map<String, Object> dm = new LinkedHashMap<>();
            dm.put("almacen", v.desvio.almacenId());
            dm.put("desde", SimTime.formato(v.desvio.desdeHoras()));
            dm.put("lotesDevueltos", v.desvio.lotesDevueltos());
            dm.put("pedidoUrgente", v.desvio.urgenteId());
            dm.put("venceUrgente", SimTime.formato(v.desvio.plazoUrgente()));
            vm.put("desvio", dm);
        } else {
            vm.put("desvio", null);
        }
        double proximo = m.proximoMantenimiento(v.id);
        vm.put("proximoMantenimiento", Double.isFinite(proximo) ? SimTime.formato(proximo) : null);
        return vm;
    }

    /**
     * Almuerzo de la unidad en el turno actual: ALMORZANDO (en curso), TOMADO (ya almorzó en este turno) o PENDIENTE
     * (almorzará si queda libre en el almacén desde {@code desde} y, a más tardar, de {@code inicio} a {@code fin}).
     */
    private static Map<String, Object> almuerzo(SimulationEngine m, VehiculoSim v) {
        int turno = HorarioComidas.turno(m.ahora);
        HorarioComidas.Ventana actual = v.comidas.enCurso(m.ahora);
        HorarioComidas.Ventana delTurno = v.comidas.almuerzoDelTurno(turno);
        String estado = actual != null ? "ALMORZANDO" : v.comidas.almorzoEnTurno(m.ahora) ? "TOMADO" : "PENDIENTE";
        HorarioComidas.Ventana w = actual != null ? actual : delTurno;
        Map<String, Object> am = new LinkedHashMap<>();
        am.put("estado", estado);
        am.put("inicio", SimTime.formato(w.inicio()));
        am.put("fin", SimTime.formato(w.fin()));
        am.put("desde", SimTime.formato(Math.max(m.ahora, v.comidas.inicioPreferido(turno))));
        return am;
    }

    static Map<String, Object> mantenimiento(MantenimientoSim mt) {
        Map<String, Object> mm = new LinkedHashMap<>();
        mm.put("id", mt.id);
        mm.put("vehiculoId", mt.vehiculoId);
        mm.put("fecha", mt.fecha.toString());
        mm.put("desde", SimTime.formato(mt.inicioHoras));
        mm.put("hasta", SimTime.formato(mt.finHoras - 1.0 / 60)); // 23:59 del día del mantenimiento
        mm.put("estado", mt.estado.name());
        mm.put("retornoForzado", mt.retornoForzado);
        mm.put("pedidosDevueltos", mt.pedidosDevueltos);
        return mm;
    }

    /** Polilínea desde la posición actual por el tramo vigente y las paradas siguientes. */
    private static List<List<Double>> ruta(SimulationEngine m, VehiculoSim v) {
        List<double[]> puntos = new ArrayList<>();
        puntos.add(new double[]{v.x, v.y});
        for (int[] n : v.camino) puntos.add(new double[]{n[0], n[1]});

        int[] previo = null;
        List<PedidoSim> siguientes = List.of();
        if (v.rescate != null) {
            // Tramo vigente hasta la averiada y, desde ahí, las paradas que seguirán tras el transbordo.
            previo = v.rescate.punto();
            siguientes = m.paradasTrasRescate(v);
        } else if (v.estado == VehiculoSim.Estado.EN_RUTA || v.estado == VehiculoSim.Estado.ATENDIENDO) {
            PedidoSim actual = v.paradaActual();
            if (actual != null) {
                previo = new int[]{actual.x, actual.y};
                siguientes = v.paradas.subList(v.indiceParada + 1, v.paradas.size());
            }
        } else if (v.estado == VehiculoSim.Estado.REGRESANDO && v.destinoAlmacen != null) {
            previo = new int[]{v.destinoAlmacen.x, v.destinoAlmacen.y};
            siguientes = v.planPendiente;
        } else if (v.estado == VehiculoSim.Estado.LIBRE && !v.planPendiente.isEmpty()) {
            previo = new int[]{v.almacen.x, v.almacen.y};
            siguientes = v.planPendiente;
        }
        if (previo != null) {
            for (PedidoSim p : siguientes) {
                List<int[]> tramo = m.caminoEntre(previo[0], previo[1], p.x, p.y);
                for (int i = 1; i < tramo.size(); i++) puntos.add(new double[]{tramo.get(i)[0], tramo.get(i)[1]});
                previo = new int[]{p.x, p.y};
            }
        }

        List<List<Double>> comprimida = new ArrayList<>();
        for (int i = 0; i < puntos.size(); i++) {
            double[] p = puntos.get(i);
            if (i > 0 && i < puntos.size() - 1) {
                double[] a = puntos.get(i - 1), c = puntos.get(i + 1);
                boolean mismaRecta = (a[0] == p[0] && p[0] == c[0]) || (a[1] == p[1] && p[1] == c[1]);
                boolean sinRetroceso = (p[0] - a[0]) * (c[0] - p[0]) >= 0 && (p[1] - a[1]) * (c[1] - p[1]) >= 0;
                if (mismaRecta && sinRetroceso) continue;
            }
            if (!comprimida.isEmpty()) {
                List<Double> u = comprimida.get(comprimida.size() - 1);
                if (u.get(0) == redondear(p[0]) && u.get(1) == redondear(p[1])) continue;
            }
            comprimida.add(List.of(redondear(p[0]), redondear(p[1])));
        }
        return comprimida;
    }

    private static Map<String, Object> metricas(SimulationEngine m) {
        int enRuta = 0, pendientes = 0;
        for (PedidoSim p : m.pedidos.values()) {
            if (p.estado == PedidoSim.Estado.EN_RUTA) enRuta++;
            else if (p.estado == PedidoSim.Estado.PENDIENTE || p.estado == PedidoSim.Estado.PLANIFICADO) pendientes++;
        }
        Map<String, Integer> flota = new LinkedHashMap<>();
        flota.put("auto", 0);
        flota.put("moto", 0);
        flota.put("bicicleta", 0);
        int averiados = 0, enMovimiento = 0, enParada = 0, enMantenimiento = 0;
        for (VehiculoSim v : m.vehiculos) {
            String clave = v.tipo == VehicleType.AUTO ? "auto" : v.tipo == VehicleType.MOTO ? "moto" : "bicicleta";
            if (!v.deBaja) flota.merge(clave, 1, Integer::sum); // las dadas de baja ya no cuentan en la flota
            if (v.estado == VehiculoSim.Estado.AVERIADO) averiados++;
            if (m.enParada(v)) enParada++;
            if (v.estado == VehiculoSim.Estado.MANTENIMIENTO) enMantenimiento++;
            if (v.estado != VehiculoSim.Estado.LIBRE && v.estado != VehiculoSim.Estado.AVERIADO && v.estado != VehiculoSim.Estado.MANTENIMIENTO) enMovimiento++;
        }
        Map<String, Object> mm = new LinkedHashMap<>();
        // Por pedido del cliente (los lotes de un pedido fraccionado cuentan como uno); lotesTotal cuenta cada lote.
        SimulationEngine.ConteoPedidos conteo = m.conteoPedidos();
        mm.put("pedidosTotal", conteo.total());
        mm.put("entregados", conteo.entregados());
        mm.put("enRuta", conteo.enRuta());
        mm.put("pendientes", conteo.pendientes());
        mm.put("atrasados", conteo.atrasados());
        mm.put("lotesTotal", m.pedidos.size());
        mm.put("lotesEnRuta", enRuta);
        mm.put("lotesPendientes", pendientes);
        mm.put("costoTotal", Math.round(m.costoTotal * 100) / 100.0);
        mm.put("distanciaKm", Math.round(m.distanciaTotal * 10) / 10.0);
        mm.put("flota", flota);
        mm.put("vehiculosOperando", enMovimiento);
        mm.put("vehiculosAveriados", averiados);
        mm.put("vehiculosEnParada", enParada);
        mm.put("vehiculosEnMantenimiento", enMantenimiento);
        mm.put("desviosPorUrgencia", m.desvios);
        mm.put("pedidosPorIngresar", m.pedidosPorIngresar());
        return mm;
    }

    private static Map<String, Object> planificacion(SimulationEngine m) {
        Map<String, Object> pm = new LinkedHashMap<>();
        pm.put("algoritmo", m.algoritmo.nombre());
        pm.put("enCurso", m.planificando());
        pm.put("ejecuciones", m.planificaciones);
        PlanResultado ultimo = m.ultimoPlan;
        if (ultimo != null) {
            int asignados = ultimo.rutas().values().stream().mapToInt(List::size).sum();
            pm.put("ultima", SimTime.formato(ultimo.planificadoEnHoras()));
            pm.put("duracionMs", ultimo.duracionMs());
            pm.put("pedidosAsignados", asignados);
            pm.put("noAsignados", ultimo.noAsignados().size());
        }
        return pm;
    }

    private static Map<String, Object> resumen(SimulationEngine m) {
        int noAsignados = 0;
        for (PedidoSim p : m.pedidos.values()) if (p.estado == PedidoSim.Estado.PENDIENTE) noAsignados++;
        SimulationEngine.ConteoPedidos conteo = m.conteoPedidos();
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("pedidosTotal", conteo.total());
        r.put("entregados", conteo.entregados());
        r.put("atrasados", conteo.atrasados());
        r.put("noAsignados", noAsignados);
        r.put("costoTotal", Math.round(m.costoTotal * 100) / 100.0);
        r.put("distanciaKm", Math.round(m.distanciaTotal * 10) / 10.0);
        r.put("cumplimientoPct", conteo.cumplimientoPct());
        r.put("simTimeFinal", SimTime.formato(m.ahora));
        return r;
    }

    private static String tipo(VehicleType t) {
        return t == VehicleType.AUTO ? "AUTO" : t == VehicleType.MOTO ? "MOTO" : "BICICLETA";
    }

    private static String peor(String a, String b) {
        int ra = "ROJO".equals(a) ? 2 : "AMBAR".equals(a) ? 1 : 0;
        int rb = "ROJO".equals(b) ? 2 : "AMBAR".equals(b) ? 1 : 0;
        return ra >= rb ? a : b;
    }

    private static double redondear(double v) {
        return Math.round(v * 1000) / 1000.0;
    }
}
