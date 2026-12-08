package com.paqrap.ingesta;

import com.paqrap.model.Order;

import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Archivo de pedidos {@code ventasAAAAMM} (p. ej. {@code ventas202612.txt} = diciembre de 2026). Cada registro trae el
 * día del mes, así que un pedido {@code 12d02h08m} de ese archivo aparece el 12 de diciembre de 2026 a las 02:08.
 */
public final class ArchivoVentas {

    /** Admite un separador opcional: ventas202612, ventas.202612, ventas_2026-12… */
    private static final Pattern NOMBRE = Pattern.compile("(?i)ventas[._\\- ]?(\\d{4})[._\\- ]?(\\d{2})(?!\\d)");

    private ArchivoVentas() {
    }

    /** Año y mes del nombre {@code ventasAAAAMM}; null si el nombre no sigue ese formato. */
    public static YearMonth mesDelNombre(String nombreArchivo) {
        if (nombreArchivo == null) return null;
        Matcher m = NOMBRE.matcher(nombreArchivo);
        if (!m.find()) return null;
        int anio = Integer.parseInt(m.group(1));
        int mes = Integer.parseInt(m.group(2));
        if (mes < 1 || mes > 12) return null;
        return YearMonth.of(anio, mes);
    }

    /**
     * Ubica los pedidos del mes en el tiempo de la corrida (horas desde las 00:00 de {@code fechaBase}) y descarta los
     * registrados antes del inicio: la corrida empieza en su fecha y hora y desde ahí van apareciendo los pedidos.
     */
    public static List<Order> enLaCorrida(List<Order> pedidosDelMes, YearMonth mes, LocalDateTime fechaBase, double inicioHoras) {
        double desplazamiento = ChronoUnit.MINUTES.between(fechaBase, mes.atDay(1).atStartOfDay()) / 60.0;
        List<Order> resultado = new ArrayList<>();
        for (Order o : pedidosDelMes) {
            double registro = o.getPlacementTimeHours() + desplazamiento;
            if (registro < inicioHoras - 1e-9) continue;
            resultado.add(new Order(o.getId(), o.getDestination(), o.getQuantity(), registro, o.getMaxDeliveryWindowHours()));
        }
        return resultado;
    }
}
