package com.paqrap.model;

import com.paqrap.util.AStarGridRouter; //CAMBIO ITERACION 01
import java.util.ArrayList;
import java.util.List;

/**
 * Represents a single delivery route performed by a vehicle.
 */
public class Route {
    private final Vehicle vehicle;
    private final Location depot;
    private final List<Order> orders;
    private final double startTimeHours;
    //CAMBIO ITERACION 01: Necesitamos acceso a restricciones de escenario
    private List<Roadblock> roadblocks = new ArrayList<>(); 
    /** Hora en que la unidad debe estar de vuelta (inicio de su mantenimiento preventivo); infinito si no hay límite. */
    private double limiteHoras = Double.POSITIVE_INFINITY;
    /**
     * Instante desde el que se mide la espera del cliente (el momento de planificar). Por defecto la salida de la ruta;
     * el planificador pone aquí "ahora" para que una unidad que aún viene de regreso (sale más tarde) no parezca tan
     * rápida como una que ya está libre en el almacén.
     */
    private double referenciaHoras = Double.NaN;

    public Route(Vehicle vehicle, Location depot, double startTimeHours) {
        this.vehicle = vehicle;
        this.depot = depot;
        this.orders = new ArrayList<>();
        this.startTimeHours = startTimeHours;
    }

    public Route(Vehicle vehicle, Location depot, double startTimeHours, List<Order> orders) {
        this.vehicle = vehicle;
        this.depot = depot;
        this.startTimeHours = startTimeHours;
        this.orders = new ArrayList<>(orders);
    }

    //CAMBIO ITERACION 01
    public void setRoadblocks(List<Roadblock> roadblocks) { this.roadblocks = roadblocks; }

    public double getLimiteHoras() { return limiteHoras; }

    public void setLimiteHoras(double limiteHoras) { this.limiteHoras = limiteHoras; }

    public double getReferenciaHoras() { return Double.isNaN(referenciaHoras) ? startTimeHours : referenciaHoras; }

    public void setReferenciaHoras(double referenciaHoras) { this.referenciaHoras = referenciaHoras; }

    public Vehicle getVehicle() {
        return vehicle;
    }

    public Location getDepot() {
        return depot;
    }

    public double getStartTimeHours() {
        return startTimeHours;
    }

    public List<Order> getOrders() {
        return orders;
    }

    public void addOrder(Order order) {
        orders.add(order);
    }

    public void addOrderAt(int index, Order order) {
        orders.add(index, order);
    }

    public Order removeOrderAt(int index) {
        return orders.remove(index);
    }

    public boolean removeOrder(Order order) {
        return orders.remove(order);
    }

    public int getTotalDemand() {
        int sum = 0;
        for (Order o : orders) {
            sum += o.getQuantity();
        }
        return sum;
    }

    public boolean isCapacityExceeded() {
        return getTotalDemand() > vehicle.getCapacity();
    }

    /**
     * Calculates total distance traveled in kilometers.
     */
    public double getTotalDistanceKm() {
        if (orders.isEmpty()) {
            return 0.0;
        }

        double distance = 0.0;
        Location currentLoc = depot;
        AStarGridRouter router = new AStarGridRouter(71, 51);

        for (Order order : orders) {
            //CAMBIO ITERACION 01
            distance += router.calculateDistance(currentLoc, order.getDestination(), roadblocks, 0.0);
            currentLoc = order.getDestination();
        }

        // Return to depot
        //CAMBIO ITERACION 01
        distance += router.calculateDistance(currentLoc, depot, roadblocks, 0.0);
        return distance;
    }

    /**
     * Calculates monetary cost in Soles (S/).
     */
    public double getCost() {
        return getTotalDistanceKm() * vehicle.getCostPerKm();
    }

    /**
     * Calculates arrival time and delivery timestamp for each order.
     * Service time per customer = 1.0 hour. Lotes consecutivos del mismo punto (un pedido fraccionado que viaja en la
     * misma unidad) llegan juntos y comparten esa hora de descarga.
     * El almuerzo de la unidad ({@link HorarioComidas}: 1 h por turno, la que le toca a esta unidad) detiene el viaje y
     * la descarga: si la ruta lo atraviesa, las llegadas siguientes se corren una hora.
     */
    public double calculateDeliveryTimesAndLateCount(double[] deliveryTimesOut) {
        HorarioComidas comidas = vehicle.getComidas();
        double currentTime = comidas.finSiEnParada(startTimeHours);
        Location currentLoc = depot;
        double totalLateHours = 0.0;
        AStarGridRouter router = new AStarGridRouter(71, 51);

        double llegadaAnterior = currentTime;
        for (int i = 0; i < orders.size(); i++) {
            Order order = orders.get(i);
            double llegada;
            if (i > 0 && mismoPunto(currentLoc, order.getDestination())) {
                llegada = llegadaAnterior; // lote del mismo punto: se descarga en la misma parada
            } else {
                //CAMBIO ITERACION 01
                double dist = router.calculateDistance(currentLoc, order.getDestination(), roadblocks, currentTime);
                double travelTime = vehicle.travelTimeHours(dist);
                currentTime = comidas.sumarHorasDeTrabajo(currentTime, travelTime); // Travel to customer
                llegada = currentTime;
                // Unloading / Delivery service time: 1 hour at recipient (se pausa durante el almuerzo)
                currentTime = comidas.sumarHorasDeTrabajo(currentTime, 1.0);
            }

            if (deliveryTimesOut != null && i < deliveryTimesOut.length) {
                deliveryTimesOut[i] = llegada;
            }

            // Check deadline
            double deadline = order.getDeadlineHours();
            if (llegada > deadline) {
                totalLateHours += (llegada - deadline);
            }
            llegadaAnterior = llegada;
            currentLoc = order.getDestination();
        }

        return totalLateHours;
    }

    // ---------------------------------------------------------------------------------------------
    // Función objetivo de la ruta (la usan la solución inicial, ALNS y ATS)
    // ---------------------------------------------------------------------------------------------

    /** Penalidad por hora de atraso: cumplir el plazo domina a todo lo demás (pesos escalados sobre {@link #PESO_HORA_PONDERADA}). */
    public static final double PESO_HORA_TARDE = 10_000.0;
    /** Penalidad adicional por cada pedido que llega tarde (prefiere 1 pedido muy tarde a varios algo tarde, nunca lo contrario). */
    public static final double PENALIDAD_PEDIDO_TARDE = 3_000.0;
    /**
     * Costo fijo de sacar una unidad del almacén. El negocio prioriza el tiempo de entrega sobre el costo, así que es
     * solo un desempate: nunca se retrasa a un cliente para ahorrar una salida.
     */
    public static final double COSTO_FIJO_SALIDA = 1.0;
    /**
     * Peso de cada hora ponderada por urgencia hasta la entrega. Es el término principal del objetivo (después de los
     * plazos): una hora menos de espera de un cliente vale mucho más que el costo de los km extra para lograrla.
     */
    public static final double PESO_HORA_PONDERADA = 100.0;
    /** Fracción del costo por km que entra al objetivo: solo desempata entre planes con los mismos tiempos de entrega. */
    public static final double FACTOR_COSTO_KM = 0.05;
    /** Penalidad fija si la ruta no termina antes del mantenimiento preventivo de la unidad. */
    public static final double PENALIDAD_CRUCE_MANTENIMIENTO = 20_000.0;
    /** Último tramo de la ventana del pedido (25 %, como el semáforo ámbar/rojo) en que llegar ya es riesgoso. */
    public static final double FRACCION_ZONA_RIESGO = 0.25;
    /** Penalidad por hora de entrega dentro de la zona de riesgo: un pedido próximo a vencer se atiende antes que uno holgado. */
    public static final double PESO_HORA_RIESGO = 2_000.0;
    /** Holgura (h) de referencia para la urgencia: un pedido con esta holgura pesa el doble que uno sin apuro. */
    static final double HOLGURA_REFERENCIA = 6.0;

    /**
     * Peso de urgencia de un pedido al salir la ruta: crece cuanto menos holgura le queda hasta su plazo, de modo que
     * los pedidos próximos a vencer se atienden primero (en otra unidad o antes en la secuencia). La holgura son las
     * horas que faltan para el plazo (el almuerzo ya no es común a toda la flota: depende de la unidad que lo lleve).
     */
    public static double pesoUrgencia(Order order, double salidaHoras) {
        double holgura = Math.max(0.5, order.getDeadlineHours() - salidaHoras);
        return 1.0 + HOLGURA_REFERENCIA / holgura;
    }

    /**
     * Costo de la ruta para la metaheurística (menor es mejor), en una sola pasada:
     * <ul>
     *   <li>atraso: {@link #PESO_HORA_TARDE} por hora y {@link #PENALIDAD_PEDIDO_TARDE} por pedido tarde;</li>
     *   <li>riesgo: {@link #PESO_HORA_RIESGO} por hora de llegada dentro del último 25 % de la ventana (zona ámbar/roja);</li>
     *   <li>servicio (término principal): horas hasta cada entrega ponderadas por la urgencia del pedido
     *       ({@link #pesoUrgencia}), con peso {@link #PESO_HORA_PONDERADA}. Minimiza el tiempo en que cada cliente
     *       recibe su pedido: si hay unidades libres, conviene que salgan en paralelo antes que encadenar entregas;</li>
     *   <li>operación (solo desempate): km por el costo por km de la unidad, escalados por {@link #FACTOR_COSTO_KM},
     *       más {@link #COSTO_FIJO_SALIDA} por usar la unidad.</li>
     * </ul>
     * Varios pedidos siguen compartiendo viaje cuando no hay unidades libres para todos o cuando eso no retrasa a nadie.
     */
    private static boolean mismoPunto(Location a, Location b) {
        return Math.round(a.getX()) == Math.round(b.getX()) && Math.round(a.getY()) == Math.round(b.getY());
    }

    public double costoObjetivo() {
        if (orders.isEmpty()) return 0.0;
        HorarioComidas comidas = vehicle.getComidas();
        double salida = comidas.finSiEnParada(startTimeHours);
        double t = salida;
        double km = 0.0, horasTarde = 0.0, horasRiesgo = 0.0, ponderado = 0.0;
        int tarde = 0;
        Location actual = depot;
        AStarGridRouter router = new AStarGridRouter(71, 51);
        double referencia = Math.min(getReferenciaHoras(), salida);
        double llegadaAnterior = t;
        boolean primero = true;
        for (Order order : orders) {
            double llegada;
            if (!primero && mismoPunto(actual, order.getDestination())) {
                llegada = llegadaAnterior; // lote del mismo punto: llega y se descarga con el anterior
            } else {
                double d = router.calculateDistance(actual, order.getDestination(), roadblocks, t);
                km += d;
                llegada = comidas.sumarHorasDeTrabajo(t, vehicle.travelTimeHours(d));
                t = comidas.sumarHorasDeTrabajo(llegada, 1.0);
            }
            primero = false;
            llegadaAnterior = llegada;
            double atraso = llegada - order.getDeadlineHours();
            if (atraso > 1e-9) {
                horasTarde += atraso;
                tarde++;
            }
            double inicioRiesgo = order.getDeadlineHours() - FRACCION_ZONA_RIESGO * order.getMaxDeliveryWindowHours();
            if (llegada > inicioRiesgo) horasRiesgo += Math.min(llegada, order.getDeadlineHours()) - inicioRiesgo;
            // Espera del cliente desde que se planifica (no desde que sale la unidad): esperar a una unidad que regresa cuenta.
            ponderado += pesoUrgencia(order, referencia) * (llegada - referencia);
            actual = order.getDestination();
        }
        double kmRegreso = router.calculateDistance(actual, depot, roadblocks, t);
        km += kmRegreso;
        // Mantenimiento preventivo: la ruta debe terminar (de vuelta en el almacén) antes de que empiece; si no, a las
        // 00:00 la unidad vuelve sin entregar. Se penaliza fuerte para que el planificador lo evite.
        double excesoMantenimiento = 0.0;
        if (Double.isFinite(limiteHoras)) {
            double fin = comidas.sumarHorasDeTrabajo(t, vehicle.travelTimeHours(kmRegreso));
            excesoMantenimiento = Math.max(0.0, fin - limiteHoras);
        }
        return (excesoMantenimiento > 1e-9 ? PENALIDAD_CRUCE_MANTENIMIENTO + excesoMantenimiento * PESO_HORA_TARDE : 0.0)
                + horasTarde * PESO_HORA_TARDE + tarde * PENALIDAD_PEDIDO_TARDE + horasRiesgo * PESO_HORA_RIESGO
                + km * vehicle.getCostPerKm() * FACTOR_COSTO_KM + COSTO_FIJO_SALIDA
                + ponderado * PESO_HORA_PONDERADA;
    }

    public Route cloneRoute() {
        Vehicle clonedVehicle = new Vehicle(this.vehicle.getId(), this.vehicle.getType(), this.vehicle.getStartDepot());
        clonedVehicle.setCapacities(this.vehicle.getCapacities());
        clonedVehicle.setSpeeds(this.vehicle.getSpeeds());
        clonedVehicle.setComidas(this.vehicle.getComidas()); // el planificador solo lo lee: se comparte
        Route copy = new Route(clonedVehicle, this.depot, this.startTimeHours, new ArrayList<>(this.orders));
        // Los bloqueos son parte del escenario: las copias de la metaheurística deben seguir viéndolos.
        copy.roadblocks = this.roadblocks;
        copy.limiteHoras = this.limiteHoras;
        copy.referenciaHoras = this.referenciaHoras;
        return copy;
    }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder();
        sb.append(String.format("Ruta[%s | %s | Pedidos: %d | Carga: %d/%d | Dist: %.2f km | Costo: S/%.2f]",
                vehicle.getId(), vehicle.getType().getDisplayName(), orders.size(),
                getTotalDemand(), vehicle.getCapacity(), getTotalDistanceKm(), getCost()));
        return sb.toString();
    }
}
