package com.paqrap.ingesta;

import com.paqrap.config.ScenarioDefaults;
import com.paqrap.model.*;

import java.time.YearMonth;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Registro de pedido {@code ##d##h##m:posX,posY,cIdCliente,qq,hl} (p. ej. {@code 12d02h08m:2,50,c2834,24,4}).
 * Se aceptan también {@code ;} como separador tras la hora y entre campos, y el prefijo "pos" en las coordenadas
 * ({@code 12d02h08m;pos2;pos50;c2834;24;4}). El día es el día del mes del archivo {@code ventasAAAAMM}: la hora
 * devuelta es {@code (día-1)*24 + hora + min/60} desde el día 1 de ese mes ({@link ArchivoVentas} la ubica en la corrida).
 */
public class OrderRecordParser implements CsvRecordParser<Order> {
    private static final Set<Integer> HORIZONTES_VALIDOS = Set.of(4, 8, 12, 18, 36);
    private static final Pattern REGISTRO = Pattern.compile("^(\\d{1,2})d(\\d{1,3})h(\\d{1,3})m\\s*[:;]\\s*(.+)$", Pattern.CASE_INSENSITIVE);
    private static final Pattern COORDENADA = Pattern.compile("^(?:pos)?(\\d+(?:\\.\\d+)?)$", Pattern.CASE_INSENSITIVE);

    /** Mes del archivo (del nombre ventasAAAAMM) para validar que el día exista; null si no se conoce. */
    private final YearMonth mes;
    private int lineNumber = 0;

    public OrderRecordParser() {
        this(null);
    }

    public OrderRecordParser(YearMonth mes) {
        this.mes = mes;
    }

    @Override
    public Order parse(String line) {
        lineNumber++;
        Matcher m = REGISTRO.matcher(line.trim());
        if (!m.matches()) {
            throw new IllegalArgumentException("Formato inválido en línea " + lineNumber + ". Usa ##d##h##m:posX,posY,cIdCliente,qq,hl.");
        }
        int dia = Integer.parseInt(m.group(1));
        int hora = Integer.parseInt(m.group(2));
        int minuto = Integer.parseInt(m.group(3));
        int diasDelMes = mes != null ? mes.lengthOfMonth() : 31;
        if (dia < 1 || dia > diasDelMes) {
            throw new IllegalArgumentException("Día inválido (" + dia + ")" + (mes != null ? " para " + mes : "") + " en línea " + lineNumber);
        }
        if (hora > 23 || minuto > 59) {
            throw new IllegalArgumentException("Hora inválida (" + hora + "h" + minuto + "m) en línea " + lineNumber);
        }

        String[] data = m.group(4).trim().split("\\s*[,;]\\s*");
        if (data.length != 5) {
            throw new IllegalArgumentException("Formato de datos inválido en línea " + lineNumber + ": se esperan posX, posY, cliente, cantidad y horizonte.");
        }
        double posX = coordenada(data[0]);
        double posY = coordenada(data[1]);
        String idCliente = data[2];
        int cantidad;
        double horizonteHoras;
        try {
            cantidad = Integer.parseInt(data[3]);
            horizonteHoras = Double.parseDouble(data[4]);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Cantidad u horizonte no numéricos en línea " + lineNumber);
        }

        if (idCliente.isEmpty()) {
            throw new IllegalArgumentException("Falta el id de cliente en línea " + lineNumber);
        }
        if (cantidad <= 0) {
            throw new IllegalArgumentException("Cantidad inválida (" + cantidad + ") en línea " + lineNumber);
        }
        if (posX < 0 || posX > ScenarioDefaults.GRID_ANCHO || posY < 0 || posY > ScenarioDefaults.GRID_ALTO) {
            throw new IllegalArgumentException("Coordenadas fuera de la grilla (" + data[0] + "," + data[1] + ") en línea " + lineNumber);
        }
        if (!HORIZONTES_VALIDOS.contains((int) horizonteHoras) || horizonteHoras != Math.floor(horizonteHoras)) {
            throw new IllegalArgumentException("Horizonte inválido (" + data[4] + " h); usa 4, 8, 12, 18 o 36 en línea " + lineNumber);
        }

        double placementTimeHours = (dia - 1) * 24.0 + hora + minuto / 60.0;
        Location destination = new Location(idCliente, idCliente, posX, posY, Location.LocationType.CUSTOMER);
        return new Order("PED-" + lineNumber, destination, cantidad, placementTimeHours, horizonteHoras);
    }

    private double coordenada(String texto) {
        Matcher m = COORDENADA.matcher(texto);
        if (!m.matches()) throw new IllegalArgumentException("Coordenada inválida (" + texto + ") en línea " + lineNumber);
        return Double.parseDouble(m.group(1));
    }
}
