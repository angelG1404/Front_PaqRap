package com.paqrap.simulacion;

import java.util.ArrayList;
import java.util.List;

/**
 * Rescate de los paquetes que una unidad llevaba a bordo cuando se averió: otra unidad con espacio va al lugar de
 * la avería, los transborda y continúa con esos pedidos (junto con los suyos). Si ninguna unidad tiene espacio para
 * todos, los pedidos se reparten en varios rescates.
 */
final class RescateSim {

    enum Estado {
        /** Aún no hay una unidad con espacio: se reintenta en cada tick. */
        SIN_UNIDAD,
        /** La unidad rescatadora va hacia la unidad averiada. */
        EN_CAMINO,
        /** Pasando los paquetes de una unidad a otra. */
        TRANSBORDANDO,
        /** Paquetes ya a bordo de la rescatadora, que sigue con los pedidos. */
        RECOGIDO,
        /** La averiada se remolcó o se reparó antes de que llegara el rescate. */
        CANCELADO
    }

    final String id;
    final VehiculoSim averiado;
    final AveriaSim averia;
    final List<PedidoSim> pedidos;

    Estado estado = Estado.SIN_UNIDAD;
    VehiculoSim rescatador;
    double asignadoHoras = -1;
    double recogidoHoras = -1;
    String motivoCancelacion;

    RescateSim(String id, VehiculoSim averiado, AveriaSim averia, List<PedidoSim> pedidos) {
        this.id = id;
        this.averiado = averiado;
        this.averia = averia;
        this.pedidos = new ArrayList<>(pedidos);
    }

    int cantidad() {
        return pedidos.stream().mapToInt(p -> p.cantidad).sum();
    }

    boolean activo() {
        return estado == Estado.SIN_UNIDAD || estado == Estado.EN_CAMINO || estado == Estado.TRANSBORDANDO;
    }

    /** Nodo donde está la unidad averiada (y sus paquetes). */
    int[] punto() {
        return new int[]{averiado.nodoX(), averiado.nodoY()};
    }
}
