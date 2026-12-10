import { describe, expect, it } from 'vitest'
import { sharedCatalogKeys } from '../../shared/catalogs/queryKeys'
import { fleetKeys } from './queryKeys'

describe('fleetKeys', () => {
  it('la raíz y las listas son propias de la flota', () => {
    expect(fleetKeys.all).toEqual(['fleet'])
    expect(fleetKeys.lists()).toEqual(['fleet', 'list'])
  })

  it('una lista cuelga de la rama de listas con sus parámetros', () => {
    expect(fleetKeys.list({ kind: 'TRACTOR', isActive: true, q: 'camacuna' })).toEqual([
      'fleet',
      'list',
      { kind: 'TRACTOR', isActive: true, q: 'camacuna' },
    ])
  })

  it('cada tipo, estado y búsqueda es una entrada distinta de caché', () => {
    const claves = [
      fleetKeys.list({}),
      fleetKeys.list({ kind: 'TRACTOR' }),
      fleetKeys.list({ isActive: false }),
      fleetKeys.list({ q: 'camacuna' }),
    ].map((clave) => JSON.stringify(clave))
    expect(new Set(claves).size).toBe(4)
  })

  it('la ficha cuelga de su propia rama con el tipo y el id', () => {
    expect(fleetKeys.details()).toEqual(['fleet', 'detail'])
    expect(fleetKeys.detail('TRAILER', 9)).toEqual(['fleet', 'detail', 'TRAILER', 9])
  })

  it('un tracto y una carreta con el mismo id son entradas distintas', () => {
    expect(fleetKeys.detail('TRACTOR', 9)).not.toEqual(fleetKeys.detail('TRAILER', 9))
  })

  it('la lista no comparte rama con los combos', () => {
    expect(fleetKeys.all[0]).not.toBe(sharedCatalogKeys.all[0])
  })
})
