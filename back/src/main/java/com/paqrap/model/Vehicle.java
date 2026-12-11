package com.paqrap.model;

/**
 * Vehicle instance in PaqRap fleet.
 */
public class Vehicle {
    private final String id;
    private VehicleType type;
    private final Location startDepot;
    //CAMBIO ITERACION 01
    private boolean available = true;
    private Breakdown activeBreakdown = null;
    /** Capacidad por tipo definida para la corrida; null usa la capacidad base de {@link VehicleType}. */
    private java.util.Map<VehicleType, Integer> capacities;
    /** Velocidad (km/h) por tipo definida para la corrida; null usa la velocidad base de {@link VehicleType}. */
    private java.util.Map<VehicleType, Double> speeds;
    /** Hora de almuerzo de la unidad en cada turno (no hay un horario común a toda la flota). */
    private HorarioComidas comidas = HorarioComidas.porDefecto();

    public Vehicle(String id, VehicleType type, Location startDepot) {
        this.id = id;
        this.type = type;
        this.startDepot = startDepot;
    }

    public HorarioComidas getComidas() { return comidas; }
    public void setComidas(HorarioComidas comidas) { this.comidas = comidas == null ? HorarioComidas.porDefecto() : comidas; }

    //CAMBIO ITERACION 01
    public boolean isAvailable() { return available; }
    public void setAvailable(boolean available) { this.available = available; }
    public Breakdown getActiveBreakdown() { return activeBreakdown; }
    public void setActiveBreakdown(Breakdown breakdown) { this.activeBreakdown = breakdown; }

    public String getId() {
        return id;
    }

    public VehicleType getType() {
        return type;
    }

    public void setType(VehicleType type) {
        this.type = type;
    }

    public Location getStartDepot() {
        return startDepot;
    }

    public int getCapacity() {
        if (capacities != null) {
            Integer configurada = capacities.get(type);
            if (configurada != null) return configurada;
        }
        return type.getCapacity();
    }

    public java.util.Map<VehicleType, Integer> getCapacities() {
        return capacities;
    }

    public void setCapacities(java.util.Map<VehicleType, Integer> capacities) {
        this.capacities = capacities;
    }

    public double getSpeedKmH() {
        if (speeds != null) {
            Double configurada = speeds.get(type);
            if (configurada != null) return configurada;
        }
        return type.getSpeedKmH();
    }

    /** Horas de viaje para {@code distanceKm} con la velocidad de la corrida. */
    public double travelTimeHours(double distanceKm) {
        return distanceKm / getSpeedKmH();
    }

    public java.util.Map<VehicleType, Double> getSpeeds() {
        return speeds;
    }

    public void setSpeeds(java.util.Map<VehicleType, Double> speeds) {
        this.speeds = speeds;
    }

    public double getCostPerKm() {
        return type.getCostPerKm();
    }

    @Override
    public String toString() {
        return String.format("Vehiculo[%s | Tipo: %s | Cap: %d | Costo: S/%.2f/km]",
                id, type.getDisplayName(), getCapacity(), getCostPerKm());
    }
}
