import type { ArchivoSubido, ConfiguracionCorrida, EscenarioActivoInfo, MapaBase, ParametrosCorrida } from '../types'
import type { NuevoPedido, PedidoRegistrado } from '../types/pedidos'
import type { ActividadAlmacen, AveriaDetalle, Snapshot } from '../types/snapshot'
import { validarNuevoPedido } from './validarNuevoPedido'
import { dailySource } from '../mock/dailySource'
import { ALMACENES, GRID_ALTO, GRID_ANCHO, UMBRALES_SEMAFORO } from '../config/defaults'

/** Vacía = mismo origen que la página (proxy de Vite en desarrollo o el JAR en producción). */
export const API_URL: string = (import.meta.env.VITE_API_URL ?? '').replace(/\/$/, '')
export const USE_MOCK = import.meta.env.VITE_USE_MOCK === 'true'

export class ApiError extends Error {
  status: number
  codigo: string
  mensaje: string

  constructor(status: number, codigo: string, mensaje: string) {
    super(mensaje)
    this.status = status
    this.codigo = codigo
    this.mensaje = mensaje
    this.name = 'ApiError'
  }
}

export type AveriaRegistrada = AveriaDetalle & { desde: string; hasta: string; hastaIso: string; remolqueAlCentral: boolean }

const mockActiveRuns: Map<string, EscenarioActivoInfo> = new Map([
  ['DIARIO', { runId: 'mock-diario-default', escenario: 'DIARIO', estado: 'EN_CURSO', topic: '/topic/sim/mock-diario-default' }]
])

/** fetch con el contrato de errores del back: { error, mensaje } y status 400/404/409. */
async function solicitar<T>(ruta: string, init: RequestInit | undefined, sinConexion: string, porDefecto: string, esperado?: number): Promise<T> {
  let response: Response
  try {
    response = await fetch(`${API_URL}${ruta}`, init)
  } catch { throw new Error(sinConexion) }
  if (esperado ? response.status !== esperado : !response.ok) {
    const body = await response.json().catch(() => null) as { mensaje?: string; error?: string; codigo?: string } | null
    throw new ApiError(response.status, body?.codigo || body?.error || 'ERROR', body?.mensaje || porDefecto)
  }
  return response.json() as Promise<T>
}

const json = (body: unknown): RequestInit => ({ method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body) })
const archivo = (file: File): RequestInit => { const data = new FormData(); data.append('file', file); return { method: 'POST', body: data } }

export async function registrarPedido(p: NuevoPedido): Promise<PedidoRegistrado> {
  const error = validarNuevoPedido(p)
  if (error) throw new Error(error)
  const payload = { ...p, clienteId: p.clienteId.trim() }
  if (USE_MOCK) return dailySource.registrarPedido(payload)
  return solicitar('/api/pedidos', json(payload), 'No se pudo conectar con el servidor. Intenta de nuevo.', 'No se pudo registrar el pedido.', 201)
}

export async function getMapaBase(): Promise<MapaBase> {
  if (USE_MOCK) {
    return {
      ancho: GRID_ANCHO,
      alto: GRID_ALTO,
      almacenes: ALMACENES.map((a) => ({ id: a.id, nombre: a.nombre, x: a.x, y: a.y, tipo: a.id === 'CENTRAL' ? 'CENTRAL' : 'INTERMEDIO', capacidad: a.capacidad })),
      semaforo: UMBRALES_SEMAFORO,
    }
  }
  return solicitar('/api/mapa/base', undefined, 'No se pudo conectar con el servidor.', 'Error al obtener mapa base')
}

export async function subirArchivoPedidos(file: File): Promise<ArchivoSubido> {
  if (USE_MOCK) return { archivoId: `mock-file-${Date.now()}`, totalPedidos: 150, errores: [] }
  return solicitar('/api/archivos/pedidos', archivo(file), 'No se pudo conectar con el servidor al subir archivo.', 'Error al subir archivo de pedidos')
}

export async function subirArchivoBloqueos(file: File): Promise<ArchivoSubido> {
  if (USE_MOCK) return { archivoId: `mock-blq-${Date.now()}`, totalPedidos: 0, errores: [] }
  return solicitar('/api/archivos/bloqueos', archivo(file), 'No se pudo conectar con el servidor al subir bloqueos.', 'Error al subir archivo de bloqueos')
}

/** Archivo opcional de mantenimiento preventivo ("mant preventivo.m1.m2", registros aaaammdd:TTNN). */
export async function subirArchivoMantenimiento(file: File): Promise<ArchivoSubido> {
  if (USE_MOCK) return { archivoId: `mock-mnt-${Date.now()}`, totalPedidos: 0, errores: [] }
  return solicitar('/api/archivos/mantenimientos', archivo(file), 'No se pudo conectar con el servidor al subir el mantenimiento.', 'Error al subir archivo de mantenimiento')
}

/** Agrega bloqueos a una corrida en curso (tiempos relativos al día 01 de la corrida). */
export async function cargarBloqueosEnCorrida(runId: string, file: File): Promise<ArchivoSubido> {
  if (USE_MOCK) throw new Error('Los bloqueos requieren el backend real (VITE_USE_MOCK=false).')
  return solicitar(`/api/escenarios/${runId}/bloqueos`, archivo(file), 'No se pudo conectar con el servidor.', 'No se pudieron cargar los bloqueos')
}

/** Resultado de cargar un archivo de pedidos en la operación diaria. */
export interface CargaPedidosDiaria { registrados: number; programados: number; mes: string; errores: { linea: number; mensaje: string }[] }

/** Carga un archivo de pedidos (formato de ventas) en la operación diaria: los que ya pasaron entran ahora; los futuros, a su hora. */
export async function cargarPedidosEnCorrida(runId: string, file: File): Promise<CargaPedidosDiaria> {
  if (USE_MOCK) throw new Error('La carga de pedidos requiere el backend real (VITE_USE_MOCK=false).')
  return solicitar(`/api/escenarios/${runId}/pedidos`, archivo(file), 'No se pudo conectar con el servidor.', 'No se pudieron cargar los pedidos')
}

export async function registrarAveria(runId: string, vehiculoId: string, tipo: 1 | 2 | 3): Promise<AveriaRegistrada> {
  if (USE_MOCK) throw new Error('Las averías requieren el backend real (VITE_USE_MOCK=false).')
  return solicitar(`/api/escenarios/${runId}/averias`, json({ vehiculoId, tipo }), 'No se pudo conectar con el servidor.', 'No se pudo registrar la avería', 201)
}

/** Envíos despachados y paquetes entregados por un almacén en las últimas `horas` horas simuladas. */
export async function getActividadAlmacen(runId: string, almacenId: string, horas?: number): Promise<ActividadAlmacen> {
  if (USE_MOCK) throw new Error('La actividad por almacén requiere el backend real (VITE_USE_MOCK=false).')
  const consulta = horas ? `?horas=${horas}` : ''
  return solicitar(`/api/escenarios/${runId}/almacenes/${almacenId}/actividad${consulta}`, undefined, 'No se pudo conectar con el servidor.', 'No se pudo obtener la actividad del almacén')
}

/** Unidades por tipo de la flota vigente ({ auto, moto, bicicleta }). */
export type FlotaCorrida = { auto: number; moto: number; bicicleta: number }
export async function getFlota(runId: string): Promise<FlotaCorrida> {
  if (USE_MOCK) throw new Error('La flota requiere el backend real (VITE_USE_MOCK=false).')
  return solicitar(`/api/escenarios/${runId}/flota`, undefined, 'No se pudo conectar con el servidor.', 'No se pudo obtener la flota')
}

/** Operación diaria: cambia en vivo la cantidad de unidades (las nuevas aparecen en el central; las que sobran se retiran al quedar libres). */
export async function ajustarFlota(runId: string, flota: FlotaCorrida): Promise<FlotaCorrida> {
  if (USE_MOCK) throw new Error('La flota requiere el backend real (VITE_USE_MOCK=false).')
  return solicitar(`/api/escenarios/${runId}/flota`, { method: 'PUT', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(flota) }, 'No se pudo conectar con el servidor.', 'No se pudo cambiar la flota')
}

/** Configuración vigente de una corrida: reglas de avería, almacenes y capacidades de unidad. */
export async function getConfiguracion(runId: string): Promise<ConfiguracionCorrida> {
  if (USE_MOCK) throw new Error('La configuración requiere el backend real (VITE_USE_MOCK=false).')
  return solicitar(`/api/escenarios/${runId}/configuracion`, undefined, 'No se pudo conectar con el servidor.', 'No se pudo obtener la configuración')
}

/** Modifica la configuración de una corrida en curso; devuelve la configuración resultante. */
export async function actualizarConfiguracion(runId: string, configuracion: Partial<ConfiguracionCorrida>): Promise<ConfiguracionCorrida> {
  if (USE_MOCK) throw new Error('La configuración requiere el backend real (VITE_USE_MOCK=false).')
  return solicitar(`/api/escenarios/${runId}/configuracion`, { method: 'PUT', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(configuracion) }, 'No se pudo conectar con el servidor.', 'No se pudo guardar la configuración')
}

export async function detenerCorrida(runId: string): Promise<EscenarioActivoInfo> {
  if (USE_MOCK) throw new Error('Detener requiere el backend real (VITE_USE_MOCK=false).')
  return solicitar(`/api/escenarios/${runId}/detener`, { method: 'POST' }, 'No se pudo conectar con el servidor.', 'No se pudo detener la corrida')
}

export async function iniciarEscenario(tipo: ParametrosCorrida['escenario'], params: ParametrosCorrida & { archivoPedidosId?: string; archivoBloqueosId?: string; archivoMantenimientoId?: string }): Promise<EscenarioActivoInfo> {
  if (USE_MOCK) {
    if (mockActiveRuns.has(tipo) && mockActiveRuns.get(tipo)?.estado === 'EN_CURSO') {
      throw new ApiError(409, 'CONFLICT', `Ya hay una corrida activa para el escenario ${tipo}`)
    }
    const runId = `mock-${tipo.toLowerCase()}-${Date.now()}`
    const info: EscenarioActivoInfo = { runId, escenario: tipo, estado: 'EN_CURSO', topic: `/topic/sim/${runId}` }
    mockActiveRuns.set(tipo, info)
    return info
  }
  return solicitar(`/api/escenarios/${tipo}/iniciar`, json(params), 'No se pudo conectar con el servidor al iniciar escenario.', 'Error al iniciar escenario')
}

export async function getEscenariosActivos(): Promise<EscenarioActivoInfo[]> {
  if (USE_MOCK) return Array.from(mockActiveRuns.values()).filter((r) => r.estado === 'EN_CURSO')
  try {
    return await solicitar('/api/escenarios/activos', undefined, '', '')
  } catch { return [] }
}

export async function getEstado(runId: string): Promise<Snapshot> {
  if (USE_MOCK) throw new Error('getEstado no requerido en modo mock directo')
  return solicitar(`/api/escenarios/${runId}/estado`, undefined, 'No se pudo obtener el estado del escenario.', 'Error al obtener estado')
}

/** Cambia la velocidad de una simulación en curso (x160, x245, x330, x415 o x500); devuelve el snapshot actualizado. */
export async function cambiarVelocidad(runId: string, factor: number): Promise<Snapshot> {
  if (USE_MOCK) throw new Error('Cambiar la velocidad requiere el backend real (VITE_USE_MOCK=false).')
  return solicitar(`/api/escenarios/${runId}/velocidad`, { method: 'PUT', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ factor }) }, 'No se pudo conectar con el servidor.', 'No se pudo cambiar la velocidad')
}
