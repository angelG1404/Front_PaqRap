package com.paqrap.web.rest;

import com.paqrap.config.ConfiguracionCorrida;
import com.paqrap.config.ScenarioDefaults;
import com.paqrap.ingesta.ArchivoBloqueosStore;
import com.paqrap.ingesta.ArchivoMantenimientoStore;
import com.paqrap.ingesta.ArchivoPedidosStore;
import com.paqrap.model.Order;
import com.paqrap.simulacion.Corrida;
import com.paqrap.simulacion.ScenarioRunner;
import com.paqrap.simulacion.SnapshotMapper;
import com.paqrap.web.dto.ArchivoSubidoDto;
import com.paqrap.web.dto.EscenarioActivoDto;
import com.paqrap.web.dto.ErrorDto;
import com.paqrap.web.dto.ParametrosCorridaDto;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;

@RestController
@RequestMapping("/api/escenarios")
public class EscenarioController {

    @Autowired
    private ScenarioRunner scenarioRunner;

    @Autowired
    private ArchivoPedidosStore archivoStore;

    @Autowired
    private ArchivoBloqueosStore bloqueosStore;

    @Autowired
    private ArchivoMantenimientoStore mantenimientoStore;

    @PostMapping("/{tipo}/iniciar")
    public ResponseEntity<?> iniciarEscenario(@PathVariable String tipo, @RequestBody ParametrosCorridaDto params) {
        try {
            List<Order> pedidos = List.of();
            java.time.YearMonth mesPedidos = null;
            if (params.getArchivoPedidosId() != null) {
                mesPedidos = archivoStore.mes(params.getArchivoPedidosId());
                pedidos = archivoStore.obtener(params.getArchivoPedidosId());
                if (pedidos == null) return error(HttpStatus.NOT_FOUND, "NOT_FOUND", "El archivo de pedidos ya no está disponible; súbelo de nuevo.");
            }
            List<String> bloqueos = List.of();
            if (params.getArchivoBloqueosId() != null) {
                bloqueos = bloqueosStore.obtener(params.getArchivoBloqueosId());
                if (bloqueos == null) return error(HttpStatus.NOT_FOUND, "NOT_FOUND", "El archivo de bloqueos ya no está disponible; súbelo de nuevo.");
            }
            List<String> mantenimientos = List.of();
            if (params.getArchivoMantenimientoId() != null) {
                mantenimientos = mantenimientoStore.obtener(params.getArchivoMantenimientoId());
                if (mantenimientos == null) return error(HttpStatus.NOT_FOUND, "NOT_FOUND", "El archivo de mantenimiento ya no está disponible; súbelo de nuevo.");
            }
            Corrida corrida = scenarioRunner.iniciarCorrida(tipo, params, pedidos, mesPedidos, bloqueos, mantenimientos);
            return ResponseEntity.ok(new EscenarioActivoDto(corrida.getRunId(), corrida.getEscenario(), corrida.getEstado(), corrida.getTopic()));
        } catch (IllegalStateException e) {
            return error(HttpStatus.CONFLICT, "CONFLICT", e.getMessage());
        } catch (Exception e) {
            return error(HttpStatus.BAD_REQUEST, "BAD_REQUEST", e.getMessage());
        }
    }

    @GetMapping("/activos")
    public ResponseEntity<List<EscenarioActivoDto>> getActivos() {
        return ResponseEntity.ok(scenarioRunner.getActivos());
    }

    @GetMapping("/{runId}/estado")
    public ResponseEntity<?> getEstado(@PathVariable String runId) {
        Corrida c = scenarioRunner.getByRunId(runId);
        if (c == null) return error(HttpStatus.NOT_FOUND, "NOT_FOUND", "Corrida no encontrada");
        return ResponseEntity.ok(SnapshotMapper.map(c));
    }

    @PostMapping("/{runId}/detener")
    public ResponseEntity<?> detener(@PathVariable String runId) {
        Corrida c = scenarioRunner.detener(runId);
        if (c == null) return error(HttpStatus.NOT_FOUND, "NOT_FOUND", "Corrida no encontrada");
        return ResponseEntity.ok(new EscenarioActivoDto(c.getRunId(), c.getEscenario(), c.getEstado(), c.getTopic()));
    }

    /** Velocidad de una simulación en curso: { "factor": 160 | 245 | 330 | 415 | 500 }. Responde con el snapshot actualizado. */
    @PutMapping("/{runId}/velocidad")
    public ResponseEntity<?> cambiarVelocidad(@PathVariable String runId, @RequestBody Map<String, Object> body) {
        try {
            int factor = (int) Math.round(Double.parseDouble(String.valueOf(body.get("factor"))));
            Corrida c = scenarioRunner.cambiarVelocidad(runId, factor);
            if (c == null) return error(HttpStatus.NOT_FOUND, "NOT_FOUND", "Corrida no encontrada");
            return ResponseEntity.ok(SnapshotMapper.map(c));
        } catch (IllegalStateException e) {
            return error(HttpStatus.CONFLICT, "CONFLICT", e.getMessage());
        } catch (Exception e) {
            return error(HttpStatus.BAD_REQUEST, "BAD_REQUEST", e.getMessage());
        }
    }

    /** Avería en caliente: { "vehiculoId": "TA01", "tipo": 1 | 2 | 3 }. Sus pedidos pendientes se reasignan. */
    @PostMapping("/{runId}/averias")
    public ResponseEntity<?> registrarAveria(@PathVariable String runId, @RequestBody Map<String, Object> body) {
        Corrida c = scenarioRunner.getByRunId(runId);
        if (c == null) return error(HttpStatus.NOT_FOUND, "NOT_FOUND", "Corrida no encontrada");
        try {
            String vehiculoId = String.valueOf(body.get("vehiculoId")).trim();
            int tipo = Integer.parseInt(String.valueOf(body.get("tipo")));
            return ResponseEntity.status(HttpStatus.CREATED).body(c.getMotor().registrarAveria(vehiculoId, tipo));
        } catch (NoSuchElementException e) {
            return error(HttpStatus.NOT_FOUND, "NOT_FOUND", e.getMessage());
        } catch (IllegalStateException e) {
            return error(HttpStatus.CONFLICT, "CONFLICT", e.getMessage());
        } catch (Exception e) {
            return error(HttpStatus.BAD_REQUEST, "BAD_REQUEST", "Avería inválida: " + e.getMessage());
        }
    }

    /**
     * Actividad de un almacén en las últimas {@code horas} horas simuladas (por defecto 4): envíos despachados,
     * paquetes entregados y lo que sigue en tránsito, con el detalle de cada pedido.
     */
    @GetMapping("/{runId}/almacenes/{almacenId}/actividad")
    public ResponseEntity<?> actividadAlmacen(@PathVariable String runId, @PathVariable String almacenId,
                                              @RequestParam(value = "horas", required = false) Double horas) {
        Corrida c = scenarioRunner.getByRunId(runId);
        if (c == null) return error(HttpStatus.NOT_FOUND, "NOT_FOUND", "Corrida no encontrada");
        double ventana = horas == null ? ScenarioDefaults.VENTANA_ACTIVIDAD_HORAS : horas;
        if (!(ventana > 0 && ventana <= 72)) return error(HttpStatus.BAD_REQUEST, "BAD_REQUEST", "La ventana debe estar entre 0 y 72 horas.");
        try {
            return ResponseEntity.ok(c.getMotor().actividadAlmacen(almacenId, ventana));
        } catch (NoSuchElementException e) {
            return error(HttpStatus.NOT_FOUND, "NOT_FOUND", e.getMessage());
        }
    }

    /** Configuración vigente de la corrida: reglas de avería, almacenes y capacidades de unidad. */
    @GetMapping("/{runId}/configuracion")
    public ResponseEntity<?> getConfiguracion(@PathVariable String runId) {
        Corrida c = scenarioRunner.getByRunId(runId);
        if (c == null) return error(HttpStatus.NOT_FOUND, "NOT_FOUND", "Corrida no encontrada");
        return ResponseEntity.ok(c.getMotor().configuracion());
    }

    /**
     * Modifica la configuración de una corrida en curso. El cuerpo es parcial: solo se cambia lo que se envía.
     * Devuelve la configuración resultante; 400 si algún valor está fuera de rango.
     */
    @PutMapping("/{runId}/configuracion")
    public ResponseEntity<?> actualizarConfiguracion(@PathVariable String runId, @RequestBody ConfiguracionCorrida parcial) {
        Corrida c = scenarioRunner.getByRunId(runId);
        if (c == null) return error(HttpStatus.NOT_FOUND, "NOT_FOUND", "Corrida no encontrada");
        if (!c.getMotor().enCurso()) return error(HttpStatus.CONFLICT, "CONFLICT", "La corrida ya terminó.");
        try {
            return ResponseEntity.ok(c.getMotor().aplicarConfiguracion(parcial));
        } catch (IllegalArgumentException e) {
            return error(HttpStatus.BAD_REQUEST, "BAD_REQUEST", e.getMessage());
        }
    }

    /** Lista de averías de la corrida (activas y resueltas), de la más reciente a la más antigua. */
    @GetMapping("/{runId}/averias")
    public ResponseEntity<?> listarAverias(@PathVariable String runId) {
        Corrida c = scenarioRunner.getByRunId(runId);
        if (c == null) return error(HttpStatus.NOT_FOUND, "NOT_FOUND", "Corrida no encontrada");
        return ResponseEntity.ok(c.getMotor().listarAverias());
    }

    /** Carga un archivo de bloqueos en una corrida en curso (tiempos relativos al día 01 de la corrida). */
    @PostMapping("/{runId}/bloqueos")
    public ResponseEntity<?> cargarBloqueos(@PathVariable String runId, @RequestParam("file") MultipartFile file) {
        Corrida c = scenarioRunner.getByRunId(runId);
        if (c == null) return error(HttpStatus.NOT_FOUND, "NOT_FOUND", "Corrida no encontrada");
        if (!c.getMotor().enCurso()) return error(HttpStatus.CONFLICT, "CONFLICT", "La corrida ya terminó.");
        List<String> validas = new ArrayList<>();
        List<ArchivoSubidoDto.ErrorItem> errores = new ArrayList<>();
        ArchivoController.leerLineas(file, errores, (linea, numero) -> {
            String problema = ArchivoController.validarBloqueo(linea);
            if (problema == null) validas.add(linea);
            else errores.add(new ArchivoSubidoDto.ErrorItem(numero, problema));
        });
        int agregados = validas.isEmpty() ? 0 : scenarioRunner.agregarBloqueos(c.getMotor(), validas);
        return ResponseEntity.ok(new ArchivoSubidoDto(runId, agregados, errores));
    }

    /** Unidades por tipo de la flota vigente de la corrida. */
    @GetMapping("/{runId}/flota")
    public ResponseEntity<?> getFlota(@PathVariable String runId) {
        Corrida c = scenarioRunner.getByRunId(runId);
        if (c == null) return error(HttpStatus.NOT_FOUND, "NOT_FOUND", "Corrida no encontrada");
        return ResponseEntity.ok(c.getMotor().flotaActual());
    }

    /**
     * Operación diaria: cambia en vivo la cantidad de unidades por tipo ({@code {auto, moto, bicicleta}}, parcial). Las
     * nuevas aparecen en el almacén central; las que sobran se retiran al quedar libres.
     */
    @PutMapping("/{runId}/flota")
    public ResponseEntity<?> ajustarFlota(@PathVariable String runId, @RequestBody Map<String, Integer> flota) {
        Corrida c = scenarioRunner.getByRunId(runId);
        if (c == null) return error(HttpStatus.NOT_FOUND, "NOT_FOUND", "Corrida no encontrada");
        if (!"DIARIO".equals(c.getEscenario())) return error(HttpStatus.CONFLICT, "CONFLICT", "La flota solo se cambia en vivo en la operación diaria.");
        if (!c.getMotor().enCurso()) return error(HttpStatus.CONFLICT, "CONFLICT", "La operación diaria no está en curso.");
        try {
            return ResponseEntity.ok(c.getMotor().ajustarFlota(flota));
        } catch (IllegalArgumentException e) {
            return error(HttpStatus.BAD_REQUEST, "BAD_REQUEST", e.getMessage());
        }
    }

    /**
     * Carga un archivo de pedidos en la operación diaria, con el mismo formato que los archivos de ventas
     * ({@code ##d##h##m:posX,posY,cIdCliente,qq,hl}). El día es un día del mes del nombre {@code ventasAAAAMM} o, si el
     * nombre no lo indica, del mes en curso. Los registros cuyo momento ya pasó entran ahora (su plazo corre desde
     * ahora); los futuros quedan programados para su hora. También se acepta la línea sin la hora
     * ({@code posX,posY,cIdCliente,qq,hl}): el pedido entra en este momento.
     */
    @PostMapping("/{runId}/pedidos")
    public ResponseEntity<?> cargarPedidos(@PathVariable String runId, @RequestParam("file") MultipartFile file) {
        Corrida c = scenarioRunner.getByRunId(runId);
        if (c == null) return error(HttpStatus.NOT_FOUND, "NOT_FOUND", "Corrida no encontrada");
        if (!"DIARIO".equals(c.getEscenario())) return error(HttpStatus.CONFLICT, "CONFLICT", "La carga de pedidos en vivo es solo para la operación diaria.");
        if (!c.getMotor().enCurso()) return error(HttpStatus.CONFLICT, "CONFLICT", "La operación diaria no está en curso.");
        java.time.YearMonth mesNombre = com.paqrap.ingesta.ArchivoVentas.mesDelNombre(file.getOriginalFilename());
        java.time.YearMonth mes = mesNombre != null ? mesNombre : c.getMotor().mesActual();
        List<Order> pedidos = new ArrayList<>();
        List<ArchivoSubidoDto.ErrorItem> errores = new ArrayList<>();
        ArchivoController.leerLineas(file, errores, (linea, numero) -> {
            boolean sinHora = !linea.matches("(?i)^\\d{1,2}d\\d.*");
            try {
                Order o = new com.paqrap.ingesta.OrderRecordParser(mes).parse(sinHora ? "01d00h00m:" + linea : linea);
                // Sin hora: entra ya (un momento muy anterior a cualquier corrida se registra en este instante).
                pedidos.add(sinHora ? new Order(o.getId(), o.getDestination(), o.getQuantity(), -1e9, o.getMaxDeliveryWindowHours()) : o);
            } catch (Exception e) {
                errores.add(new ArchivoSubidoDto.ErrorItem(numero, e.getMessage().replaceAll(" en línea \\d+", "")));
            }
        });
        Map<String, Integer> r = pedidos.isEmpty() ? Map.of("registrados", 0, "programados", 0)
                : c.getMotor().registrarPedidosArchivo(pedidos, mes);
        Map<String, Object> body = new java.util.LinkedHashMap<>(r);
        body.put("mes", mes.toString());
        body.put("errores", errores);
        return ResponseEntity.ok(body);
    }

    private static ResponseEntity<ErrorDto> error(HttpStatus status, String codigo, String mensaje) {
        return ResponseEntity.status(status).body(new ErrorDto(codigo, mensaje));
    }
}
