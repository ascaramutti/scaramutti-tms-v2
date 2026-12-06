import { describe, expect, it } from 'vitest'
import {
  FLEET_KIND_FILTER_DEFAULT,
  FLEET_KIND_FILTER_OPTIONS,
  FLEET_STATUS_FILTER_DEFAULT,
  FLEET_STATUS_FILTER_OPTIONS,
  isActiveParam,
  kindParam,
} from './fleetUnitFilters'

describe('filtros de la flota', () => {
  it('el tipo abre en Todos y ofrece Todos, Tractos, Carretas y Escoltas', () => {
    expect(FLEET_KIND_FILTER_DEFAULT).toBe('all')
    expect(FLEET_KIND_FILTER_OPTIONS).toEqual([
      { value: 'all', label: 'Todos' },
      { value: 'TRACTOR', label: 'Tractos' },
      { value: 'TRAILER', label: 'Carretas' },
      { value: 'ESCORT', label: 'Escoltas' },
    ])
  })

  it('cada tipo manda su valor y Todos no manda kind', () => {
    expect(kindParam('all')).toBeUndefined()
    expect(kindParam('TRACTOR')).toBe('TRACTOR')
    expect(kindParam('TRAILER')).toBe('TRAILER')
    expect(kindParam('ESCORT')).toBe('ESCORT')
  })

  it('el estado abre en Activas y ofrece Activas, De baja y Todas', () => {
    expect(FLEET_STATUS_FILTER_DEFAULT).toBe('active')
    expect(FLEET_STATUS_FILTER_OPTIONS).toEqual([
      { value: 'active', label: 'Activas' },
      { value: 'inactive', label: 'De baja' },
      { value: 'all', label: 'Todas' },
    ])
  })

  it('Activas manda true, De baja manda false y Todas no manda isActive', () => {
    expect(isActiveParam('active')).toBe(true)
    expect(isActiveParam('inactive')).toBe(false)
    expect(isActiveParam('all')).toBeUndefined()
  })
})
