package com.paqrap.simulacion;

import com.paqrap.model.HorarioComidas;
import com.paqrap.model.VehicleType;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/** Estado vivo de una unidad de la flota: posición (puede ser fraccionaria dentro de un tramo), camino y paradas. */
final class VehiculoSim {

    enum Estado { LIBRE, EN_RUTA, ATENDIENDO, REGRESANDO, AVERIADO, MANTENIMIENTO }

    final String id;
    final VehicleType tipo;
    double x;
    double y;
    Estado estado = Estado.LIBRE;

    /** Almacén donde está estacionada (LIBRE) o el último en el que cargó. */
    AlmacenSim almacen;
    /** Almacén al que se dirige cuando está REGRESANDO. */
    AlmacenSim destinoAlmacen;

    /** Nodos que faltan recorrer en el tramo actual (el primero es el siguiente nodo). */
    final ArrayDeque<int[]> camino = new ArrayDeque<>();
    /** Paradas de la ruta en ejecución; {@code indiceParada} apunta a la actual. */
    List<PedidoSim> paradas = new ArrayList<>();
    int indiceParada;
    /** Pedidos asignados mientras regresa: saldrá con ellos al llegar al almacén. */
    final List<PedidoSim> planPendiente = new ArrayList<>();

    int carga;
    double atendiendoHasta;
    double kmRecorridos;

    int averiaTipo;
    double averiaDesde;
    double averiaHasta;
    /** Hora en que la unidad averiada se remolca al almacén central; negativo si no aplica. */
    double remolqueEn = -1;
    /** Avería en curso (con todos sus atributos); null si la unidad no está averiada. */
    AveriaSim averia;
    /** Rescate que esta unidad está haciendo (va hacia una averiada o transborda sus paquetes); null si ninguno. */
    RescateSim rescate;
    /** Mantenimiento preventivo en curso (incluye el regreso forzado al central); null si no tiene. */
    MantenimientoSim mantenimiento;
    /** Hora de almuerzo de la unidad en cada turno (1 h, fuera de la primera y la última hora del turno). */
    final HorarioComidas comidas;
    /** Dada de baja con la operación en marcha: termina lo que lleva y se retira al quedar libre (no recibe rutas). */
    boolean deBaja;
    /** Desvío por urgencia en curso (dejó su ruta y vuelve a un almacén por pedidos urgentes); null si no. */
    Desvio desvio;

    /**
     * Desvío por urgencia: la unidad interrumpió su ruta (su carga tenía holgura) para volver al almacén {@code almacenId}
     * y salir desde ahí con pedidos urgentes que de otro modo llegarían tarde.
     */
    record Desvio(String almacenId, double desdeHoras, int lotesDevueltos, String urgenteId, double plazoUrgente) {
    }

    VehiculoSim(String id, VehicleType tipo, AlmacenSim almacen) {
        this(id, tipo, almacen, HorarioComidas.porDefecto());
    }

    VehiculoSim(String id, VehicleType tipo, AlmacenSim almacen, HorarioComidas comidas) {
        this.id = id;
        this.comidas = comidas;
        this.tipo = tipo;
        this.almacen = almacen;
        this.x = almacen.x;
        this.y = almacen.y;
    }

    PedidoSim paradaActual() {
        return indiceParada < paradas.size() ? paradas.get(indiceParada) : null;
    }

    double kmRestantesTramo() {
        double km = 0;
        double px = x, py = y;
        for (int[] n : camino) {
            km += Math.abs(n[0] - px) + Math.abs(n[1] - py);
            px = n[0];
            py = n[1];
        }
        return km;
    }

    int nodoX() {
        return (int) Math.round(x);
    }

    int nodoY() {
        return (int) Math.round(y);
    }
}
