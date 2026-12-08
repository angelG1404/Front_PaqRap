package com.paqrap.simulacion;

import java.util.List;

/**
 * Único lugar donde se convierte tiempo real en tiempo simulado. Usa el tiempo real transcurrido
 * (no la cantidad de ticks), así una corrida 5D dura lo mismo aunque algún tick se retrase.
 * La velocidad de una simulación se puede cambiar en plena corrida ({@link #cambiarVelocidad}).
 */
public class SimulationClock {

    /** Velocidades que el operador puede elegir durante una simulación (5D o colapso): de x160 a x500. */
    public static final List<Integer> VELOCIDADES_SIMULACION = List.of(160, 245, 330, 415, 500);

    private volatile double speedFactor;
    private long ultimoNanos;
    /** Horas simuladas ya transcurridas a la velocidad anterior y aún no entregadas al motor. */
    private double horasAcumuladas;

    public SimulationClock(double speedFactor) {
        this.speedFactor = speedFactor;
        this.ultimoNanos = System.nanoTime();
    }

    /** Horas simuladas transcurridas desde la llamada anterior. */
    public synchronized double tomarDeltaHoras() {
        double delta = horasAcumuladas + horasDesdeUltimaMarca();
        horasAcumuladas = 0;
        return delta;
    }

    /**
     * Cambia la velocidad desde este instante: lo transcurrido hasta ahora se cuenta a la velocidad anterior,
     * así el reloj simulado no salta hacia adelante ni hacia atrás al cambiarla.
     */
    public synchronized void cambiarVelocidad(double nuevoFactor) {
        if (!(nuevoFactor > 0)) throw new IllegalArgumentException("La velocidad debe ser positiva.");
        horasAcumuladas += horasDesdeUltimaMarca();
        speedFactor = nuevoFactor;
    }

    private double horasDesdeUltimaMarca() {
        long ahora = System.nanoTime();
        double segundosReales = (ahora - ultimoNanos) / 1e9;
        ultimoNanos = ahora;
        return segundosReales * speedFactor / 3600.0;
    }

    public double getSpeedFactor() {
        return speedFactor;
    }
}
