import { useState } from 'react'
import { cambiarVelocidad } from '../services/api'

interface Props {
  runId: string
  actual?: number
  opciones: number[]
  disponible: boolean
  compacto?: boolean
}

/** Velocidad de la simulación, modificable mientras corre: x160 (más lento) a x500 (más rápido). */
export function SelectorVelocidad({ runId, actual, opciones, disponible, compacto }: Props) {
  const [pendiente, setPendiente] = useState<number | null>(null)
  const [error, setError] = useState<string | null>(null)
  const elegida = pendiente ?? actual

  async function elegir(factor: number) {
    if (factor === actual || pendiente !== null) return
    setPendiente(factor)
    setError(null)
    try { await cambiarVelocidad(runId, factor) } catch (err) { setError(err instanceof Error ? err.message : 'No se pudo cambiar la velocidad.') }
    finally { setPendiente(null) }
  }

  return <div className={`speed-selector ${compacto ? 'compact' : ''}`}>
    {!compacto && <span id={`velocidad-${runId}`}>Velocidad</span>}
    <div role="group" aria-labelledby={compacto ? undefined : `velocidad-${runId}`} aria-label={compacto ? 'Velocidad de la simulación' : undefined}>
      {opciones.map((factor) => <button type="button" key={factor} aria-pressed={elegida === factor} disabled={!disponible || pendiente !== null}
        title={factor === opciones[0] ? 'Más lento' : factor === opciones[opciones.length - 1] ? 'Más rápido' : undefined}
        onClick={() => void elegir(factor)}>x{factor}</button>)}
    </div>
    {error && <small role="alert">{error}</small>}
  </div>
}
