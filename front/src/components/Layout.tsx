import { useEffect, useState } from 'react'
import { Link, NavLink, Outlet, useLocation } from 'react-router-dom'
import { GRID_ALTO, GRID_ANCHO } from '../config/defaults'
import { Icon } from './Icon'
import { getEscenariosActivos } from '../services/api'
import type { EscenarioActivoInfo } from '../types'

const navigation = [
  { to: '/pedidos', name: 'Pedidos', icon: 'truck' },
  { to: '/dashboard', name: 'Dashboard', icon: 'grid' },
  { to: '/operacion-diaria', name: 'Operación Diaria', icon: 'cycle' },
  { to: '/simulacion', name: 'Simulación', icon: 'route' },
]

export function Layout() {
  const { pathname } = useLocation()
  const simulation = pathname.startsWith('/simulacion')
  const mapa = pathname.endsWith('/mapa')
  const mapPage = mapa || pathname === '/operacion-diaria'
  const title = simulation ? mapa ? 'Mapa en vivo' : 'Parámetros de la Corrida' : navigation.find((item) => item.to === pathname)?.name

  const [activeRuns, setActiveRuns] = useState<EscenarioActivoInfo[]>([])
  // Menú lateral izquierdo colapsable a una barra de íconos; se recuerda entre visitas.
  const [menuColapsado, setMenuColapsado] = useState(() => localStorage.getItem('paqrap.menuColapsado') === '1')
  useEffect(() => { localStorage.setItem('paqrap.menuColapsado', menuColapsado ? '1' : '0') }, [menuColapsado])

  useEffect(() => {
    let mounted = true
    async function checkActive() {
      const runs = await getEscenariosActivos().catch(() => [])
      if (mounted) setActiveRuns(runs)
    }
    checkActive()
    const interval = setInterval(checkActive, 10000)
    return () => {
      mounted = false
      clearInterval(interval)
    }
  }, [pathname])

  const hasDaily = activeRuns.some((r) => r.escenario === 'DIARIO' && r.estado === 'EN_CURSO')
  const hasSimulation = activeRuns.some((r) => (r.escenario === '5D' || r.escenario === 'COLAPSO') && r.estado === 'EN_CURSO')

  return <div className={`app-shell ${menuColapsado ? 'menu-collapsed' : ''}`}>
    <aside className="sidebar" id="menu-principal">
      <button type="button" className="sidebar-toggle" aria-controls="menu-principal" aria-expanded={!menuColapsado}
        aria-label={menuColapsado ? 'Expandir menú lateral' : 'Colapsar menú lateral'} title={menuColapsado ? 'Expandir menú' : 'Colapsar menú'}
        onClick={() => setMenuColapsado(!menuColapsado)}>{menuColapsado ? '»' : '«'}</button>
      <Link className="brand" to="/simulacion" title={menuColapsado ? 'PAQRAP' : undefined}><span><Icon name="box" /><span className="nav-label">PAQRAP</span></span><small>LOGISTICS ENGINE</small></Link>
      <nav aria-label="Navegación principal">
        {navigation.map((item) => {
          const isDaily = item.to === '/operacion-diaria'
          const isSim = item.to === '/simulacion'
          const isActiveIndicator = (isDaily && hasDaily) || (isSim && hasSimulation)
          return <NavLink key={item.to} to={item.to} title={menuColapsado ? item.name : undefined} aria-label={menuColapsado ? item.name : undefined} className={({ isActive }) => `nav-item ${isActive || (item.to === '/simulacion' && simulation) ? 'active' : ''}`}>
            <span style={{ display: 'flex', alignItems: 'center', gap: '10px' }}><Icon name={item.icon} /><span className="nav-label">{item.name}</span></span>
            {isActiveIndicator && <span className="run-dot" style={{ width: '8px', height: '8px', borderRadius: '50%', backgroundColor: '#22c55e', display: 'inline-block', marginLeft: 'auto' }} title="Corrida activa" />}
          </NavLink>
        })}
      </nav>
      <div className="operator"><span className="avatar"><Icon name="user" /></span><div><strong>Operador Logístico</strong><small>ADMIN</small></div></div>
    </aside>
    <div className={`workspace ${mapPage ? 'map-workspace' : ''}`}>
      {!mapPage && <header className="topbar"><div><p className="breadcrumb">{simulation ? 'MÓDULO DE SIMULACIÓN' : 'PAQRAP'} <span>/</span> {mapa ? 'MAPA' : 'CONFIGURACIÓN PREVIA'}</p><h1>{title}</h1></div>
        {simulation && <ol className="steps" aria-label="Pasos de la corrida"><li className={!mapa ? 'current' : ''} aria-current={!mapa ? 'step' : undefined}><span>1</span>1. Parámetros</li><li className="step-line" aria-hidden="true" /><li className={mapa ? 'current' : ''} aria-current={mapa ? 'step' : undefined}><span>2</span>2. Mapa <Icon name="map" /></li></ol>}
      </header>}
      <main><Outlet /></main>
      {!mapPage && <footer>© {new Date().getFullYear()} PaqRap Logistics Solutions. Todos los derechos reservados.<span>Red {GRID_ANCHO} × {GRID_ALTO} km</span></footer>}
    </div>
  </div>
}
