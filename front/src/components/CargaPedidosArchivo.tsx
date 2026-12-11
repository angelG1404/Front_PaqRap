import { useRef, useState } from 'react'
import { cargarPedidosEnCorrida, type CargaPedidosDiaria } from '../services/api'
import { Icon } from './Icon'

interface Props {
  runId: string
  disponible: boolean
}

/**
 * Carga de pedidos desde un archivo en la operación diaria, con el mismo formato que los archivos de ventas
 * (##d##h##m:posX,posY,cIdCliente,qq,hl). El día es del mes en curso (o del mes del nombre ventasAAAAMM): los registros
 * cuyo momento ya pasó entran ahora y su plazo corre desde ahora; los futuros entran a su hora.
 */
export function CargaPedidosArchivo({ runId, disponible }: Props) {
  const [archivo, setArchivo] = useState<File | null>(null)
  const [enviando, setEnviando] = useState(false)
  const [resultado, setResultado] = useState<(CargaPedidosDiaria & { nombre: string }) | null>(null)
  const [error, setError] = useState('')
  const input = useRef<HTMLInputElement>(null)

  async function cargar() {
    if (!archivo || enviando) return
    setEnviando(true); setError(''); setResultado(null)
    try {
      const r = await cargarPedidosEnCorrida(runId, archivo)
      setResultado({ ...r, nombre: archivo.name })
      setArchivo(null)
      if (input.current) input.current.value = ''
    } catch (cause) {
      setError(cause instanceof Error ? cause.message : 'No se pudieron cargar los pedidos.')
    } finally { setEnviando(false) }
  }

  const sinPedidos = resultado && resultado.registrados + resultado.programados === 0
  return <section className="register-order-form bulk-orders" aria-label="Cargar pedidos desde archivo">
    <div className="register-order-heading"><Icon name="upload" /><h3>Carga de pedidos por archivo</h3><span>LOTE</span></div>
    <p className="register-note">Mismo formato que los archivos de ventas: <code>##d##h##m:posX,posY,cIdCliente,qq,hl</code> (p. ej. <code>10d14h30m:1,49,c9999,70,4</code>). El día es del mes en curso: si ese momento ya pasó, el pedido entra ahora y su plazo corre desde ahora; si es futuro, entra a esa hora. También vale la línea sin hora (<code>1,49,c9999,70,4</code>): entra ahora.</p>
    <label className="bulk-orders-file">
      <input ref={input} type="file" accept=".txt,.csv" disabled={!disponible || enviando} onChange={(e) => { setArchivo(e.target.files?.[0] ?? null); setResultado(null); setError('') }} />
    </label>
    <button className="register-submit" type="button" disabled={!disponible || !archivo || enviando} onClick={() => void cargar()}><Icon name="upload" />{enviando ? 'Cargando…' : 'Cargar pedidos'}</button>
    {error && <p className="register-error" role="alert">{error}</p>}
    {resultado && <div className={sinPedidos ? 'register-error' : 'register-success'} role="status">
      <strong>{sinPedidos ? `✗ ${resultado.nombre}: ningún pedido válido` : `✓ ${resultado.nombre}: ${resultado.registrados} pedidos registrados ahora${resultado.programados ? ` · ${resultado.programados} programados para más tarde` : ''}`}</strong>
      {resultado.errores.length > 0 && <span>{resultado.errores.length} líneas con error{resultado.errores.slice(0, 3).map((e) => ` · línea ${e.linea}: ${e.mensaje}`).join('')}</span>}
    </div>}
  </section>
}
