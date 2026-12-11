package com.paqrap.model;

import com.paqrap.planificador.AlnsPlanner;
import com.paqrap.planificador.AtsPlanner;
import com.paqrap.planificador.GreedyPlanner;
import com.paqrap.planificador.InstanciaPlanificacion;
import com.paqrap.planificador.PlanningAlgorithm;
import com.paqrap.planificador.VehiculoDisponible;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Almuerzo por unidad: en cada turno (07–15, 15–23, 23–07) cada unidad se detiene 1 h, en cualquier momento salvo la
 * primera y la última hora del turno. Almuerza en el almacén si está libre desde su hora preferida; si no, a la última
 * hora permitida. El planificador lo descuenta de las llegadas.
 */
class HorarioComidasTest {

    private static final double EPS = 1e-9;

    @Test
    void cadaTurnoTieneUnaHoraDeAlmuerzoFueraDeSuPrimeraYUltimaHora() {
        assertEquals(6, HorarioComidas.RANURAS, "el almuerzo puede empezar entre inicio+1 e inicio+6");
        for (double inicio : new double[]{7, 15, 23, 24 + 7}) {
            int turno = HorarioComidas.turno(inicio + 0.5);
            assertEquals(inicio, HorarioComidas.inicioTurno(turno), EPS);
            assertEquals(inicio + 1, HorarioComidas.primerInicio(turno), EPS, "no en la primera hora");
            assertEquals(inicio + 6, HorarioComidas.ultimoInicio(turno), EPS, "termina antes de la última hora");
            for (int r = 0; r < HorarioComidas.RANURAS; r++) {
                double pref = new HorarioComidas(r).inicioPreferido(turno);
                assertTrue(pref >= inicio + 1 - EPS && pref + 1 <= inicio + 7 + EPS, "ranura " + r);
            }
        }
        // El turno de las 23:00 también almuerza (antes no tenía parada): a más tardar de 05:00 a 06:00.
        HorarioComidas h = HorarioComidas.porDefecto();
        assertTrue(h.enParada(5.5));
        assertFalse(h.enParada(6.0));
        assertFalse(h.enParada(23.5));
    }

    @Test
    void laHoraLimiteDeCadaUnidadSeEscalonaEnElTurno() {
        for (int r = 0; r < HorarioComidas.RANURAS; r++) {
            HorarioComidas h = new HorarioComidas(r);
            assertEquals(13.0 - r, h.inicioLimite(0), EPS, "ranura " + r + ": a más tardar a las " + (13 - r) + ":00");
            assertTrue(h.inicioPreferido(0) <= h.inicioLimite(0) + EPS);
            assertTrue(h.enParada(13.0 - r + 0.5), "ocupada, almuerza a su hora límite");
        }
    }

    @Test
    void unidadOcupadaAlmuerzaALaUltimaHoraPermitida() {
        HorarioComidas h = HorarioComidas.porDefecto();
        assertFalse(h.enParada(12.99));
        assertTrue(h.enParada(13.0), "turno 07–15: de 13:00 a 14:00");
        assertFalse(h.enParada(14.0));
        assertTrue(h.enParada(21.5), "turno 15–23: de 21:00 a 22:00");
        assertTrue(h.enParada(24 + 13.5), "también el día 2");
        // Ya no hay almuerzo común a las 14:00 ni cena a las 19:00.
        assertFalse(h.enParada(14.5));
        assertFalse(h.enParada(19.5));
    }

    @Test
    void unidadLibreAlmuerzaDesdeSuHoraPreferidaYSoloUnaVezPorTurno() {
        HorarioComidas h = new HorarioComidas(2); // prefiere desde la 4.ª hora del turno: 10:00, 18:00, 02:00
        assertFalse(h.almorzarSiLibre(9.5), "antes de su hora preferida no almuerza");
        assertTrue(h.almorzarSiLibre(10.25));
        assertTrue(h.enParada(10.5));
        assertEquals(11.25, h.finSiEnParada(10.5), EPS);
        assertFalse(h.enParada(13.5), "ya almorzó: no se detiene a la última hora");
        assertTrue(h.almorzoEnTurno(12.0));
        assertFalse(h.almorzarSiLibre(12.0), "un solo almuerzo por turno");
        // Turno siguiente: vuelve a estar pendiente.
        assertFalse(h.almorzoEnTurno(16.0));
        assertFalse(h.almorzarSiLibre(17.0));
        assertTrue(h.almorzarSiLibre(18.0));
        assertTrue(h.enParada(18.5));
    }

    @Test
    void unAlmuerzoInterrumpidoPorUnaRutaVuelveAQuedarPendiente() {
        HorarioComidas h = new HorarioComidas(0);
        h.almorzarSiLibre(8.0);
        assertFalse(h.cancelarAlmuerzoIniciadoDesde(8.1, 8.05), "empezó antes de planificar: el plan ya lo sabía");
        assertTrue(h.cancelarAlmuerzoIniciadoDesde(8.1, 7.9));
        assertFalse(h.enParada(8.1));
        assertTrue(h.enParada(13.5), "si no se vuelve a liberar, almuerza a la última hora");
    }

    @Test
    void laCopiaDelPlanificadorNoCambiaConElMotor() {
        HorarioComidas motor = new HorarioComidas(0);
        HorarioComidas plan = motor.copia();
        motor.almorzarAhora(9.0);
        assertTrue(motor.enParada(9.5));
        assertFalse(plan.enParada(9.5));
        assertTrue(plan.enParada(13.5));
    }

    @Test
    void alIniciarLaCorridaYaAlmorzaronLasUnidadesQueEstabanLibres() {
        HorarioComidas temprano = new HorarioComidas(0); // preferida 08:00
        temprano.considerarAlmorzadoAntesDe(13.5);
        assertFalse(temprano.enParada(13.5), "estuvo libre desde las 08:00: ya almorzó");
        HorarioComidas temprana = new HorarioComidas(5); // su hora es la primera del turno: 08:00
        temprana.considerarAlmorzadoAntesDe(8.5);
        assertTrue(temprana.enParada(8.5), "a las 08:30 todavía no completó su hora");
    }

    @Test
    void elTrabajoSeDetieneDuranteElAlmuerzo() {
        HorarioComidas h = HorarioComidas.porDefecto(); // 13–14, 21–22, 05–06
        assertEquals(10.0, h.sumarHorasDeTrabajo(9.0, 1.0), EPS);
        assertEquals(14.5, h.sumarHorasDeTrabajo(12.5, 1.0), EPS, "30 min antes y 30 min después del almuerzo");
        assertEquals(13.0, h.sumarHorasDeTrabajo(12.5, 0.5), EPS, "terminar justo al empezar no alarga");
        assertEquals(14.0, h.sumarHorasDeTrabajo(13.2, 0.0), EPS);
        assertEquals(18.0, h.sumarHorasDeTrabajo(7.0, 10.0), EPS);
        assertEquals(29.0, h.sumarHorasDeTrabajo(7.0, 20.0), EPS, "dos almuerzos de por medio");
        assertEquals(2.0, h.horasDeTrabajo(12.0, 15.0), EPS);
        assertEquals(Double.POSITIVE_INFINITY, h.sumarHorasDeTrabajo(9.0, Double.POSITIVE_INFINITY));
        // Una unidad que ya almorzó no se detiene.
        HorarioComidas almorzado = new HorarioComidas(0);
        almorzado.almorzarAhora(8.0);
        assertEquals(13.5, almorzado.sumarHorasDeTrabajo(12.5, 1.0), EPS);
    }

    @Test
    void lasLlegadasDeLaRutaCuentanElAlmuerzoDeSuUnidad() {
        Location central = new Location("CENTRAL", "CENTRAL", 12, 8, Location.LocationType.CENTRAL_WAREHOUSE);
        Order p1 = new Order("P1", cliente(47, 8), 1, 12.0, 12);
        Vehicle pendiente = new Vehicle("A1", VehicleType.AUTO, central); // almorzará 13:00–14:00
        double[] llegadas = new double[1];
        new Route(pendiente, central, 12.5, List.of(p1)).calculateDeliveryTimesAndLateCount(llegadas);
        assertEquals(14.375, llegadas[0], EPS, "35 km a 40 km/h desde las 12:30, con el almuerzo de por medio");

        Vehicle yaAlmorzo = new Vehicle("A2", VehicleType.AUTO, central);
        HorarioComidas h = new HorarioComidas(0);
        h.almorzarAhora(8.0);
        yaAlmorzo.setComidas(h);
        new Route(yaAlmorzo, central, 12.5, List.of(p1)).calculateDeliveryTimesAndLateCount(llegadas);
        assertEquals(13.375, llegadas[0], EPS, "la que ya almorzó en este turno no se detiene");
    }

    @Test
    void elPlanificadorOrdenaLasEntregasContandoElAlmuerzoDeLaUnidad() {
        // 12:00, un auto en (12, 8) que almorzará de 13:00 a 14:00. URG (20 km) vence a las 14:00; CERCA (4 km), a las 19:00.
        // Sin almuerzo daría igual el orden (CERCA primero llegaría a URG a las 13:42). Con almuerzo, CERCA primero
        // termina su descarga a las 14:06 y URG llegaría a las 14:42, tarde; URG primero llega a las 12:30.
        Order urg = new Order("URG", cliente(32, 8), 2, 12.0, 2.0);
        Order cerca = new Order("CERCA", cliente(12, 12), 2, 12.0, 7.0);
        VehiculoDisponible auto = new VehiculoDisponible("A1", VehicleType.AUTO, "CENTRAL", 12, 8, 12.0,
                Double.POSITIVE_INFINITY, HorarioComidas.porDefecto());
        InstanciaPlanificacion inst = new InstanciaPlanificacion(12.0, List.of(auto), List.of(cerca, urg), List.of());
        List<PlanningAlgorithm> algoritmos = List.of(new GreedyPlanner(), new AlnsPlanner(200), new AtsPlanner(60));
        for (PlanningAlgorithm alg : algoritmos) {
            List<Order> ruta = alg.planificar(inst, 1_500).rutas().get("A1");
            assertEquals(List.of("URG", "CERCA"), ruta.stream().map(Order::getId).toList(), alg.nombre());
        }
    }

    private static Location cliente(int x, int y) {
        return new Location("c", "c", x, y, Location.LocationType.CUSTOMER);
    }
}
