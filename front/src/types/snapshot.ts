export type TipoVehiculo = 'AUTO' | 'MOTO' | 'BICICLETA'
export type EstadoVehiculo = 'EN_RUTA' | 'REGRESANDO' | 'ATENDIENDO' | 'LIBRE' | 'AVERIADO' | 'MANTENIMIENTO'
/** Mantenimiento preventivo: 48 h fuera de servicio desde las 00:00 de `fecha`. */
export interface MantenimientoSnap { id: string; vehiculoId: string; fecha: string; desde: string; hasta: string; estado: 'PROGRAMADO' | 'EN_CURSO' | 'CUMPLIDO'; retornoForzado: boolean; pedidosDevueltos: number }
export type EstadoPedido = 'PENDIENTE' | 'PLANIFICADO' | 'EN_RUTA' | 'ENTREGADO'
export type Semaforo = 'VERDE' | 'AMBAR' | 'ROJO'
export type EstadoCorrida = 'EN_CURSO' | 'FINALIZADO' | 'COLAPSADO' | 'DETENIDA'
export type IdAlmacen = 'CENTRAL' | 'INTERMEDIO_NOROESTE' | 'INTERMEDIO_ESTE'
export interface Parada { pedidoId: string; x: number; y: number; eta: string | null; cantidad?: number }
/** Avería de la unidad en curso (resumen que viaja dentro del vehículo). */
export interface AveriaSnap { id?: string | null; tipo: 1 | 2 | 3; desde: string; hasta: string; remolcado: boolean }
export type EstadoAveria = 'ACTIVA' | 'RESUELTA'
/** Rescate de los paquetes que llevaba una unidad averiada: otra unidad con espacio va, los transborda y sigue con esos pedidos. */
export type EstadoRescate = 'SIN_UNIDAD' | 'EN_CAMINO' | 'TRANSBORDANDO' | 'RECOGIDO' | 'CANCELADO'
export interface RescateSnap {
  id: string; estado: EstadoRescate; vehiculoAveriadoId: string; rescatadorId: string | null
  x: number; y: number; cantidad: number; pedidos: string[]
  asignadoEn: string | null; recogidoEn: string | null; motivoCancelacion: string | null
}
/** Entidad Avería completa: el operador elige unidad y tipo; el motor fija y actualiza el resto. */
export interface AveriaDetalle {
  id: string; vehiculoId: string; tipo: 1 | 2 | 3; estado: EstadoAveria
  ocurrencia: string; ocurrenciaIso: string; fin: string; finIso: string; duracionHoras: number
  origenX: number; origenY: number
  /** Ubicación actual: el lugar de la avería hasta el remolque, luego el almacén central. */
  x: number; y: number
  remolqueEn: string | null; remolcada: boolean; resueltaEn: string | null; pedidosReasignados: number
  rescates?: RescateSnap[]
}
export interface VehiculoSnap {
  id: string; tipo: TipoVehiculo; x: number; y: number; estado: EstadoVehiculo; almacenBase: IdAlmacen
  carga: number; capacidad: number; ruta: [number, number][]; proximaParada: Parada | null; semaforo: Semaforo
  /** Paradas que faltan (incluye las planificadas mientras regresa al almacén). */
  paradas?: Parada[]
  averia?: AveriaSnap | null
  kmRecorridos?: number
  /** Detenida por almuerzo (14:00–15:00) o cena (19:00–20:00); `estado` conserva lo que estaba haciendo. */
  enParada?: boolean
  /** Rescate que hace esta unidad: va por los paquetes de una averiada y luego sigue con ellos. */
  rescate?: RescateSnap | null
  /** En la unidad averiada: rescates activos de sus paquetes. */
  rescatadaPor?: RescateSnap[]
  /** Mantenimiento preventivo en curso (incluye el regreso forzado al central). */
  mantenimiento?: MantenimientoSnap | null
  /** Inicio del próximo mantenimiento programado (formato de tiempo simulado). */
  proximoMantenimiento?: string | null
}
/** Parada de comida de toda la flota (almuerzo 14–15 o cena 19–20): la que está en curso o, si no hay una, la próxima. */
export interface ParadaComidaSnap { tipo: 'ALMUERZO' | 'CENA'; nombre: string; activo: boolean; inicio: string; fin: string; inicioIso: string; finIso: string; duracionMin: number }
export interface PedidoSnap {
  id: string; clienteId: string; x: number; y: number; cantidad: number; registradoEn: string; deadline: string
  /** Entrega fraccionada: lote `parte` de `partes` del pedido del cliente `pedidoOrigen` (1 de 1 si no se fraccionó). */
  pedidoOrigen?: string; parte?: number; partes?: number
  estado: EstadoPedido; vehiculoId: string | null; semaforo: Semaforo
  eta?: string | null; entregadoEn?: string | null; atrasado?: boolean
  almacenDespacho?: IdAlmacen | null
  despachadoEn?: string | null
  /** Sigue a bordo de una unidad averiada esperando que otra lo recoja. */
  enRescate?: boolean; rescateDe?: string | null
}
export interface ActividadResumen { horas: number; enviosDespachados: number; paquetesDespachados: number; enviosEntregados: number; paquetesEntregados: number }
/** Actividad de un almacén en las últimas `horas` horas simuladas, con el detalle de cada envío. */
export interface ActividadAlmacen {
  almacenId: IdAlmacen; horas: number; desde: string; hasta: string; desdeIso: string; hastaIso: string
  enviosDespachados: number; paquetesDespachados: number; enviosEntregados: number; paquetesEntregados: number
  enTransito: number; paquetesEnTransito: number
  despachados: PedidoSnap[]; entregados: PedidoSnap[]; transito: PedidoSnap[]
}
export interface AlmacenSnap { id: IdAlmacen; x: number; y: number; stock: number | null; capacidad?: number | null; actividad?: ActividadResumen }
export interface BloqueoSnap { id: string; puntos: [number, number][]; inicio: string; fin: string }
export interface Metricas {
  /** Por pedido del cliente: los lotes de un pedido fraccionado cuentan como uno. */
  pedidosTotal: number; entregados: number; enRuta: number; pendientes: number; atrasados: number
  lotesTotal?: number; lotesEnRuta?: number; lotesPendientes?: number
  costoTotal?: number; distanciaKm?: number; flota?: { auto: number; moto: number; bicicleta: number }
  vehiculosOperando?: number; vehiculosAveriados?: number; vehiculosEnParada?: number; vehiculosEnMantenimiento?: number; pedidosPorIngresar?: number
}
export interface ResumenFinal {
  pedidosTotal: number; entregados: number; atrasados: number; noAsignados: number; costoTotal: number
  distanciaKm?: number; cumplimientoPct?: number; simTimeFinal?: string
}
/** Pedido del archivo subido que todavía no ingresa a la simulación. */
export interface PedidoPorLlegar { id: string; clienteId: string; x: number; y: number; cantidad: number; llegada: string; llegadaIso: string; faltanMin: number; plazoHoras: number; deadline: string }
export interface Planificacion { algoritmo: string; enCurso: boolean; ejecuciones: number; ultima?: string; duracionMs?: number; pedidosAsignados?: number; noAsignados?: number }
export interface Snapshot {
  runId: string
  escenario: '5D' | 'COLAPSO' | 'DIARIO'
  estado: EstadoCorrida
  simTime: string
  simTimeIso?: string
  inicioIso?: string
  duracionSeg?: number
  factorVelocidad?: number
  /** Velocidades que se pueden elegir durante la simulación (no viene en la operación diaria). */
  velocidadesDisponibles?: number[]
  /** Próximos pedidos del archivo por ingresar (el total está en metricas.pedidosPorIngresar). */
  proximosPedidos?: PedidoPorLlegar[]
  algoritmo?: string
  paradaComida?: ParadaComidaSnap
  vehiculos: VehiculoSnap[]
  pedidos: PedidoSnap[]
  almacenes: AlmacenSnap[]
  bloqueos?: BloqueoSnap[]
  /** Todas las averías de la corrida, activas y resueltas, de la más reciente a la más antigua. */
  averias?: AveriaDetalle[]
  mantenimientos?: MantenimientoSnap[]
  metricas: Metricas
  planificacion?: Planificacion
  causa?: string
  resumen?: ResumenFinal
}
export type EstadoConexion = 'CONECTANDO' | 'CONECTADO' | 'DESCONECTADO' | 'ERROR'
