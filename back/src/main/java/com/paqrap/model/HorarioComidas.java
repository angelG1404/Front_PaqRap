package com.paqrap.model;

import java.util.List;

/**
 * Paradas de comida de la flota. Todos los días todas las unidades se detienen:
 * <ul>
 *   <li>Almuerzo de 14:00 a 15:00 (turno 07:00–15:00).</li>
 *   <li>Cena de 19:00 a 20:00 (turno 15:00–23:00).</li>
 * </ul>
 * Durante una parada no avanzan, no descargan (la entrega en curso se pausa y se retoma) y no salen del almacén.
 * El turno de 23:00 no tiene parada.
 * <p>
 * El tiempo se mide en horas desde las 00:00 del día 01 de la corrida (como en el motor y en {@link Route}), así que
 * la hora del día es {@code t mod 24}. Lo usan el motor (movimiento, descarga y ETA) y el planificador (llegadas).
 */
public final class HorarioComidas {

    /** Una parada diaria: empieza a la hora {@code horaInicio} del día y dura {@code duracionHoras}. */
    public record Parada(String tipo, String nombre, double horaInicio, double duracionHoras) {
        public double horaFin() {
            return horaInicio + duracionHoras;
        }
    }

    public static final Parada ALMUERZO = new Parada("ALMUERZO", "Almuerzo", 14.0, 1.0);
    public static final Parada CENA = new Parada("CENA", "Cena", 19.0, 1.0);
    /** Paradas del día, ordenadas por hora y sin solaparse. */
    public static final List<Parada> PARADAS = List.of(ALMUERZO, CENA);

    /** Parada concreta de un día: horas absolutas desde las 00:00 del día 01. */
    public record Ventana(Parada parada, double inicio, double fin) {
    }

    private static final double EPS = 1e-9;
    private static final double TOTAL_PARADAS = PARADAS.stream().mapToDouble(Parada::duracionHoras).sum();
    private static final double TRABAJO_POR_DIA = 24 - TOTAL_PARADAS;

    private HorarioComidas() {
    }

    /** Parada en curso en {@code t} (incluye la hora de inicio en punto y excluye la de fin); null si no hay. */
    public static Ventana enCurso(double t) {
        double dia = Math.floor(t / 24) * 24;
        for (Parada p : PARADAS) {
            double ini = dia + p.horaInicio();
            if (t >= ini - EPS && t < ini + p.duracionHoras() - EPS) return new Ventana(p, ini, ini + p.duracionHoras());
        }
        return null;
    }

    /** {@code true} si en {@code t} la flota está detenida por una comida. */
    public static boolean enParada(double t) {
        return enCurso(t) != null;
    }

    /** Si {@code t} cae en una parada, la hora en que termina; si no, el mismo {@code t}. */
    public static double finSiEnParada(double t) {
        Ventana v = enCurso(t);
        return v == null ? t : v.fin();
    }

    /** Primera parada que empieza en {@code t} o después (si {@code t} ya está dentro de una, la siguiente). */
    public static Ventana proxima(double t) {
        double desde = finSiEnParada(t); // dentro de una parada, se busca la que sigue
        double dia = Math.floor(desde / 24) * 24;
        for (int d = 0; d < 2; d++) {
            for (Parada p : PARADAS) {
                double ini = dia + d * 24 + p.horaInicio();
                if (ini >= desde - EPS) return new Ventana(p, ini, ini + p.duracionHoras());
            }
        }
        throw new IllegalStateException("Sin paradas configuradas");
    }

    /** La parada en curso o, si no hay una, la próxima. */
    public static Ventana actualOProxima(double t) {
        Ventana v = enCurso(t);
        return v != null ? v : proxima(t);
    }

    /**
     * Hora en que termina una actividad de {@code horasTrabajo} (viaje o descarga) que empieza en {@code t}, sin contar
     * las paradas: si atraviesa una, se detiene al empezar y sigue al terminar. Una actividad que termina justo al
     * empezar una parada no se alarga; una de duración cero que empieza en plena parada termina al acabar esta.
     * Cálculo en O(1): un tiempo de viaje infinito (destino inalcanzable) sigue siendo infinito.
     */
    public static double sumarHorasDeTrabajo(double t, double horasTrabajo) {
        if (Double.isNaN(horasTrabajo) || horasTrabajo >= 1e9) return t + horasTrabajo;
        if (horasTrabajo <= 0) return finSiEnParada(t);
        return Math.max(finSiEnParada(t), instanteConTrabajo(trabajoAcumulado(t) + horasTrabajo));
    }

    /** Horas de trabajo (fuera de las paradas) entre {@code t0} y {@code t1}. */
    public static double horasDeTrabajo(double t0, double t1) {
        if (!(t1 > t0)) return 0;
        if (t1 - t0 >= 1e9) return t1 - t0;
        return Math.max(0, trabajoAcumulado(t1) - trabajoAcumulado(t0));
    }

    /** Horas de trabajo desde las 00:00 del día 01 hasta {@code t} (las paradas no cuentan). */
    private static double trabajoAcumulado(double t) {
        double dia = Math.floor(t / 24);
        double hora = t - dia * 24;
        double detenido = 0;
        for (Parada p : PARADAS) detenido += Math.min(Math.max(hora - p.horaInicio(), 0), p.duracionHoras());
        return dia * TRABAJO_POR_DIA + hora - detenido;
    }

    /** Primer instante en que el trabajo acumulado llega a {@code trabajo} (inversa de {@link #trabajoAcumulado}). */
    private static double instanteConTrabajo(double trabajo) {
        double dia = Math.floor(trabajo / TRABAJO_POR_DIA);
        double resto = trabajo - dia * TRABAJO_POR_DIA;
        double detenidoAntes = 0;
        for (Parada p : PARADAS) {
            if (resto <= p.horaInicio() - detenidoAntes + EPS) break;
            detenidoAntes += p.duracionHoras();
        }
        return dia * 24 + resto + detenidoAntes;
    }
}
