package com.paqrap.simulacion;

import com.paqrap.ingesta.OrderRecordParser;
import com.paqrap.model.Order;
import com.paqrap.planificador.AlgorithmSelector;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/** Operación diaria: carga de pedidos desde un archivo con el formato de ventas, con el día como día del mes en curso. */
class OperacionDiariaArchivoTest {

    /** Operación diaria que arrancó el 10/12/2026 a las 00:00 y va en las 15:00. */
    private static SimulationEngine diario() {
        ScenarioConfig config = new ScenarioConfig(ScenarioConfig.DIARIO, 1, 5, 300, 100, 60, 60, 30);
        return new SimulationEngine(config, AlgorithmSelector.seleccionar("GREEDY", 100), new Directo(),
                LocalDate.of(2026, 12, 10).atStartOfDay(), 15.0, null, List.of(), List.of(), null);
    }

    @Test
    void elDiaDelArchivoEsUnDiaDelMesEnCurso() {
        SimulationEngine m = diario();
        assertEquals(YearMonth.of(2026, 12), m.mesActual());
        assertEquals(-9 * 24.0, m.horaInicioDelMes(YearMonth.of(2026, 12)), 1e-9, "el día 1 de diciembre fue 9 días antes");
    }

    @Test
    void losRegistrosPasadosEntranYaYLosFuturosQuedanProgramados() {
        SimulationEngine m = diario();
        OrderRecordParser parser = new OrderRecordParser(YearMonth.of(2026, 12));
        List<Order> archivo = List.of(
                parser.parse("01d00h00m:1,49,c9999,70,4"),   // ya pasó: entra ahora
                parser.parse("10d14h59m:2,49,c9998,70,4"),   // ya pasó: entra ahora
                parser.parse("10d16h00m:3,49,c9997,70,4"));  // futuro: entra a las 16:00
        Map<String, Integer> r = m.registrarPedidosArchivo(archivo, YearMonth.of(2026, 12));
        assertEquals(2, r.get("registrados"));
        assertEquals(1, r.get("programados"));

        assertEquals(2, m.conteoPedidos().total(), "dos pedidos ingresados ya");
        assertTrue(m.pedidos.values().stream().filter(p -> !p.clienteId.equals("c9997"))
                .allMatch(p -> Math.abs(p.registroHoras - 15.0) < 1e-9 && Math.abs(p.deadlineHoras - 19.0) < 1e-9),
                "el plazo de 4 h corre desde el momento de la carga");
        assertTrue(m.pedidos.values().stream().noneMatch(p -> p.clienteId.equals("c9997")));
        for (int i = 0; i < 40; i++) m.tick(1.05 / 40);
        assertTrue(m.pedidos.values().stream().anyMatch(p -> p.clienteId.equals("c9997") && Math.abs(p.registroHoras - 16.0) < 1e-9),
                "el programado entra a las 16:00");
    }

    private static final class Directo extends AbstractExecutorService {
        private boolean cerrado;
        @Override public void execute(Runnable command) { command.run(); }
        @Override public void shutdown() { cerrado = true; }
        @Override public List<Runnable> shutdownNow() { cerrado = true; return List.of(); }
        @Override public boolean isShutdown() { return cerrado; }
        @Override public boolean isTerminated() { return cerrado; }
        @Override public boolean awaitTermination(long timeout, TimeUnit unit) { return true; }
    }
}
