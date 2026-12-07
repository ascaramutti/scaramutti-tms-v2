import { describe, expect, it } from 'vitest'
import type { TrailerFamily } from '../../api'
import { FLEET_UNIT_KIND_LABEL } from '../../shared/catalogs/fleetUnit'
import { TRAILER_FAMILY_LABEL, fleetUnitDescription, fleetUnitSubtitle } from './fleetUnitLabels'

// Escritos a mano: si el contrato suma un tipo de carreta, este test lo tiene que nombrar.
const FAMILIES: TrailerFamily[] = [
  'PLATAFORMA',
  'PLATAFORMA_EXTENSIBLE',
  'PLATAFORMA_CONTAINERA',
  'CAMABAJA',
  'CAMACUNA',
  'MODULAR',
]

const SIN_NADA = { brand: null, model: null, year: null, detail: null, trailerFamily: null }

describe('nombres visibles de la flota', () => {
  it('los tres tipos se llaman Tracto, Carreta y Escolta', () => {
    expect(FLEET_UNIT_KIND_LABEL).toEqual({ TRACTOR: 'Tracto', TRAILER: 'Carreta', ESCORT: 'Escolta' })
  })

  it('los seis tipos de carreta tienen su nombre visible', () => {
    expect(TRAILER_FAMILY_LABEL).toEqual({
      PLATAFORMA: 'Plataforma',
      PLATAFORMA_EXTENSIBLE: 'Plataforma extensible',
      PLATAFORMA_CONTAINERA: 'Plataforma containera',
      CAMABAJA: 'Camabaja',
      CAMACUNA: 'Camacuna',
      MODULAR: 'Modular',
    })
  })

  /** El servidor busca contra el nombre visible en minúsculas: si se separan, la búsqueda miente. */
  it.each(FAMILIES)('el tipo de carreta %s, en minúsculas, es su valor con espacios', (family) => {
    expect(TRAILER_FAMILY_LABEL[family].toLowerCase()).toBe(family.toLowerCase().replaceAll('_', ' '))
  })
})

describe('fleetUnitDescription', () => {
  it('un tracto junta marca y modelo, año y descripción', () => {
    expect(
      fleetUnitDescription({ ...SIN_NADA, kind: 'TRACTOR', brand: 'Volvo', model: 'FH', year: 2019, detail: 'brazo grúa' }),
    ).toBe('Volvo FH · 2019 · brazo grúa')
  })

  it('una escolta junta marca y modelo, año y descripción', () => {
    expect(
      fleetUnitDescription({ ...SIN_NADA, kind: 'ESCORT', brand: 'Toyota', model: 'Hilux', year: 2021, detail: 'con baliza' }),
    ).toBe('Toyota Hilux · 2021 · con baliza')
  })

  it('una carreta junta su tipo, su descripción y su marca, en ese orden', () => {
    expect(
      fleetUnitDescription({ ...SIN_NADA, kind: 'TRAILER', trailerFamily: 'CAMACUNA', detail: 'c/ motor 45', brand: 'Randon' }),
    ).toBe('Camacuna · c/ motor 45 · Randon')
  })

  it('una carreta no muestra modelo ni año aunque lleguen', () => {
    expect(
      fleetUnitDescription({ ...SIN_NADA, kind: 'TRAILER', trailerFamily: 'MODULAR', model: 'X1', year: 2010 }),
    ).toBe('Modular')
  })

  it.each([
    ['un tracto solo con su descripción', { kind: 'TRACTOR', detail: 'brazo grúa' }, 'brazo grúa'],
    ['una escolta sin modelo', { kind: 'ESCORT', brand: 'Toyota', year: 2021 }, 'Toyota · 2021'],
    ['un tracto sin marca', { kind: 'TRACTOR', model: 'FH', year: 2019 }, 'FH · 2019'],
    [
      'una carreta sin descripción',
      { kind: 'TRAILER', trailerFamily: 'PLATAFORMA_EXTENSIBLE', brand: 'Randon' },
      'Plataforma extensible · Randon',
    ],
    ['una carreta sin tipo', { kind: 'TRAILER', detail: 'c/ motor 35', brand: 'Randon' }, 'c/ motor 35 · Randon'],
  ] as const)('lo que falta no deja separadores sueltos: %s', (_caso, unidad, esperado) => {
    expect(fleetUnitDescription({ ...SIN_NADA, ...unidad })).toBe(esperado)
  })

  it('un campo ausente cuenta como vacío', () => {
    expect(fleetUnitDescription({ kind: 'ESCORT', brand: 'Toyota' })).toBe('Toyota')
  })

  it('una marca en blanco cuenta como vacía', () => {
    expect(fleetUnitDescription({ ...SIN_NADA, kind: 'TRACTOR', brand: '  ', year: 2019 })).toBe('2019')
  })

  it.each(['TRACTOR', 'TRAILER', 'ESCORT'] as const)('sin nada que mostrar, %s no tiene descripción', (kind) => {
    expect(fleetUnitDescription({ ...SIN_NADA, kind })).toBeNull()
  })
})

describe('fleetUnitSubtitle', () => {
  it.each(['TRACTOR', 'ESCORT'] as const)('en %s junta marca y modelo y año, sin la descripción', (kind) => {
    expect(fleetUnitSubtitle({ ...SIN_NADA, kind, brand: 'Volvo', model: 'FH', year: 2019, detail: 'brazo grúa' })).toBe(
      'Volvo FH · 2019',
    )
  })

  it('en una carreta junta tipo de carreta y marca, sin la descripción', () => {
    expect(
      fleetUnitSubtitle({ ...SIN_NADA, kind: 'TRAILER', trailerFamily: 'CAMACUNA', detail: 'c/ motor 45', brand: 'Randon' }),
    ).toBe('Camacuna · Randon')
  })

  it.each(['TRACTOR', 'TRAILER', 'ESCORT'] as const)('%s con solo descripción no tiene línea', (kind) => {
    expect(fleetUnitSubtitle({ ...SIN_NADA, kind, detail: 'brazo grúa' })).toBeNull()
  })
})
