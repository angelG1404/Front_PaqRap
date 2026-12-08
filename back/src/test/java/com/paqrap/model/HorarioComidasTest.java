package com.paqrap.model;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Paradas de comida de la flota: almuerzo 14:00–15:00 (turno 07–15) y cena 19:00–20:00 (turno 15–23), todos los días,
 * y su efecto en las llegadas que estima el planificador.
 */
class HorarioComidasTest {

    private static final double EPS = 1e-9;

    @Test
    void almuerzoDe14a15YCenaDe19a20CadaDia() {
        assertFalse(HorarioComidas.enParada(13.99));
        assertTrue(HorarioComidas.enParada(14.0));
        assertTrue(HorarioComidas.enParada(14.99));
        assertFalse(HorarioComidas.enParada(15.0));
        assertFalse(HorarioComidas.enParada(18.99));
        assertTrue(HorarioComidas.enParada(19.0));
        assertTrue(HorarioComidas.enParada(19.99));
        assertFalse(HorarioComidas.enParada(20.0));
        assertTrue(HorarioComidas.enParada(24 + 14.5), "almuerzo día 2");
        assertTrue(HorarioComidas.enParada(4 * 24 + 19.5), "cena día 5");
        // El turno de 23:00 no tiene parada.
        assertFalse(HorarioComidas.enParada(23.5));
        assertFalse(HorarioComidas.enParada(24 + 3.0));

        assertEquals("ALMUERZO", HorarioComidas.enCurso(14.5).parada().tipo());
        assertEquals("CENA", HorarioComidas.enCurso(19.5).parada().tipo());
        assertNull(HorarioComidas.enCurso(17.0));

        assertEquals(15.0, HorarioComidas.finSiEnParada(14.25), EPS);
        assertEquals(20.0, HorarioComidas.finSiEnParada(19.25), EPS);
        assertEquals(10.0, HorarioComidas.finSiEnParada(10.0), EPS);
    }

    @Test
    void laProximaParadaAlternaAlmuerzoYCena() {
        assertEquals(14.0, HorarioComidas.proxima(9.0).inicio(), EPS);
        assertEquals("CENA", HorarioComidas.proxima(14.5).parada().tipo(), "Tras el almuerzo viene la cena");
        assertEquals(19.0, HorarioComidas.proxima(16.0).inicio(), EPS);
        assertEquals(24 + 14.0, HorarioComidas.proxima(19.5).inicio(), EPS, "Tras la cena, el almuerzo del día siguiente");
        assertEquals(24 + 14.0, HorarioComidas.proxima(21.0).inicio(), EPS);

        assertEquals(15.0, HorarioComidas.actualOProxima(14.5).fin(), EPS);
        assertEquals(20.0, HorarioComidas.actualOProxima(16.0).fin(), EPS);
        assertEquals(20.0, HorarioComidas.actualOProxima(19.5).fin(), EPS);
        assertEquals("Cena", HorarioComidas.actualOProxima(19.5).parada().nombre());
        assertEquals(60, Math.round(HorarioComidas.CENA.duracionHoras() * 60));
    }

    @Test
    void lasActividadesSeDetienenEnAlmuerzoYCena() {
        assertEquals(12.0, HorarioComidas.sumarHorasDeTrabajo(10.0, 2.0), EPS, "sin cruzar paradas");
        assertEquals(14.0, HorarioComidas.sumarHorasDeTrabajo(13.0, 1.0), EPS, "termina justo a las 14:00");
        assertEquals(15.5, HorarioComidas.sumarHorasDeTrabajo(13.5, 1.0), EPS, "se pausa de 14 a 15");
        assertEquals(15.5, HorarioComidas.sumarHorasDeTrabajo(14.2, 0.5), EPS, "empieza en pleno almuerzo");
        assertEquals(20.5, HorarioComidas.sumarHorasDeTrabajo(18.5, 1.0), EPS, "se pausa de 19 a 20");
        assertEquals(20.5, HorarioComidas.sumarHorasDeTrabajo(19.2, 0.5), EPS, "empieza en plena cena");
        assertEquals(19.0, HorarioComidas.sumarHorasDeTrabajo(13.0, 5.0), EPS, "cruza el almuerzo y termina justo al empezar la cena");
        assertEquals(24 + 17.0, HorarioComidas.sumarHorasDeTrabajo(13.0, 25.0), EPS, "cruza dos almuerzos y una cena");
        assertEquals(Double.POSITIVE_INFINITY, HorarioComidas.sumarHorasDeTrabajo(13.0, Double.POSITIVE_INFINITY));

        assertEquals(2.0, HorarioComidas.horasDeTrabajo(13.0, 16.0), EPS);
        assertEquals(2.0, HorarioComidas.horasDeTrabajo(18.0, 21.0), EPS);
        assertEquals(0.0, HorarioComidas.horasDeTrabajo(19.1, 19.9), EPS);
        assertEquals(44.0, HorarioComidas.horasDeTrabajo(0.0, 48.0), EPS, "22 h de trabajo por día");
    }

    @Test
    void elPlanificadorCuentaAlmuerzoYCenaEnLasLlegadas() {
        Location central = new Location("CENTRAL", "CENTRAL", 27, 14, Location.LocationType.CENTRAL_WAREHOUSE);
        // Sale a las 13:30 hacia un cliente a 30 km (auto, 40 km/h): sin almuerzo llegaría a las 14:15.
        Route ruta = new Route(new Vehicle("TA01", VehicleType.AUTO, central), central, 13.5);
        ruta.addOrder(new Order("P1", cliente(57, 14), 1, 10.5, 4)); // vence a las 14:30
        double[] llegadas = new double[1];
        double horasTarde = ruta.calculateDeliveryTimesAndLateCount(llegadas);
        assertEquals(15.25, llegadas[0], EPS);
        assertEquals(0.75, horasTarde, EPS, "El almuerzo hace que el pedido llegue tarde");

        // Sale a las 18:30 hacia el mismo cliente: la cena lo detiene de 19 a 20 y llega a las 20:15.
        Route cena = new Route(new Vehicle("TA01", VehicleType.AUTO, central), central, 18.5);
        cena.addOrder(new Order("P1", cliente(57, 14), 1, 16.5, 4)); // vence a las 20:30
        double[] llegadasCena = new double[1];
        assertEquals(0.0, cena.calculateDeliveryTimesAndLateCount(llegadasCena), EPS);
        assertEquals(20.25, llegadasCena[0], EPS);

        // Llega 13:30 a un cliente a 20 km; la descarga termina 15:30 y el siguiente cliente (20 km más) a las 16:00.
        Route dos = new Route(new Vehicle("TA01", VehicleType.AUTO, central), central, 13.0,
                List.of(new Order("P1", cliente(47, 14), 1, 13, 12), new Order("P2", cliente(47, 34), 1, 13, 12)));
        double[] llegadasDos = new double[2];
        dos.calculateDeliveryTimesAndLateCount(llegadasDos);
        assertEquals(13.5, llegadasDos[0], EPS);
        assertEquals(16.0, llegadasDos[1], EPS);
    }

    @Test
    void laUrgenciaSeMideEnHorasDeTrabajoSinContarLasComidas() {
        // A las 13:00, un pedido que vence a las 16:00 tiene 2 h útiles (el almuerzo no cuenta), no 3.
        Order alAlmuerzo = new Order("P1", cliente(30, 20), 1, 12.0, 4.0);
        assertEquals(1.0 + 6.0 / 2.0, Route.pesoUrgencia(alAlmuerzo, 13.0), EPS);
        // A las 09:00, uno que vence a las 12:00 no cruza ninguna parada: 3 h útiles.
        Order manana = new Order("P2", cliente(30, 20), 1, 8.0, 4.0);
        assertEquals(1.0 + 6.0 / 3.0, Route.pesoUrgencia(manana, 9.0), EPS);
        assertTrue(Route.pesoUrgencia(alAlmuerzo, 13.0) > Route.pesoUrgencia(manana, 9.0),
                "con el almuerzo de por medio, el mismo plazo de reloj es más urgente");
    }

    @Test
    void elPlanificadorOrdenaLasEntregasContandoElAlmuerzo() {
        // 13:00, un auto en el central (12, 8). URG (20 km) vence a las 15:30; CERCA (4 km) vence a las 20:00.
        // Sin almuerzo daría igual el orden (CERCA primero llegaría a URG a las 14:42). Con almuerzo, CERCA primero
        // termina su descarga a las 15:06 y URG llegaría 15:42, tarde; URG primero llega 13:30 y CERCA a las 16:06.
        Order urg = new Order("URG", cliente(32, 8), 2, 13.0, 2.5);
        Order cerca = new Order("CERCA", cliente(12, 12), 2, 13.0, 7.0);
        var auto = new com.paqrap.planificador.VehiculoDisponible("A1", VehicleType.AUTO, "CENTRAL", 12, 8, 13.0);
        var inst = new com.paqrap.planificador.InstanciaPlanificacion(13.0, List.of(auto), List.of(cerca, urg), List.of());
        List<com.paqrap.planificador.PlanningAlgorithm> algoritmos = List.of(new com.paqrap.planificador.GreedyPlanner(),
                new com.paqrap.planificador.AlnsPlanner(200), new com.paqrap.planificador.AtsPlanner(60));
        for (var alg : algoritmos) {
            List<Order> ruta = alg.planificar(inst, 1_500).rutas().get("A1");
            assertEquals(List.of("URG", "CERCA"), ruta.stream().map(Order::getId).toList(), alg.nombre());
        }
    }

    private static Location cliente(int x, int y) {
        return new Location("c", "c", x, y, Location.LocationType.CUSTOMER);
    }
}
