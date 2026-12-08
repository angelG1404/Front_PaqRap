import { useEffect, useState, type FormEvent } from 'react'
import { useNavigate } from 'react-router-dom'
import { ALGORITMOS, FLOTA, GRID_ALTO, GRID_ANCHO, HORIZONTE_5D, MODOS, PORCENTAJE_MAXIMO } from '../config/defaults'
import { useSimulation } from '../context/SimulationContext'
import { Card } from '../components/Card'
import { Icon } from '../components/Icon'
import { OrdersUpload } from '../components/OrdersUpload'
import { AlmacenesEditor, AveriasEditor } from '../components/ConfiguracionEditores'
import { validarConfiguracion } from '../services/configuracion'
import { getEscenariosActivos, iniciarEscenario, subirArchivoBloqueos, subirArchivoMantenimiento, subirArchivoPedidos, ApiError } from '../services/api'
import type { EscenarioActivoInfo, ParametrosCorrida } from '../types'

const capacidadDe = (p: ParametrosCorrida, tipo: string) => p.configuracion.vehiculos.find((v) => v.tipo === tipo)?.capacidad ?? NaN
const velocidadDe = (p: ParametrosCorrida, tipo: string) => p.configuracion.vehiculos.find((v) => v.tipo === tipo)?.velocidadKmH ?? NaN

export function ParametersPage() {
  const { parametros, setParametros, archivoPedidos, infoArchivoPedidos, archivoBloqueos, infoArchivoBloqueos, archivoMantenimiento, infoArchivoMantenimiento, setRunId } = useSimulation()
  const [draft, setDraft] = useState<ParametrosCorrida>(() => structuredClone(parametros))
  const navigate = useNavigate()
  const [loading, setLoading] = useState(false)
  const [errorMsg, setErrorMsg] = useState<string | null>(null)
  const [conflictRun, setConflictRun] = useState<EscenarioActivoInfo | null>(null)

  // Archivo ventasAAAAMM: si la fecha de inicio no cae en ese mes, se propone el día del primer pedido.
  const [mesAplicado, setMesAplicado] = useState<string | null>(null)
  const mesArchivo = infoArchivoPedidos?.mes ?? null
  if (mesArchivo && infoArchivoPedidos?.primerPedido && mesArchivo !== mesAplicado) {
    setMesAplicado(mesArchivo)
    if (!draft.fechaInicio.startsWith(mesArchivo)) setDraft({ ...draft, fechaInicio: infoArchivoPedidos.primerPedido })
  }

  const [activeRuns, setActiveRuns] = useState<EscenarioActivoInfo[]>([])
  useEffect(() => {
    let mounted = true
    let pending = false
    const refresh = async () => {
      if (pending) return
      pending = true
      try {
        const runs = await getEscenariosActivos()
        if (mounted) setActiveRuns(runs.filter((run) => run.estado === 'EN_CURSO' && run.escenario !== 'DIARIO'))
      } finally { pending = false }
    }
    void refresh()
    const timer = window.setInterval(() => { void refresh() }, 5000)
    window.addEventListener('focus', refresh)
    return () => { mounted = false; window.clearInterval(timer); window.removeEventListener('focus', refresh) }
  }, [])
  const selectedActiveRun = activeRuns.find((run) => run.escenario === draft.escenario)
  function viewRun(run: EscenarioActivoInfo) {
    setParametros({ ...parametros, escenario: run.escenario })
    setRunId(run.escenario, run.runId)
    navigate('/simulacion/mapa')
  }

  const { verdeMinPct, ambarMinPct } = draft.umbralesSemaforo
  const total = Object.values(draft.flota).reduce((sum, count) => sum + count, 0)
  const thresholdsValid = Number.isFinite(verdeMinPct) && Number.isFinite(ambarMinPct) && ambarMinPct >= 0 && verdeMinPct <= PORCENTAJE_MAXIMO && ambarMinPct < verdeMinPct
  const fleetValid = Object.values(draft.flota).every((n) => Number.isSafeInteger(n) && n >= 0) && total > 0
  const bloqueosValidos = !archivoBloqueos || !!infoArchivoBloqueos?.valido
  const mantenimientoValido = !archivoMantenimiento || !!infoArchivoMantenimiento?.valido
  const problemaConfiguracion = validarConfiguracion(draft.configuracion)
  const canStart = (draft.escenario === 'DIARIO' || !!archivoPedidos) && (draft.escenario === 'DIARIO' || !!infoArchivoPedidos?.valido) && bloqueosValidos && mantenimientoValido && thresholdsValid && fleetValid && !problemaConfiguracion && !!draft.fechaInicio

  function capacidadUnidad(tipo: string, capacidad: number) {
    setDraft((prev) => ({ ...prev, configuracion: { ...prev.configuracion, vehiculos: prev.configuracion.vehiculos.map((v) => v.tipo === tipo ? { ...v, capacidad } : v) } }))
  }

  function velocidadUnidad(tipo: string, velocidadKmH: number) {
    setDraft((prev) => ({ ...prev, configuracion: { ...prev.configuracion, vehiculos: prev.configuracion.vehiculos.map((v) => v.tipo === tipo ? { ...v, velocidadKmH } : v) } }))
  }

  function threshold(key: 'verdeMinPct' | 'ambarMinPct', value: number) {
    setDraft((prev) => ({ ...prev, umbralesSemaforo: { ...prev.umbralesSemaforo, [key]: value } }))
  }

  async function start(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (selectedActiveRun) { viewRun(selectedActiveRun); return }
    if (!canStart || loading) return
    setLoading(true)
    setErrorMsg(null)
    setConflictRun(null)

    try {
      let archivoPedidosId: string | undefined = undefined
      if (draft.escenario !== 'DIARIO' && archivoPedidos) {
        const subida = await subirArchivoPedidos(archivoPedidos)
        if (subida.errores && subida.errores.length > 0) {
          setErrorMsg(`El archivo contiene errores reportados por el backend en las líneas: ${subida.errores.map(e => e.linea).join(', ')}`)
          setLoading(false)
          return
        }
        archivoPedidosId = subida.archivoId
      }
      let archivoBloqueosId: string | undefined = undefined
      if (draft.escenario !== 'DIARIO' && archivoBloqueos) {
        const subida = await subirArchivoBloqueos(archivoBloqueos)
        if (subida.errores.length > 0) {
          setErrorMsg(`El archivo de bloqueos contiene errores reportados por el backend en las líneas: ${subida.errores.map(e => e.linea).join(', ')}`)
          setLoading(false)
          return
        }
        archivoBloqueosId = subida.archivoId
      }
      let archivoMantenimientoId: string | undefined = undefined
      if (draft.escenario !== 'DIARIO' && archivoMantenimiento) {
        const subida = await subirArchivoMantenimiento(archivoMantenimiento)
        if (subida.errores.length > 0) {
          setErrorMsg(`El archivo de mantenimiento contiene errores reportados por el backend en las líneas: ${subida.errores.map(e => e.linea).join(', ')}`)
          setLoading(false)
          return
        }
        archivoMantenimientoId = subida.archivoId
      }

      const res = await iniciarEscenario(draft.escenario, {
        ...draft,
        archivoPedidosId,
        archivoBloqueosId,
        archivoMantenimientoId,
      })

      setRunId(draft.escenario, res.runId)
      setParametros(draft)
      navigate('/simulacion/mapa')
    } catch (err) {
      if (err instanceof ApiError && err.status === 409) {
        const activa = (await getEscenariosActivos()).find((r) => r.escenario === draft.escenario)
        if (activa) setConflictRun(activa)
        setErrorMsg(`Ya hay una simulación ${draft.escenario} en curso. Puedes verla o detenerla desde el mapa.`)
      } else {
        setErrorMsg(err instanceof Error ? err.message : 'Error al iniciar corrida.')
      }
    } finally {
      setLoading(false)
    }
  }

  return <form onSubmit={start} className="parameters">
    {activeRuns.length > 0 && <section className="card mb-4 active-run-panel" aria-label="Simulaciones en curso"><h2>Simulaciones en curso</h2>{activeRuns.map((run) => <div key={run.runId} className="flex items-center justify-between gap-3 mt-3"><span>{run.escenario === '5D' ? 'Simulación 5D' : 'Colapso Logístico'} en curso</span><button type="button" className="back-parameters view-run-button" onClick={() => viewRun(run)}>Ver corrida</button></div>)}</section>}
    {errorMsg && <div className="run-alert mb-4 p-3 bg-red-100 text-red-800 rounded flex items-center justify-between">
      <span>{errorMsg}</span>
      {conflictRun && <button type="button" className="secondary-button ml-4 view-run-button" onClick={() => {
        viewRun(conflictRun)
      }}>Ver corrida activa</button>}
    </div>}

    <div className="top-grid"><OrdersUpload />
      <Card title="Configuración de la Corrida" subtitle="Parámetros técnicos y asignación" icon="settings" tone="orange">
        <fieldset><legend className="field-label">MODO DE SIMULACIÓN</legend><div className="mode-options">{MODOS.map((mode) => <label key={mode.id} className={`mode-option ${draft.escenario === mode.id ? 'selected' : ''}`}><div><strong>{mode.nombre}</strong><input type="radio" name="escenario" value={mode.id} checked={draft.escenario === mode.id} onChange={() => setDraft({ ...draft, escenario: mode.id })} /></div><p>{mode.descripcion}</p></label>)}</div></fieldset>

        <label className="field-label mt-3" htmlFor="algoritmo">ALGORITMO</label><select id="algoritmo" value={draft.algoritmo} onChange={(e) => setDraft({ ...draft, algoritmo: e.target.value as ParametrosCorrida['algoritmo'] })}>{ALGORITMOS.map((algoritmo) => <option key={algoritmo}>{algoritmo}</option>)}</select>
        <label className="field-label mt-3" htmlFor="fecha">FECHA Y HORA DE INICIO</label><input id="fecha" type="datetime-local" step="60" required value={draft.fechaInicio.length === 10 ? `${draft.fechaInicio}T00:00` : draft.fechaInicio.slice(0, 16)} onChange={(e) => setDraft({ ...draft, fechaInicio: e.target.value })} /><p className="date-hint">{mesArchivo ? `Pedidos de ${new Date(`${mesArchivo}-01T00:00`).toLocaleDateString('es-PE', { month: 'long', year: 'numeric' })}: cada pedido aparece en su fecha real (12d02h08m = día 12 a las 02:08). La corrida empieza en esta fecha y hora y toma los pedidos desde ese momento.` : 'Con un archivo ventasAAAAMM cada pedido aparece en su fecha real. Con otro nombre, el día 01 del archivo corresponde a esta fecha.'}</p>
        <div className="horizon"><span>HORIZONTE ESTIMADO</span><strong>{draft.escenario === '5D' ? `${HORIZONTE_5D.dias} días simulados (${HORIZONTE_5D.horas} h)` : draft.escenario === 'COLAPSO' ? 'Hasta el colapso' : 'Continuo'}</strong></div>
      </Card>
    </div>
    <div className="bottom-grid">
      <Card title="Umbrales de Semaforización" subtitle="Configuración editable de holgura SLA (%)" icon="light" tone="green">
        <div className="threshold green"><span className="status-dot" /><div><strong>Verde — A tiempo</strong><small>Holgura holgada</small></div><label>≥ <input aria-label="Umbral mínimo verde" type="number" min={0} max={PORCENTAJE_MAXIMO} required value={Number.isNaN(verdeMinPct) ? '' : verdeMinPct} onChange={(e) => threshold('verdeMinPct', e.target.valueAsNumber)} /> %</label></div>
        <div className="threshold amber"><span className="status-dot" /><div><strong>Ámbar — En riesgo</strong><small>Atención preventiva</small></div><label><input aria-label="Umbral mínimo ámbar" type="number" min={0} max={PORCENTAJE_MAXIMO} required value={Number.isNaN(ambarMinPct) ? '' : ambarMinPct} onChange={(e) => threshold('ambarMinPct', e.target.valueAsNumber)} /> – &lt; {Number.isNaN(verdeMinPct) ? '—' : verdeMinPct} %</label></div>
        <div className="threshold red"><span className="status-dot" /><div><strong>Rojo — Vencido/Crítico</strong><small>Plazo superado</small></div><label>&lt; <input aria-label="Límite superior rojo" type="number" min={0} max={PORCENTAJE_MAXIMO} required value={Number.isNaN(ambarMinPct) ? '' : ambarMinPct} onChange={(e) => threshold('ambarMinPct', e.target.valueAsNumber)} /> %</label></div>
        {!thresholdsValid && <p className="validation-error">Usa porcentajes entre 0 y {PORCENTAJE_MAXIMO}, con ámbar menor que verde.</p>}
      </Card>
      <Card title="Flota Disponible" subtitle="Parámetros técnicos y capacidades" icon="truck" tone="purple" badge={`${FLOTA.length} Tipos`}>
        <div className="table-scroll"><table className="fleet-table"><thead><tr><th>TIPO</th><th>CANT.</th><th>CAPACIDAD</th><th>COSTO/KM</th><th>VEL.</th></tr></thead><tbody>{FLOTA.map((vehicle) => <tr key={vehicle.id}><td><span className="vehicle-dot" style={{ background: vehicle.color }} />{vehicle.nombre}</td><td><input type="number" aria-label={`Cantidad de ${vehicle.nombre}`} min={0} step={1} required value={Number.isNaN(draft.flota[vehicle.id]) ? '' : draft.flota[vehicle.id]} onChange={(event) => setDraft({ ...draft, flota: { ...draft.flota, [vehicle.id]: event.target.valueAsNumber } })} /></td><td><input type="number" aria-label={`Capacidad de ${vehicle.nombre}`} min={1} max={1000} step={1} required value={Number.isNaN(capacidadDe(draft, vehicle.id)) ? '' : capacidadDe(draft, vehicle.id)} onChange={(event) => capacidadUnidad(vehicle.id, event.target.valueAsNumber)} /> paq.</td><td>S/ {vehicle.costoKm.toFixed(2)}</td><td><input type="number" aria-label={`Velocidad de ${vehicle.nombre}`} min={1} max={120} step={1} required value={Number.isNaN(velocidadDe(draft, vehicle.id)) ? '' : velocidadDe(draft, vehicle.id)} onChange={(event) => velocidadUnidad(vehicle.id, event.target.valueAsNumber)} /> km/h</td></tr>)}</tbody></table></div>
        <p className="note">ⓘ La cantidad de unidades solo se define al inicio de la corrida; la capacidad y la velocidad de cada tipo también se pueden cambiar con la corrida en marcha (botón Configuración del mapa). Al iniciar, todas las unidades parten del almacén central.</p><p className="fleet-total"><span>Flota total configurada</span><strong>{Number.isNaN(total) ? '—' : total} unidades</strong></p>
        {!fleetValid && <p className="validation-error">Ingresa cantidades enteras no negativas y al menos una unidad.</p>}
      </Card>
      <Card title="Red de Almacenes" subtitle="Ubicación y capacidad editables" icon="warehouse" tone="teal" badge={`${draft.configuracion.almacenes.length} Nodos`}>
        <AlmacenesEditor valor={draft.configuracion.almacenes} onChange={(almacenes) => setDraft({ ...draft, configuracion: { ...draft.configuracion, almacenes } })} />
        <p className="note">ⓘ El central tiene inventario infinito; los intermedios se recargan a las 23:59:59.</p>
        <p className="fleet-total"><span>Cuadrícula táctica</span><strong>Red {GRID_ANCHO} × {GRID_ALTO} km</strong></p>
      </Card>
    </div>
    <div className="mt-4"><Card title="Reglas de Avería" subtitle="Atributos de los tipos 1, 2 y 3 (editables)" icon="settings" tone="orange">
      <AveriasEditor valor={draft.configuracion.averias} onChange={(averias) => setDraft({ ...draft, configuracion: { ...draft.configuracion, averias } })} />
      {problemaConfiguracion && <p className="validation-error">{problemaConfiguracion}</p>}
    </Card></div>
    <div className={`start-panel ${selectedActiveRun ? 'active-run-panel' : ''}`}>{selectedActiveRun ? <><button type="button" className="start-button view-run-button" onClick={() => viewRun(selectedActiveRun)}><Icon name="map" />Ver corrida</button><p>Ya hay una corrida de este escenario en curso.</p></> : <><button type="submit" className="start-button" disabled={!canStart || loading}><Icon name="play" />{loading ? 'Iniciando...' : 'Iniciar Corrida'}<Icon name="arrow" /></button><p className={canStart ? 'ready' : ''}>{canStart ? '✓ Con la configuración validada, puedes iniciar la corrida.' : 'Revisa la configuración y los archivos de entrada para iniciar la corrida.'}</p></>}</div>
  </form>
}
