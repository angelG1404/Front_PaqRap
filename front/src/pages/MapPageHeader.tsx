import { type ReactNode } from 'react'
import { Link } from 'react-router-dom'
import { FLOTA } from '../config/defaults'
import { ICONOS_TIPO, NOMBRES_TIPO } from '../config/theme'
import type { Snapshot, TipoVehiculo } from '../types/snapshot'
import { formatDuration, formatFechaHoraMinuto, formatTranscurrido, readableSimTime } from '../services/simulationTime'
import { useHoraActual } from '../hooks/useHoraActual'
import { USE_MOCK } from '../services/api'
import { Icon } from '../components/Icon'
import { Ocupacion } from '../components/mapa/Ocupacion'
import { SelectorVelocidad } from '../components/SelectorVelocidad'

/** "lunes, 16 de noviembre de 2026" a partir del ISO local del dispositivo. */
function fechaReal(iso: string): string {
  const texto = new Date(`${iso.slice(0, 10)}T12:00:00`).toLocaleDateString('es-PE', { weekday: 'long', day: 'numeric', month: 'long', year: 'numeric' })
  return texto.charAt(0).toUpperCase() + texto.slice(1)
}

interface Props {
  snapshot: Snapshot | null; escenario: Snapshot['escenario']; onDetener?: () => void; deteniendo?: boolean; acciones?: ReactNode
  /** Encabezado reducido a una franja: deja más alto para el mapa. */
  colapsado?: boolean; onAlternarColapso?: () => void
}

export function MapPageHeader({ snapshot, escenario, onDetener, deteniendo, acciones, colapsado = false, onAlternarColapso }: Props) {
  const ahora = useHoraActual()
  const daily = escenario === 'DIARIO'
  const estado = snapshot?.estado
  const flota = snapshot?.metricas.flota
  // No hay almuerzo común: cada unidad almuerza 1 h por turno a su hora; se indica cuántas están detenidas ahora.
  const almorzando = snapshot?.metricas.vehiculosEnParada ?? snapshot?.vehiculos.filter((v) => v.enParada).length ?? 0
  // Unidades que ahora mismo dejaron su ruta para volver por pedidos urgentes (replanificación por urgencia).
  const desviadas = snapshot?.vehiculos.filter((v) => v.desvio).length ?? 0
  const titulo = daily ? 'Operación diaria' : escenario === '5D' ? 'Simulación 5D' : 'Colapso logístico'
  const reloj = daily ? formatFechaHoraMinuto(ahora) : snapshot ? formatFechaHoraMinuto(snapshot.simTimeIso) : '—'
  const opciones = !daily && !USE_MOCK ? snapshot?.velocidadesDisponibles ?? [] : []
  const velocidad = (compacto: boolean) => snapshot && opciones.length > 0
    ? <SelectorVelocidad runId={snapshot.runId} actual={snapshot.factorVelocidad} opciones={opciones} disponible={estado === 'EN_CURSO'} compacto={compacto} />
    : null
  const detener = !daily && onDetener && estado === 'EN_CURSO'
    ? <button type="button" className="stop-button" onClick={onDetener} disabled={deteniendo}>■ {deteniendo ? 'Deteniendo…' : 'Detener'}</button>
    : null

  return <div className={`workspace-header ${colapsado ? 'collapsed' : ''}`}>
    <header className="workspace-navigation">
      {colapsado
        ? <div className="header-compact" aria-label="Resumen de la corrida">
          <strong>{titulo}</strong>
          <time dateTime={daily ? ahora : snapshot?.simTimeIso}>{reloj}</time>
          <span>Entregados <b>{snapshot?.metricas.entregados ?? '—'} / {snapshot?.metricas.pedidosTotal ?? '—'}</b></span>
          {estado === 'EN_CURSO' && almorzando > 0 && <span className="workspace-lunch">❚❚ {almorzando} almorzando</span>}
          {estado === 'EN_CURSO' && desviadas > 0 && <span className="workspace-diversion">↺ {desviadas} desviadas</span>}
          {velocidad(true)}
          {detener}
        </div>
        : <p>{daily ? 'Operación diaria' : 'Módulo de simulación'} <span>/</span> <strong>Mapa en vivo</strong></p>}
      <div>
        {!colapsado && <span className="today-badge" title="Fecha y hora reales del dispositivo"><time dateTime={ahora}>Hoy · {fechaReal(ahora)}</time><small>{ahora.slice(11, 16)}</small></span>}
        {USE_MOCK && <span className="demo-badge">Demostración</span>}
        {!daily && !colapsado && <Link to="/simulacion/parametros" className="back-parameters">← Parámetros</Link>}
        {!colapsado && acciones}
        {onAlternarColapso && <button type="button" className="header-toggle" aria-expanded={!colapsado} aria-controls="workspace-header-detalle" onClick={onAlternarColapso}
          title={colapsado ? 'Mostrar el encabezado completo' : 'Ocultar el encabezado para ampliar el mapa'}>{colapsado ? '▾ Mostrar encabezado' : '▴ Ocultar encabezado'}</button>}
      </div>
    </header>
    <div id="workspace-header-detalle" hidden={colapsado}>
      <div className="workspace-overview">
        <div className="workspace-scenario"><h1>{titulo}</h1>
          <span>Inicio <time dateTime={snapshot?.inicioIso}>{snapshot?.inicioIso ? formatFechaHoraMinuto(snapshot.inicioIso) : '—'}</time></span>
          <span className={`workspace-status status-${estado ?? 'CONECTANDO'}`}>● {estado === 'COLAPSADO' ? 'Colapsada / congelada' : estado === 'FINALIZADO' ? 'Finalizada' : estado === 'DETENIDA' ? 'Detenida' : estado === 'EN_CURSO' ? 'En curso' : 'Conectando'}</span>
          {estado === 'EN_CURSO' && almorzando > 0 && <span className="workspace-lunch" title="Cada unidad almuerza 1 h por turno (fuera de la primera y la última hora): cuando queda libre en el almacén o, si está ocupada, a su hora límite (distinta para cada unidad)">❚❚ {almorzando} {almorzando === 1 ? 'unidad almorzando' : 'unidades almorzando'}</span>}
          {estado === 'EN_CURSO' && desviadas > 0 && <span className="workspace-diversion" title="Replanificación por urgencia: dejaron su ruta (su carga podía esperar) y vuelven a un almacén para salir con pedidos urgentes que de otro modo llegarían tarde">↺ {desviadas} {desviadas === 1 ? 'unidad desviada' : 'unidades desviadas'} por urgencia</span>}
        </div>
        <Ocupacion snapshot={snapshot} />
        {detener}
      </div>
      <div className="workspace-telemetry">
        <div className="workspace-main-clock"><span>{daily ? 'Fecha y hora actual' : 'Momento simulado'}</span>
          <time dateTime={daily ? ahora : snapshot?.simTimeIso}>{reloj}{!daily && snapshot && <small> | {readableSimTime(snapshot.simTime).replace(/ · .*/, '')}</small>}</time>
        </div>
        <div className="workspace-time-group">
          {!daily && <div><span>Transcurrido simulado</span><strong>{snapshot ? formatTranscurrido(snapshot.inicioIso, snapshot.simTimeIso) : '—'}</strong></div>}
          <div><span>{daily ? 'Duración de operación' : 'Duración real'}</span><strong>{snapshot?.duracionSeg !== undefined ? formatDuration(snapshot.duracionSeg) : '—'}</strong></div>
          {!daily && !opciones.length && <div><span>Velocidad</span><strong>{snapshot?.factorVelocidad ? `x${snapshot.factorVelocidad}` : '—'}</strong></div>}
        </div>
        <div className="workspace-deliveries"><span>Pedidos entregados</span><strong>{snapshot?.metricas.entregados ?? '—'} / {snapshot?.metricas.pedidosTotal ?? '—'}</strong></div>
        <div className="workspace-fleet"><span>Flota</span><div>{FLOTA.map((item) => { const tipo = item.id.toUpperCase() as TipoVehiculo; return <span key={item.id} title={NOMBRES_TIPO[tipo]}><Icon name={ICONOS_TIPO[tipo]} />{flota?.[item.id] ?? '—'}<span className="sr-only">{NOMBRES_TIPO[tipo]}</span></span> })}</div></div>
        {velocidad(false)}
      </div>
    </div>
  </div>
}
