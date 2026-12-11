package com.paqrap.model;

import java.util.HashMap;
import java.util.Map;

/**
 * Hora de almuerzo de UNA unidad. No hay un horario común a toda la flota: en cada turno (07:00–15:00, 15:00–23:00 y
 * 23:00–07:00) cada unidad se detiene una hora para almorzar, en cualquier momento del turno salvo su primera y su
 * última hora. El almuerzo empieza, entonces, entre {@code inicioTurno + 1} y {@code inicioTurno + 6}
 * (de 08:00 a 13:00 en el turno de las 07:00).
 * <p>
 * Cada unidad tiene su propia hora de almuerzo en el turno ({@code ranura} 0–5, escalonada en la flota): su
 * <b>hora límite</b> ({@link #inicioLimite}) va de la última hora permitida (ranura 0) a la primera (ranura 5), así
 * las unidades ocupadas no se detienen todas a la vez. Cuándo almuerza lo decide la operación, y el planificador lo
 * considera:
 * <ul>
 *   <li>Si queda libre en el almacén, sin ruta asignada, desde su hora preferida ({@link #inicioPreferido}) y antes de
 *       su hora límite, almuerza de inmediato: aprovecha un tiempo en que no tiene nada que hacer.</li>
 *   <li>Si a su hora límite aún no almorzó (estuvo ocupada), almuerza ahí, donde esté: detiene el viaje o la descarga
 *       y luego sigue.</li>
 * </ul>
 * Durante su almuerzo la unidad no avanza, no descarga (la entrega en curso se pausa y se retoma) y no sale del almacén.
 * El tiempo se mide en horas desde las 00:00 del día 01 de la corrida (como en el motor y en {@link Route}).
 * <p>
 * El motor modifica el horario de su unidad ({@link #almorzarAhora}); el planificador recibe una {@link #copia()}.
 */
public final class HorarioComidas {

    public static final double DURACION_HORAS = 1.0;
    public static final double HORAS_TURNO = 8.0;
    /** Los turnos empiezan a las 07:00, 15:00 y 23:00. */
    public static final double INICIO_PRIMER_TURNO = 7.0;
    /** Primera y última hora del turno: no se puede almorzar en ellas. */
    public static final double MARGEN_TURNO_HORAS = 1.0;
    /** Horas de inicio posibles por turno (inicio + 1 … inicio + 6). */
    public static final int RANURAS = (int) Math.round(HORAS_TURNO - 2 * MARGEN_TURNO_HORAS - DURACION_HORAS) + 1;

    private static final double EPS = 1e-9;

    /** Almuerzo concreto: horas absolutas. {@code decidido} = ya empezó o ya se fijó (no es el previsto por defecto). */
    public record Ventana(double inicio, double fin, boolean decidido) {
    }

    /** Horario neutro (para pruebas o código sin unidad concreta): si está ocupada, almuerza a la última hora permitida (ranura 0). */
    public static HorarioComidas porDefecto() {
        return new HorarioComidas(0);
    }

    private final int ranura;
    /** Turno → hora en que empezó su almuerzo en el almacén (o en que se dio por almorzada al iniciar la corrida). */
    private final Map<Integer, Double> inicioDecidido;

    public HorarioComidas(int ranura) {
        this(ranura, new HashMap<>());
    }

    private HorarioComidas(int ranura, Map<Integer, Double> inicioDecidido) {
        this.ranura = Math.floorMod(ranura, RANURAS);
        this.inicioDecidido = inicioDecidido;
    }

    /** Copia independiente (el planificador trabaja sobre esta mientras el motor sigue modificando la original). */
    public HorarioComidas copia() {
        return new HorarioComidas(ranura, new HashMap<>(inicioDecidido));
    }

    public int ranura() {
        return ranura;
    }

    // ------------------------------------------------------------------------------------------------
    // Turnos
    // ------------------------------------------------------------------------------------------------

    /** Turno que contiene {@code t} (el 0 empieza a las 07:00 del día 01; el -1, a las 23:00 del día anterior). */
    public static int turno(double t) {
        return (int) Math.floor((t - INICIO_PRIMER_TURNO + EPS) / HORAS_TURNO);
    }

    public static double inicioTurno(int turno) {
        return INICIO_PRIMER_TURNO + HORAS_TURNO * turno;
    }

    /** Primera hora a la que se puede empezar a almorzar en el turno. */
    public static double primerInicio(int turno) {
        return inicioTurno(turno) + MARGEN_TURNO_HORAS;
    }

    /** Última hora a la que se puede empezar a almorzar en el turno (termina justo al empezar la última hora). */
    public static double ultimoInicio(int turno) {
        return inicioTurno(turno) + HORAS_TURNO - MARGEN_TURNO_HORAS - DURACION_HORAS;
    }

    /**
     * Hora límite de la unidad en el turno: si a esta hora aún no almorzó, almuerza donde esté. Escalonada en toda la
     * ventana permitida: ranura 0 a la última hora (inicio + 6), ranura 5 a la primera (inicio + 1).
     */
    public double inicioLimite(int turno) {
        return ultimoInicio(turno) - ranura;
    }

    /**
     * Desde esta hora la unidad almuerza si está libre en el almacén (y hasta su hora límite). Se escalona en sentido
     * contrario a la hora límite, para que las unidades libres tampoco almuercen todas a la vez.
     */
    public double inicioPreferido(int turno) {
        return Math.min(primerInicio(turno) + ranura, inicioLimite(turno));
    }

    /** Inicio del almuerzo del turno: el que ya se decidió o, si no, su hora límite. */
    public double inicioAlmuerzo(int turno) {
        Double d = inicioDecidido.get(turno);
        return d != null ? d : inicioLimite(turno);
    }

    public Ventana almuerzoDelTurno(int turno) {
        Double d = inicioDecidido.get(turno);
        double ini = d != null ? d : inicioLimite(turno);
        return new Ventana(ini, ini + DURACION_HORAS, d != null);
    }

    // ------------------------------------------------------------------------------------------------
    // Decisiones del motor
    // ------------------------------------------------------------------------------------------------

    /**
     * La unidad está libre en el almacén y sin ruta en {@code t}: si aún no almorzó en este turno y ya es su hora
     * preferida (y no pasó la última permitida), empieza a almorzar ahora.
     * @return {@code true} si empezó a almorzar
     */
    public boolean almorzarSiLibre(double t) {
        int s = turno(t);
        if (inicioDecidido.containsKey(s)) return false;
        if (t < inicioPreferido(s) - EPS || t > inicioLimite(s) + EPS) return false;
        almorzarAhora(t);
        return true;
    }

    /**
     * Inicio de la corrida en {@code t}: si a esa hora la unidad ya pasó una hora completa libre desde su hora preferida
     * (estaba en el almacén antes de que empiece la simulación), se da por almorzada en este turno. Así una corrida que
     * empieza a las 13:30 no arranca con toda la flota obligada a almorzar.
     */
    public void considerarAlmorzadoAntesDe(double t) {
        int s = turno(t);
        double pref = inicioPreferido(s);
        if (t >= pref + DURACION_HORAS - EPS) inicioDecidido.putIfAbsent(s, pref);
    }

    /** Fija el almuerzo del turno de {@code t} para que empiece en {@code t} (debe ser una hora permitida). */
    public void almorzarAhora(double t) {
        int s = turno(t);
        double ini = Math.max(primerInicio(s), Math.min(inicioLimite(s), t));
        inicioDecidido.put(s, ini);
    }

    /**
     * Cancela un almuerzo que empezó en {@code desde} o después (la unidad recibió una ruta que el planificador calculó
     * sin contar con ese almuerzo): vuelve a quedar pendiente y, si no se libera antes, almorzará a su hora límite.
     * @return {@code true} si se canceló
     */
    public boolean cancelarAlmuerzoIniciadoDesde(double t, double desde) {
        if (!interrumpible(t)) return false;
        int s = turno(t);
        if (inicioDecidido.get(s) < desde - EPS) return false;
        inicioDecidido.remove(s);
        return true;
    }

    /**
     * {@code true} si en {@code t} la unidad está almorzando en el almacén por estar libre (no a su hora límite
     * permitida): ese almuerzo se puede interrumpir para darle una ruta y queda pendiente para más tarde.
     */
    public boolean interrumpible(double t) {
        int s = turno(t);
        Double d = inicioDecidido.get(s);
        return d != null && d < inicioLimite(s) - EPS && t >= d - EPS && t < d + DURACION_HORAS - EPS;
    }

    /** {@code true} si la unidad ya almorzó (o está almorzando) en el turno de {@code t}. */
    public boolean almorzoEnTurno(double t) {
        int s = turno(t);
        return inicioDecidido.containsKey(s) || t >= inicioLimite(s) - EPS;
    }

    // ------------------------------------------------------------------------------------------------
    // Cálculo de tiempos (motor: movimiento, descarga, ETA; planificador: llegadas)
    // ------------------------------------------------------------------------------------------------

    /** Almuerzo en curso en {@code t} (incluye la hora de inicio y excluye la de fin); null si no hay. */
    public Ventana enCurso(double t) {
        int s = turno(t);
        double ini = inicioAlmuerzo(s);
        if (t >= ini - EPS && t < ini + DURACION_HORAS - EPS) return new Ventana(ini, ini + DURACION_HORAS, inicioDecidido.containsKey(s));
        return null;
    }

    public boolean enParada(double t) {
        return enCurso(t) != null;
    }

    /** Si {@code t} cae en el almuerzo, la hora en que termina; si no, el mismo {@code t}. */
    public double finSiEnParada(double t) {
        Ventana v = enCurso(t);
        return v == null ? t : v.fin();
    }

    /** El almuerzo en curso o, si no hay uno, el próximo (el de este turno si aún no empezó; si no, el del siguiente). */
    public Ventana actualOProximo(double t) {
        Ventana v = enCurso(t);
        if (v != null) return v;
        int s = turno(t);
        Ventana este = almuerzoDelTurno(s);
        return este.inicio() >= t - EPS ? este : almuerzoDelTurno(s + 1);
    }

    /**
     * Hora en que termina una actividad de {@code horasTrabajo} (viaje o descarga) que empieza en {@code t}, sin contar
     * el almuerzo: si lo atraviesa, se detiene al empezar y sigue al terminar. Una actividad que termina justo al empezar
     * el almuerzo no se alarga; una de duración cero que empieza en pleno almuerzo termina al acabar este. Un tiempo de
     * viaje infinito (destino inalcanzable) sigue siendo infinito.
     */
    public double sumarHorasDeTrabajo(double t, double horasTrabajo) {
        if (Double.isNaN(horasTrabajo) || horasTrabajo >= 1e9) return t + horasTrabajo;
        double actual = finSiEnParada(t);
        if (horasTrabajo <= 0) return actual;
        double resta = horasTrabajo;
        int s = turno(actual);
        for (int guarda = 0; guarda < 100_000; guarda++, s++) {
            double ini = inicioAlmuerzo(s);
            double fin = ini + DURACION_HORAS;
            if (fin <= actual + EPS) continue;          // el almuerzo de este turno ya pasó
            if (actual + resta <= ini + EPS) return actual + resta; // termina antes (o justo al empezar) el almuerzo
            resta -= Math.max(0, ini - actual);
            actual = fin;
        }
        return actual + resta;
    }

    /** Horas de trabajo (fuera del almuerzo) entre {@code t0} y {@code t1}. */
    public double horasDeTrabajo(double t0, double t1) {
        if (!(t1 > t0)) return 0;
        if (t1 - t0 >= 1e6) return t1 - t0;
        double detenido = 0;
        for (int s = turno(t0); inicioTurno(s) < t1; s++) {
            double ini = inicioAlmuerzo(s);
            detenido += Math.max(0, Math.min(t1, ini + DURACION_HORAS) - Math.max(t0, ini));
        }
        return Math.max(0, t1 - t0 - detenido);
    }
}
