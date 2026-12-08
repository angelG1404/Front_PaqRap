import type { Snapshot } from '../../types/snapshot'
import { horaDe } from '../../config/theme'

/** Minutos simulados antes del almuerzo o la cena en que se avisa que la flota se va a detener. */
const AVISO_PREVIO_MIN = 30

function minutosEntre(desdeIso?: string, hastaIso?: string): number | null {
  if (!desdeIso || !hastaIso) return null
  const desde = Date.parse(desdeIso), hasta = Date.parse(hastaIso)
  return Number.isNaN(desde) || Number.isNaN(hasta) ? null : (hasta - desde) / 60000
}

function enMinutos(minutos: number): string {
  const m = Math.max(1, Math.ceil(minutos))
  return m >= 60 ? `${Math.floor(m / 60)} h ${String(m % 60).padStart(2, '0')} min` : `${m} min`
}

/**
 * Aviso grande sobre el mapa para el almuerzo (14:00–15:00) y la cena (19:00–20:00): toda la flota se detiene una hora,
 * lo que a velocidad alta dura pocos segundos reales y puede parecer que la simulación se trabó. Avisa un poco antes,
 * y durante la parada muestra cuánto falta para que las unidades retomen, con una barra de avance.
 */
export function AvisoParadaComida({ snapshot }: { snapshot: Snapshot | null }) {
  const parada = snapshot?.paradaComida
  if (!snapshot || !parada || snapshot.estado !== 'EN_CURSO') return null
  const detenidas = snapshot.metricas.vehiculosEnParada ?? snapshot.vehiculos.filter((v) => v.enParada).length
  const transcurrido = minutosEntre(parada.inicioIso, snapshot.simTimeIso)
  const restante = minutosEntre(snapshot.simTimeIso, parada.finIso)

  if (parada.activo) {
    const avance = transcurrido !== null && parada.duracionMin > 0 ? Math.min(1, Math.max(0, transcurrido / parada.duracionMin)) : 0
    return <div className="lunch-notice active" role="status" aria-live="polite">
      <span className="lunch-notice-icon" aria-hidden="true"><i /><i /></span>
      <div className="lunch-notice-body">
        <strong>{parada.nombre}: flota detenida</strong>
        <span>{detenidas} {detenidas === 1 ? 'unidad detenida' : 'unidades detenidas'} de {horaDe(parada.inicio)} a {horaDe(parada.fin)} · retoman{restante !== null && restante > 0 ? ` en ${enMinutos(restante)}` : ''} a las {horaDe(parada.fin)}</span>
        <span className="lunch-notice-bar" role="progressbar" aria-label={`Avance de la parada de ${parada.nombre.toLowerCase()}`} aria-valuemin={0} aria-valuemax={100} aria-valuenow={Math.round(avance * 100)}><i style={{ width: `${avance * 100}%` }} /></span>
      </div>
    </div>
  }

  const faltan = minutosEntre(snapshot.simTimeIso, parada.inicioIso)
  if (faltan === null || faltan <= 0 || faltan > AVISO_PREVIO_MIN) return null
  return <div className="lunch-notice soon" role="status" aria-live="polite">
    <span className="lunch-notice-icon" aria-hidden="true"><i /><i /></span>
    <div className="lunch-notice-body">
      <strong>{parada.nombre} en {enMinutos(faltan)}</strong>
      <span>Toda la flota se detendrá de {horaDe(parada.inicio)} a {horaDe(parada.fin)} y luego retomará su ruta.</span>
    </div>
  </div>
}
