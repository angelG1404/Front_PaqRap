import { useCallback, useEffect, useState } from 'react'

const CLAVE = 'paqrap.encabezadoMapaOculto'

/**
 * Vista del mapa en vivo: encabezado superior colapsable y modo "pantalla completa", que además oculta el
 * panel lateral derecho y el menú de navegación para dejar solo el mapa. Esc sale de la pantalla completa.
 */
export function useVistaMapa() {
  const [encabezadoOculto, setEncabezadoOculto] = useState(() => sessionStorage.getItem(CLAVE) === '1')
  const [pantallaCompleta, setPantallaCompleta] = useState(false)

  const alternarEncabezado = useCallback(() => setEncabezadoOculto((v) => !v), [])
  const alternarPantallaCompleta = useCallback((activar: boolean) => {
    setPantallaCompleta(activar)
    setEncabezadoOculto(activar)
  }, [])

  useEffect(() => { sessionStorage.setItem(CLAVE, encabezadoOculto ? '1' : '0') }, [encabezadoOculto])

  useEffect(() => {
    document.body.classList.toggle('mapa-pantalla-completa', pantallaCompleta)
    if (!pantallaCompleta) return
    const salir = (e: KeyboardEvent) => { if (e.key === 'Escape') alternarPantallaCompleta(false) }
    window.addEventListener('keydown', salir)
    return () => window.removeEventListener('keydown', salir)
  }, [pantallaCompleta, alternarPantallaCompleta])

  // Al salir de la página no debe quedar oculto el menú de navegación.
  useEffect(() => () => document.body.classList.remove('mapa-pantalla-completa'), [])

  return { encabezadoOculto, alternarEncabezado, pantallaCompleta, alternarPantallaCompleta }
}
