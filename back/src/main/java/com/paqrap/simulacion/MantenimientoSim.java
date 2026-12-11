package com.paqrap.simulacion;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Mantenimiento preventivo programado de una unidad, leído del archivo {@code mant preventivo.m1.m2}
 * (registros {@code aaaammdd:TTNN}). Desde las 00:00 del día indicado la unidad no está disponible durante
 * todo ese día (de 00:00 a 23:59), sea cual sea su tipo. Si a esa hora está en ruta, vuelve de inmediato al
 * almacén central aunque no haya entregado sus pedidos; el planificador evita asignarle rutas que crucen el inicio.
 */
public final class MantenimientoSim {

    enum Estado { PROGRAMADO, EN_CURSO, CUMPLIDO }

    /** El mantenimiento ocupa el día completo: de 00:00 a 23:59 (vuelve al servicio a las 00:00 del día siguiente). */
    static final double HORAS_FUERA_DE_SERVICIO = 24.0;

    private static final Pattern REGISTRO = Pattern.compile("^(\\d{8}):([A-Za-z]{2})(\\d{2})$");
    private static final DateTimeFormatter FECHA = DateTimeFormatter.ofPattern("uuuuMMdd");

    final String id;
    final String vehiculoId;
    final LocalDate fecha;
    /** Horas desde las 00:00 del día 01 de la corrida. */
    final double inicioHoras;
    final double finHoras;
    Estado estado = Estado.PROGRAMADO;
    /** {@code true} si la unidad estaba en ruta a las 00:00 y tuvo que volver sin terminar. */
    boolean retornoForzado;
    /** Pedidos que llevaba y volvieron a pendientes por el retorno forzado. */
    int pedidosDevueltos;

    MantenimientoSim(String id, String vehiculoId, LocalDate fecha, LocalDate diaUno) {
        this.id = id;
        this.vehiculoId = vehiculoId.toUpperCase();
        this.fecha = fecha;
        this.inicioHoras = java.time.temporal.ChronoUnit.DAYS.between(diaUno, fecha) * 24.0;
        this.finHoras = inicioHoras + HORAS_FUERA_DE_SERVICIO;
    }

    boolean activoEn(double t) {
        return t >= inicioHoras - 1e-9 && t < finHoras - 1e-9;
    }

    /** Registro leído del archivo: fecha y unidad. */
    public record Registro(LocalDate fecha, String vehiculoId) {
    }

    /** Lee {@code aaaammdd:TTNN}; lanza {@link IllegalArgumentException} con el motivo si no es válido. */
    public static Registro leer(String linea) {
        Matcher m = REGISTRO.matcher(linea.trim());
        if (!m.matches()) throw new IllegalArgumentException("Formato inválido. Usa aaaammdd:TTNN (p. ej. 20260901:TA01).");
        LocalDate fecha;
        try {
            fecha = LocalDate.parse(m.group(1), FECHA.withResolverStyle(java.time.format.ResolverStyle.STRICT));
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException("Fecha inválida: " + m.group(1) + ".");
        }
        String tipo = m.group(2).toUpperCase();
        if (!tipo.equals("TA") && !tipo.equals("TM") && !tipo.equals("TB")) {
            throw new IllegalArgumentException("Tipo de unidad desconocido: " + tipo + " (usa TA, TM o TB).");
        }
        return new Registro(fecha, tipo + m.group(3));
    }
}
