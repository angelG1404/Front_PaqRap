package com.paqrap.ingesta;

import com.paqrap.model.Order;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ArchivoVentasTest {

    @Test
    void elMesSaleDelNombreVentasAAAAMM() {
        assertEquals(YearMonth.of(2026, 12), ArchivoVentas.mesDelNombre("ventas202612.txt"));
        assertEquals(YearMonth.of(2026, 1), ArchivoVentas.mesDelNombre("ventas202601"));
        assertEquals(YearMonth.of(2027, 3), ArchivoVentas.mesDelNombre("C:/datos/Ventas202703.csv"));
        assertEquals(YearMonth.of(2026, 12), ArchivoVentas.mesDelNombre("ventas.202612.txt"), "con punto, como el archivo de referencia");
        assertEquals(YearMonth.of(2026, 12), ArchivoVentas.mesDelNombre("ventas_2026-12.txt"));
        assertNull(ArchivoVentas.mesDelNombre("ventas.txt"));
        assertNull(ArchivoVentas.mesDelNombre("ventas202613.txt"), "mes 13 no existe");
        assertNull(ArchivoVentas.mesDelNombre("ventas2026123.txt"));
    }

    @Test
    void aceptaElRegistroConDosPuntosOPuntoYComa() {
        OrderRecordParser p = new OrderRecordParser(YearMonth.of(2026, 12));
        Order a = p.parse("12d02h08m:2,50,c2834,24,4");
        assertEquals(11 * 24 + 2 + 8 / 60.0, a.getPlacementTimeHours(), 1e-9, "día 12 a las 02:08 desde el día 1 del mes");
        assertEquals(2, a.getDestination().getX(), 1e-9);
        assertEquals(50, a.getDestination().getY(), 1e-9);
        assertEquals(24, a.getQuantity());
        assertEquals(4, a.getMaxDeliveryWindowHours(), 1e-9);
        assertEquals("c2834", a.getDestination().getId());

        Order b = p.parse("12d02h08m;pos2;pos50;c2834;24;4");
        assertEquals(a.getPlacementTimeHours(), b.getPlacementTimeHours(), 1e-9);
        assertEquals(2, b.getDestination().getX(), 1e-9);
        assertEquals(50, b.getDestination().getY(), 1e-9);

        assertThrows(IllegalArgumentException.class, () -> new OrderRecordParser(YearMonth.of(2026, 11)).parse("31d00h00m:2,50,c1,1,4"),
                "noviembre no tiene día 31");
        assertThrows(IllegalArgumentException.class, () -> p.parse("12d25h00m:2,50,c1,1,4"), "hora inválida");
        assertThrows(IllegalArgumentException.class, () -> p.parse("12d02h08m:2,50,c1,1,5"), "horizonte inválido");
    }

    @Test
    void losPedidosAparecenEnSuFechaRealDesdeElInicioDeLaCorrida() {
        OrderRecordParser p = new OrderRecordParser(YearMonth.of(2026, 12));
        List<Order> mes = List.of(p.parse("05d10h00m:2,50,c1,3,4"), p.parse("12d02h08m:2,50,c2834,24,4"), p.parse("13d00h00m:2,50,c2,3,4"));
        // La corrida empieza el 08/12/2026 a las 06:00: el pedido del día 5 ya pasó y se descarta.
        List<Order> enCorrida = ArchivoVentas.enLaCorrida(mes, YearMonth.of(2026, 12), LocalDate.of(2026, 12, 8).atStartOfDay(), 6.0);
        assertEquals(2, enCorrida.size());
        assertEquals(4 * 24 + 2 + 8 / 60.0, enCorrida.get(0).getPlacementTimeHours(), 1e-9, "12/12 02:08 = 4 días y 2:08 h después del 08/12 00:00");
        assertEquals(5 * 24, enCorrida.get(1).getPlacementTimeHours(), 1e-9);
        assertEquals(4 * 24 + 2 + 8 / 60.0 + 4, enCorrida.get(0).getDeadlineHours(), 1e-9);
    }
}
