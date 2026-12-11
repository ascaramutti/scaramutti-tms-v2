import { describe, expect, it } from 'vitest'
import type { RouteObject } from 'react-router-dom'
import { routes } from '../router'
import {
  fleetUnitCreatePath,
  fleetUnitDetailPath,
  fleetUnitEditPath,
  fleetUnitKindFromSegment,
  userAccountCreatePath,
  userAccountDetailPath,
  workerDetailPath,
  workerEditPath,
} from './paths'

/**
 * El contrato de URL de la aplicación, escrito a mano.
 *
 * Existe porque el resto de la suite ya no puede verlo: desde que los paths se
 * componen desde `shared/paths`, un test que arma la URL con la misma constante
 * que el router pasa igual aunque la constante cambie de valor. Esta lista es lo
 * único que fija los valores, y por eso está escrita entera y no derivada.
 *
 * En la centralización probó que ninguna URL se había movido. En la mudanza de
 * 2026-09 se actualizó A PROPÓSITO, y ese diff es la lista completa de lo que
 * cambió para el usuario: login, cuenta, almacén y operaciones salieron del
 * prefijo viejo, cotizaciones conservó sus URL y la raíz pasó a ser una ruta de
 * la aplicación en vez de una redirección de nginx.
 */
const RUTAS = [
  '/login',
  '/cotizaciones',
  '/cotizaciones/nueva',
  '/cotizaciones/:id/editar',
  '/cotizaciones/:id',
  '/clientes',
  '/clientes/:id',
  '/clientes/:id/editar',
  '/trabajadores',
  '/trabajadores/nuevo',
  '/trabajadores/:id',
  '/trabajadores/:id/editar',
  '/usuarios',
  '/usuarios/nuevo',
  '/usuarios/:id',
  '/flota',
  '/flota/nueva',
  '/flota/:tipo/:id',
  '/flota/:tipo/:id/editar',
  '/almacen',
  '/almacen/entradas/nueva',
  '/almacen/entradas',
  '/almacen/entradas/:id/editar',
  '/almacen/entradas/:id',
  '/almacen/retiros/nuevo',
  '/almacen/retiros',
  '/almacen/retiros/:id/editar',
  '/almacen/retiros/:id',
  '/almacen/reportes',
  '/almacen/corte-inicial',
  '/almacen/productos/:id',
  '/operaciones',
  '/operaciones/servicios/nuevo',
  '/operaciones/servicios/:id/editar',
  '/operaciones/servicios/:id',
  '/cuenta/cambiar-contrasena',
  '/',
  '*',
]

/** Los paths de la tabla, en orden, con los hijos aplanados detrás de su padre. */
function aplanar(tabla: RouteObject[]): string[] {
  return tabla.flatMap((ruta) => [
    ...(ruta.path === undefined ? [] : [ruta.path]),
    ...(ruta.children ? aplanar(ruta.children) : []),
  ])
}

describe('las URL de la aplicación', () => {
  it('son exactamente estas', () => {
    expect(aplanar(routes)).toEqual(RUTAS)
  })

  it('el aplanado ve los hijos, no solo el primer nivel', () => {
    // Sin esto, una tabla que perdiera todo su árbol anidado pasaría el test de
    // arriba con una lista vacía y nadie se enteraría.
    expect(aplanar(routes).length).toBeGreaterThan(routes.length)
  })

  /** El literal solo puede vivir en este archivo: la guarda de valores únicos lo prohíbe en los demás. */
  it('la ficha de un trabajador cuelga de su raíz', () => {
    expect(workerDetailPath(7)).toBe('/trabajadores/7')
    expect(workerDetailPath('7')).toBe('/trabajadores/7')
  })

  it('la edición de un trabajador cuelga de su ficha', () => {
    expect(workerEditPath(7)).toBe('/trabajadores/7/editar')
  })

  it('el detalle de una cuenta cuelga de la raíz de usuarios', () => {
    expect(userAccountDetailPath(12)).toBe('/usuarios/12')
    expect(userAccountDetailPath('12')).toBe('/usuarios/12')
  })

  it('el alta de una cuenta cuelga de la raíz de usuarios', () => {
    expect(userAccountCreatePath()).toBe('/usuarios/nuevo')
  })

  it('la ficha de una unidad lleva su tipo en castellano y en plural', () => {
    expect(fleetUnitDetailPath('TRACTOR', 7)).toBe('/flota/tractos/7')
    expect(fleetUnitDetailPath('TRAILER', '7')).toBe('/flota/carretas/7')
    expect(fleetUnitDetailPath('ESCORT', 7)).toBe('/flota/escoltas/7')
  })

  it('la edición de una unidad cuelga de su ficha', () => {
    expect(fleetUnitEditPath('TRAILER', 9)).toBe('/flota/carretas/9/editar')
    expect(fleetUnitEditPath('ESCORT', '3')).toBe('/flota/escoltas/3/editar')
  })

  it('el alta de una unidad cuelga de la raíz de la flota, sin tipo', () => {
    expect(fleetUnitCreatePath()).toBe('/flota/nueva')
  })

  it('cada tipo de la URL vuelve a su tipo, y ningún otro texto es un tipo', () => {
    expect(fleetUnitKindFromSegment('tractos')).toBe('TRACTOR')
    expect(fleetUnitKindFromSegment('carretas')).toBe('TRAILER')
    expect(fleetUnitKindFromSegment('escoltas')).toBe('ESCORT')
    for (const otro of [undefined, '', 'tracto', 'Tractos', 'TRACTOR', 'constructor', 'toString']) {
      expect(fleetUnitKindFromSegment(otro)).toBeUndefined()
    }
  })
})
