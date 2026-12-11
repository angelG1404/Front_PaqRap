package com.paqrap.planificador;

import com.paqrap.model.HorarioComidas;
import com.paqrap.model.VehicleType;

/**
 * Vehículo que puede recibir una ruta nueva: está libre en un almacén, regresando a uno o terminando su reparto.
 * La ruta planificada parte del almacén {@code almacenId} en {@code disponibleDesdeHoras} y debería volver antes de
 * {@code disponibleHastaHoras} (inicio de su próximo mantenimiento preventivo; infinito si no tiene).
 * {@code comidas} es una copia del horario de almuerzo de la unidad: si ya almorzó en este turno y, si no, cuándo lo hará.
 */
public record VehiculoDisponible(String id, VehicleType tipo, String almacenId, int x, int y,
                                 double disponibleDesdeHoras, double disponibleHastaHoras, HorarioComidas comidas) {

    public VehiculoDisponible {
        if (comidas == null) comidas = HorarioComidas.porDefecto();
    }

    public VehiculoDisponible(String id, VehicleType tipo, String almacenId, int x, int y,
                              double disponibleDesdeHoras, double disponibleHastaHoras) {
        this(id, tipo, almacenId, x, y, disponibleDesdeHoras, disponibleHastaHoras, null);
    }

    public VehiculoDisponible(String id, VehicleType tipo, String almacenId, int x, int y, double disponibleDesdeHoras) {
        this(id, tipo, almacenId, x, y, disponibleDesdeHoras, Double.POSITIVE_INFINITY, null);
    }
}
