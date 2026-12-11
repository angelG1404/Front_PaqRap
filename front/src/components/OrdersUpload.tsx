import { useEffect, useRef, useState } from 'react'
import { EXTENSIONES_PEDIDOS, MAX_ERRORES_VISIBLES } from '../config/defaults'
import { useSimulation } from '../context/SimulationContext'
import { leerArchivo, leerArchivoPedidos, validarBloqueos, validarMantenimiento } from '../services/validarPedidos'
import type { ArchivoPedidosInfo } from '../types'
import { Card } from './Card'
import { Icon } from './Icon'

function FileResult({ info, unidad, onRemove }: { info: ArchivoPedidosInfo; unidad: string; onRemove: () => void }) {
  return <div className={`file-result ${info.valido ? 'success' : 'error'}`}><div className="flex items-center justify-between gap-3"><strong>{info.valido ? '✓ Validado' : 'Con errores'}</strong><button type="button" className="text-button" onClick={onRemove}>Quitar archivo</button></div><p className="break-all font-semibold mt-2">{info.nombre}</p><p>{info.totalPedidos} {unidad} válidos · {new Intl.NumberFormat('es-PE').format(info.tamanoBytes)} bytes</p>
    {unidad === 'pedidos' && info.valido && (info.mes
      ? <p className="mt-1 font-semibold">Mes del archivo: {new Date(`${info.mes}-01T00:00`).toLocaleDateString('es-PE', { month: 'long', year: 'numeric' })} · cada pedido sale en su fecha real</p>
      : <p className="mt-1 font-semibold text-amber-700">⚠ No se reconoce el mes en el nombre (ventasAAAAMM): el día 01 del archivo se tomará como la fecha de inicio.</p>)}
    {!!info.errores.length && <><p className="mt-2 font-semibold">{info.errores.length} errores en total</p><ul>{info.errores.slice(0, MAX_ERRORES_VISIBLES).map((error, i) => <li key={i}>{error.linea ? `Línea ${error.linea}: ` : ''}{error.mensaje}</li>)}</ul>{info.errores.length > MAX_ERRORES_VISIBLES && <p>Se muestran las primeras {MAX_ERRORES_VISIBLES} líneas inválidas.</p>}</>}
  </div>
}

export function OrdersUpload() {
  const { archivoPedidos, infoArchivoPedidos: info, setArchivo, archivoBloqueos, infoArchivoBloqueos, setArchivoBloqueos, archivoMantenimiento, infoArchivoMantenimiento, setArchivoMantenimiento } = useSimulation()
  const input = useRef<HTMLInputElement>(null)
  const inputBloqueos = useRef<HTMLInputElement>(null)
  const inputMantenimiento = useRef<HTMLInputElement>(null)
  const request = useRef(0)
  const [reading, setReading] = useState(false)
  const [dragging, setDragging] = useState(false)
  useEffect(() => () => { request.current++ }, [])
  async function select(file?: File) {
    if (!file) return
    const id = ++request.current
    setReading(true)
    setArchivo(file, null)
    try {
      const result = await leerArchivoPedidos(file)
      if (id === request.current) setArchivo(file, result)
    } catch (error) {
      if (id === request.current) setArchivo(file, { nombre: file.name, tamanoBytes: file.size, totalPedidos: 0, valido: false, errores: [{ linea: 0, mensaje: error instanceof Error ? error.message : 'No se pudo leer el archivo.' }] })
    } finally { if (id === request.current) setReading(false) }
  }
  async function selectBloqueos(file?: File) {
    if (!file) return
    setArchivoBloqueos(file, null)
    try { setArchivoBloqueos(file, await leerArchivo(file, validarBloqueos)) }
    catch (error) { setArchivoBloqueos(file, { nombre: file.name, tamanoBytes: file.size, totalPedidos: 0, valido: false, errores: [{ linea: 0, mensaje: error instanceof Error ? error.message : 'No se pudo leer el archivo.' }] }) }
  }
  async function selectMantenimiento(file?: File) {
    if (!file) return
    setArchivoMantenimiento(file, null)
    try { setArchivoMantenimiento(file, await leerArchivo(file, validarMantenimiento)) }
    catch (error) { setArchivoMantenimiento(file, { nombre: file.name, tamanoBytes: file.size, totalPedidos: 0, valido: false, errores: [{ linea: 0, mensaje: error instanceof Error ? error.message : 'No se pudo leer el archivo.' }] }) }
  }
  function remove() { request.current++; setReading(false); setArchivo(null, null); if (input.current) input.current.value = '' }
  return <Card title="Archivos de Entrada" subtitle="Carga los pedidos y, si quieres, los bloqueos viales y el mantenimiento preventivo" icon="file" badge={info?.valido ? '● Obligatorio listo' : 'Obligatorio'}>
    <input ref={input} type="file" className="sr-only" tabIndex={-1} aria-label="Archivo de pedidos" onChange={(event) => { void select(event.target.files?.[0]); event.target.value = '' }} />
    <div className={`dropzone ${dragging ? 'dragging' : ''}`} onDragOver={(event) => { event.preventDefault(); setDragging(true) }} onDragLeave={() => setDragging(false)} onDrop={(event) => { event.preventDefault(); setDragging(false); void select(event.dataTransfer.files[0]) }}>
      <span className="upload-icon"><Icon name="upload" /></span><h3>Archivo de pedidos <span className="required">REQUERIDO</span></h3>
      <p>Arrastra y suelta tu archivo aquí</p><span className="muted">o selecciónalo desde tu equipo</span>
      <button type="button" className="secondary-button" onClick={() => input.current?.click()}>{archivoPedidos ? 'Reemplazar archivo' : 'Seleccionar archivo'}</button>
    </div>
    <div aria-live="polite" aria-busy={reading}>
      {reading && <p className="mt-3 text-sm">Leyendo y validando {archivoPedidos?.name}…</p>}
      {info && <FileResult info={info} unidad="pedidos" onRemove={remove} />}
    </div>
    <p className="file-hint">Nombre: ventasAAAAMM (p. ej. ventas202612.txt = diciembre 2026) · Registro: ##d##h##m:posX,posY,cIdCliente,qq,hl (p. ej. 12d02h08m:2,50,c2834,24,4)</p>

    <div className="optional-file">
      <input ref={inputBloqueos} type="file" className="sr-only" tabIndex={-1} aria-label="Archivo de bloqueos" accept={EXTENSIONES_PEDIDOS.join(',')} onChange={(event) => { void selectBloqueos(event.target.files?.[0]); event.target.value = '' }} />
      <div className="optional-file-row"><div><h3>Archivo de bloqueos <span className="optional">OPCIONAL</span></h3><p>Calles cerradas por intervalos; el planificador las rodea.</p></div>
        <button type="button" className="secondary-button" onClick={() => inputBloqueos.current?.click()}>{archivoBloqueos ? 'Reemplazar' : 'Seleccionar'}</button></div>
      {infoArchivoBloqueos && <FileResult info={infoArchivoBloqueos} unidad="bloqueos" onRemove={() => setArchivoBloqueos(null, null)} />}
      <p className="file-hint">Formato: DDdHHhMMm-DDdHHhMMm:x1,y1,x2,y2,… (tramos horizontales o verticales)</p>
    </div>

    <div className="optional-file">
      <input ref={inputMantenimiento} type="file" className="sr-only" tabIndex={-1} aria-label="Archivo de mantenimiento preventivo" onChange={(event) => { void selectMantenimiento(event.target.files?.[0]); event.target.value = '' }} />
      <div className="optional-file-row"><div><h3>Mantenimiento preventivo <span className="optional">OPCIONAL</span></h3><p>Cada unidad listada queda fuera de servicio todo ese día (de 00:00 a 23:59). Si está en ruta a las 00:00, vuelve al almacén central; el planificador evita asignarle rutas que crucen esa hora.</p></div>
        <button type="button" className="secondary-button" onClick={() => inputMantenimiento.current?.click()}>{archivoMantenimiento ? 'Reemplazar' : 'Seleccionar'}</button></div>
      {infoArchivoMantenimiento && <FileResult info={infoArchivoMantenimiento} unidad="mantenimientos" onRemove={() => setArchivoMantenimiento(null, null)} />}
      <p className="file-hint">Cualquier nombre de archivo · Registro por línea: aaaammdd:TTNN (TT = TA, TM o TB; p. ej. 20260915:TA01)</p>
    </div>
  </Card>
}
