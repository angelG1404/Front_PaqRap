import type { EstadoPedido, EstadoVehiculo, Semaforo, TipoVehiculo } from '../types/snapshot'
export const COLORES_TIPO: Record<TipoVehiculo, string> = { AUTO: '#203c61', MOTO: '#f28b28', BICICLETA: '#0a9c70' }
export const COLORES_SEMAFORO: Record<Semaforo, string> = { VERDE: '#10b981', AMBAR: '#f4b323', ROJO: '#ed4655' }
export const NOMBRES_TIPO: Record<TipoVehiculo, string> = { AUTO: 'Carro', MOTO: 'Moto', BICICLETA: 'Bicicleta' }
export const ICONOS_TIPO: Record<TipoVehiculo, string> = { AUTO: 'car', MOTO: 'moto', BICICLETA: 'bike' }
export const NOMBRES_ESTADO_VEHICULO: Record<EstadoVehiculo, string> = { EN_RUTA: 'En ruta', REGRESANDO: 'Regresando', ATENDIENDO: 'Atendiendo', LIBRE: 'Libre', AVERIADO: 'Averiado', MANTENIMIENTO: 'En mantenimiento' }
export const NOMBRES_ESTADO_PEDIDO: Record<EstadoPedido, string> = { PENDIENTE: 'Pendiente', PLANIFICADO: 'Planificado', EN_RUTA: 'En ruta', ENTREGADO: 'Entregado' }
export const NOMBRES_AVERIA: Record<1 | 2 | 3, string> = { 1: 'Tipo 1 (menor, 2 h)', 2: 'Tipo 2 (hasta fin del turno siguiente)', 3: 'Tipo 3 (mayor, 48 h + turno 15:00)' }
/** Cómo fija el sistema el fin de la avería y qué pasa con la unidad (se muestra al registrarla). */
export const REGLAS_AVERIA: Record<1 | 2 | 3, string> = {
  1: 'Fin = ocurrencia + 2 h. La unidad queda detenida en el lugar de la avería y vuelve al servicio al terminar.',
  2: 'Fin = fin del turno siguiente al de la ocurrencia (turnos 07:00, 15:00 y 23:00). A las 4 h la unidad se remolca al Almacén Central.',
  3: 'Fin = primer inicio de turno de 15:00 posterior a 48 h desde la ocurrencia. A las 4 h la unidad se remolca al Almacén Central.',
}
export const MAP_THEME = {
  fondo: '#eef2f7', lienzo: '#fbfcfe', grilla: '#e4eaf1', grillaMayor: '#cfd9e6', borde: '#b9c7d9', almacen: '#072d50', texto: '#233d5f',
  bloqueo: '#d62839', averiado: '#c81e33', entregado: '#9aa8ba', paradaComida: '#0369a1',
}
/** Hora (HH:MM) de un simTime DDdHHhMMm, sin el día. */
export const horaDe = (simTime: string) => /^\d+d(\d{2})h(\d{2})m$/.exec(simTime)?.slice(1).join(':') ?? simTime
type UnidadConEstado = { estado: EstadoVehiculo; enParada?: boolean; mantenimiento?: { estado: string } | null; desvio?: unknown; deBaja?: boolean }
/** En mantenimiento preventivo: ya en el almacén central o volviendo a él (a las 00:00 deja su ruta). */
export const enMantenimiento = (vehicle: UnidadConEstado) => vehicle.estado === 'MANTENIMIENTO' || vehicle.mantenimiento?.estado === 'EN_CURSO'
/** Estado que se muestra de una unidad: el mantenimiento manda; en su almuerzo se indica junto con lo que estaba haciendo. */
export function nombreEstadoVehiculo(vehicle: UnidadConEstado): string {
  const base = nombreEstadoBase(vehicle)
  return vehicle.deBaja ? `${base} · se retira al quedar libre` : base
}
function nombreEstadoBase(vehicle: UnidadConEstado): string {
  if (enMantenimiento(vehicle)) return vehicle.estado === 'MANTENIMIENTO' ? NOMBRES_ESTADO_VEHICULO.MANTENIMIENTO : `${NOMBRES_ESTADO_VEHICULO.MANTENIMIENTO} · vuelve al central`
  if (vehicle.desvio) return `Desvío por urgencia${vehicle.enParada ? ' · en almuerzo' : ''}`
  return vehicle.enParada ? `En almuerzo · ${NOMBRES_ESTADO_VEHICULO[vehicle.estado]}` : NOMBRES_ESTADO_VEHICULO[vehicle.estado]
}

export type EstadoCarga = Semaforo | 'VACIO'
export const COLORES_CARGA: Record<EstadoCarga, string> = { VERDE: '#087f5b', AMBAR: '#a86500', ROJO: '#c92a3b', VACIO: '#64748b' }
export const NOMBRES_CARGA: Record<EstadoCarga, string> = { VERDE: 'Alta', AMBAR: 'Media', ROJO: 'Baja', VACIO: 'Vacío' }
export const COLORES_AVERIA: Record<1 | 2 | 3, string> = { 1: '#7c3aed', 2: '#c2410c', 3: '#be185d' }
export function estadoCarga(vehicle: { carga: number; capacidad: number }): EstadoCarga {
  if (vehicle.carga <= 0) return 'VACIO'
  const porcentaje = vehicle.capacidad > 0 ? vehicle.carga / vehicle.capacidad * 100 : 0
  return porcentaje > 50 ? 'VERDE' : porcentaje >= 25 ? 'AMBAR' : 'ROJO'
}

/** "Lote 2/3" para las partes de un pedido fraccionado (varias unidades lo atienden a la vez); vacío si no se fraccionó. */
export const etiquetaLote = (p: { parte?: number; partes?: number }) => (p.partes ?? 1) > 1 ? `Lote ${p.parte}/${p.partes}` : ''
