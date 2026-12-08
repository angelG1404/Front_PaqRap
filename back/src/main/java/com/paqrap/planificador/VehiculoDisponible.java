package com.paqrap.planificador;

import com.paqrap.model.VehicleType;

/**
 * Vehículo que puede recibir una ruta nueva: está libre en un almacén o regresando a uno.
 * La ruta planificada parte del almacén {@code almacenId} en {@code disponibleDesdeHoras} y debería volver antes de
 * {@code disponibleHastaHoras} (inicio de su próximo mantenimiento preventivo; infinito si no tiene).
 */
public record VehiculoDisponible(String id, VehicleType tipo, String almacenId, int x, int y,
                                 double disponibleDesdeHoras, double disponibleHastaHoras) {

    public VehiculoDisponible(String id, VehicleType tipo, String almacenId, int x, int y, double disponibleDesdeHoras) {
        this(id, tipo, almacenId, x, y, disponibleDesdeHoras, Double.POSITIVE_INFINITY);
    }
}
