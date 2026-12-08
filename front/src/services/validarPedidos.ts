import { EXTENSIONES_PEDIDOS, FORMATO_PEDIDO, GRID_ALTO, GRID_ANCHO, HORIZONTES_VALIDOS } from '../config/defaults'
import type { ArchivoPedidosInfo } from '../types'
/** Admite un separador opcional: ventas202612, ventas.202612, ventas_2026-12… */
const NOMBRE_VENTAS = /ventas[._\- ]?(\d{4})[._\- ]?(\d{2})(?!\d)/i
const COORDENADA = /^(?:pos)?(\d+(?:\.\d+)?)$/i
const dos = (n: number) => String(n).padStart(2, '0')

/** Mes ("2026-12") del archivo "ventasAAAAMM" (p. ej. ventas202612.txt); null si el nombre no sigue ese formato. */
export function mesDeVentas(nombre: string): string | null {
  const m = NOMBRE_VENTAS.exec(nombre)
  if (!m || Number(m[2]) < 1 || Number(m[2]) > 12) return null
  return `${m[1]}-${m[2]}`
}

/**
 * Registro ##d##h##m:posX,posY,cIdCliente,qq,hl (también acepta ";" como separador y el prefijo "pos" en las
 * coordenadas). En un archivo "ventasAAAAMM" el día es el día de ese mes: 12d02h08m de ventas202612 = 12/12/2026 02:08.
 */
export function validarPedidos(texto: string, file: Pick<File, 'name' | 'size'>): ArchivoPedidosInfo {
  const errores: ArchivoPedidosInfo['errores'] = []
  let totalPedidos = 0
  const mes = mesDeVentas(file.name)
  const diasDelMes = mes ? new Date(Date.UTC(Number(mes.slice(0, 4)), Number(mes.slice(5, 7)), 0)).getUTCDate() : 31
  let primero: number | null = null
  texto.replace(/^\uFEFF/, '').split(/\r\n|\n|\r/).forEach((linea, index) => {
    if (!linea.trim()) return
    let mensaje: string
    const m = FORMATO_PEDIDO.exec(linea.trim())
    if (!m) mensaje = 'Formato inválido. Usa ##d##h##m:posX,posY,cIdCliente,qq,hl.'
    else {
      const [dia, hora, minuto] = [Number(m[1]), Number(m[2]), Number(m[3])]
      const campos = m[4].trim().split(/\s*[,;]\s*/)
      const motivos = []
      if (campos.length !== 5) motivos.push('se esperan posX, posY, cliente, cantidad y horizonte')
      else {
        const [xs, ys, cliente, cantidad, horizonte] = campos
        const x = COORDENADA.exec(xs)?.[1], y = COORDENADA.exec(ys)?.[1]
        if (dia < 1 || dia > diasDelMes) motivos.push(mes ? `el día ${dia} no existe en ${mes}` : 'el día debe estar entre 1 y 31')
        if (hora > 23 || minuto > 59) motivos.push('hora inválida')
        if (x === undefined || Number(x) > GRID_ANCHO) motivos.push(`posX debe estar entre 0 y ${GRID_ANCHO}`)
        if (y === undefined || Number(y) > GRID_ALTO) motivos.push(`posY debe estar entre 0 y ${GRID_ALTO}`)
        if (!cliente) motivos.push('falta el id de cliente')
        if (!Number.isSafeInteger(Number(cantidad)) || Number(cantidad) <= 0) motivos.push('cantidad debe ser un entero mayor que 0')
        if (!HORIZONTES_VALIDOS.some((valor) => valor === Number(horizonte))) motivos.push(`horizonte debe ser ${HORIZONTES_VALIDOS.join(', ')} horas`)
        if (!motivos.length) {
          const minutos = ((dia - 1) * 24 + hora) * 60 + minuto
          if (primero === null || minutos < primero) primero = minutos
        }
      }
      mensaje = motivos.join('; ')
    }
    if (mensaje) errores.push({ linea: index + 1, mensaje })
    else totalPedidos++
  })
  if (!totalPedidos && !errores.length) errores.push({ linea: 0, mensaje: 'El archivo no contiene pedidos.' })
  const info: ArchivoPedidosInfo = { nombre: file.name, tamanoBytes: file.size, totalPedidos, errores, valido: errores.length === 0 && totalPedidos > 0 }
  if (mes) {
    info.mes = mes
    if (primero !== null) info.primerPedido = `${mes}-${dos(Math.floor(primero / 1440) + 1)}T00:00`
  }
  return info
}
const FORMATO_BLOQUEO = /^\d{2}d\d{2}h\d{2}m-\d{2}d\d{2}h\d{2}m:\d+(,\d+)+$/
/** Validación rápida del archivo de bloqueos; la oficial la hace el backend al subirlo. */
export function validarBloqueos(texto: string, file: Pick<File, 'name' | 'size'>): ArchivoPedidosInfo {
  const errores: ArchivoPedidosInfo['errores'] = []
  let total = 0
  if (!EXTENSIONES_PEDIDOS.some((ext) => file.name.toLowerCase().endsWith(ext))) errores.push({ linea: 0, mensaje: 'Selecciona un archivo .txt o .csv.' })
  texto.replace(/^\uFEFF/, '').split(/\r\n|\n|\r/).forEach((linea, index) => {
    if (!linea.trim()) return
    const motivos: string[] = []
    if (!FORMATO_BLOQUEO.test(linea.trim())) motivos.push('Formato inválido. Usa DDdHHhMMm-DDdHHhMMm:x1,y1,x2,y2,...')
    else {
      const coords = linea.trim().split(':')[1].split(',').map(Number)
      if (coords.length < 4 || coords.length % 2) motivos.push('se requieren al menos dos puntos (x,y)')
      for (let i = 0; i + 1 < coords.length; i += 2) {
        if (coords[i] > GRID_ANCHO || coords[i + 1] > GRID_ALTO) { motivos.push('coordenadas fuera de la grilla'); break }
        if (i >= 2 && coords[i] !== coords[i - 2] && coords[i + 1] !== coords[i - 1]) { motivos.push('los tramos deben ser horizontales o verticales'); break }
      }
    }
    if (motivos.length) errores.push({ linea: index + 1, mensaje: motivos.join('; ') })
    else total++
  })
  if (!total && !errores.length) errores.push({ linea: 0, mensaje: 'El archivo no contiene bloqueos.' })
  return { nombre: file.name, tamanoBytes: file.size, totalPedidos: total, errores, valido: errores.length === 0 && total > 0 }
}
const FORMATO_MANTENIMIENTO = /^(\d{4})(\d{2})(\d{2}):(TA|TM|TB)\d{2}$/i

/**
 * Archivo de mantenimiento preventivo: el nombre es libre; solo se valida que cada registro siga el formato
 * aaaammdd:TTNN (TT = TA, TM o TB) con una fecha que exista.
 */
export function validarMantenimiento(texto: string, file: Pick<File, 'name' | 'size'>): ArchivoPedidosInfo {
  const errores: ArchivoPedidosInfo['errores'] = []
  let total = 0
  texto.replace(/^\uFEFF/, '').split(/\r\n|\n|\r/).forEach((linea, index) => {
    const limpia = linea.trim()
    if (!limpia) return
    const m = FORMATO_MANTENIMIENTO.exec(limpia)
    let motivo: string | null = null
    if (!m) motivo = 'Formato inválido. Usa aaaammdd:TTNN (TT = TA, TM o TB; p. ej. 20260915:TA01).'
    else {
      const [anio, mes, dia] = [Number(m[1]), Number(m[2]), Number(m[3])]
      const fecha = new Date(Date.UTC(anio, mes - 1, dia))
      if (fecha.getUTCFullYear() !== anio || fecha.getUTCMonth() !== mes - 1 || fecha.getUTCDate() !== dia) motivo = `la fecha ${m[1]}-${m[2]}-${m[3]} no existe`
    }
    if (motivo) errores.push({ linea: index + 1, mensaje: motivo })
    else total++
  })
  if (!total && !errores.length) errores.push({ linea: 0, mensaje: 'El archivo no contiene mantenimientos.' })
  return { nombre: file.name, tamanoBytes: file.size, totalPedidos: total, errores, valido: errores.length === 0 && total > 0 }
}

export function leerArchivo(file: File, validar: (texto: string, file: File) => ArchivoPedidosInfo): Promise<ArchivoPedidosInfo> {
  return new Promise((resolve, reject) => {
    const reader = new FileReader()
    reader.onload = () => resolve(validar(String(reader.result), file))
    reader.onerror = () => reject(new Error('No se pudo leer el archivo. Intenta seleccionarlo otra vez.'))
    reader.onabort = () => reject(new Error('La lectura del archivo fue cancelada.'))
    reader.readAsText(file)
  })
}
export function leerArchivoPedidos(file: File): Promise<ArchivoPedidosInfo> {
  return leerArchivo(file, validarPedidos)
}
