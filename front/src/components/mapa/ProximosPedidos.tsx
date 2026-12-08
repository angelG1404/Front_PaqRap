import { useState } from 'react'
import type { Snapshot } from '../../types/snapshot'
import { formatFechaHoraMinuto, readableSimTime } from '../../services/simulationTime'

/** "en 2 h 05 min" / "en 12 min" / "ahora". */
function faltan(minutos: number): string {
  if (minutos <= 0) return 'ahora'
  const h = Math.floor(minutos / 60), m = minutos % 60
  if (h >= 24) return `en ${Math.floor(h / 24)} d ${h % 24} h`
  return h ? `en ${h} h ${String(m).padStart(2, '0')} min` : `en ${m} min`
}

/**
 * Lista inferior de la simulación: pedidos del archivo subido que todavía no ingresan, del más próximo al más
 * lejano, con la hora en que llegarán y su plazo. Se puede plegar para dejar más espacio al mapa.
 */
export function ProximosPedidos({ snapshot }: { snapshot: Snapshot | null }) {
  const [abierto, setAbierto] = useState(true)
  const lista = snapshot?.proximosPedidos ?? []
  const total = snapshot?.metricas.pedidosPorIngresar ?? lista.length
  const paquetes = lista.reduce((suma, p) => suma + p.cantidad, 0)

  return <section className={`upcoming-orders ${abierto ? '' : 'closed'}`} aria-label="Pedidos por llegar">
    <button type="button" className="upcoming-toggle" aria-expanded={abierto} aria-controls="upcoming-orders-list" onClick={() => setAbierto(!abierto)}>
      <span>{abierto ? '▾' : '▴'}</span>
      <strong>Pedidos por llegar</strong>
      <small>{total} en el archivo{lista.length && lista.length < total ? ` · se muestran los próximos ${lista.length}` : ''}{lista.length ? ` · siguiente ${faltan(lista[0].faltanMin)}` : ''}</small>
    </button>
    <div id="upcoming-orders-list" className="upcoming-scroll" hidden={!abierto}>
      {lista.length ? <table>
        <thead><tr><th>Pedido</th><th>Cliente</th><th>Llega</th><th>Falta</th><th>Destino</th><th>Cant.</th><th>Plazo</th><th>Vence</th></tr></thead>
        <tbody>{lista.map((p) => <tr key={p.id}>
          <td>{p.id}</td><td>{p.clienteId}</td>
          <td><time dateTime={p.llegadaIso}>{formatFechaHoraMinuto(p.llegadaIso)}</time></td>
          <td>{faltan(p.faltanMin)}</td>
          <td>({p.x}, {p.y})</td><td>{p.cantidad} paq.</td><td>{p.plazoHoras} h</td>
          <td>{readableSimTime(p.deadline)}</td>
        </tr>)}</tbody>
        <tfoot><tr><td colSpan={5}>Próximos {lista.length}</td><td>{paquetes} paq.</td><td colSpan={2} /></tr></tfoot>
      </table> : <p className="no-results">{snapshot ? 'Ya ingresaron todos los pedidos del archivo.' : 'Esperando datos…'}</p>}
    </div>
  </section>
}
