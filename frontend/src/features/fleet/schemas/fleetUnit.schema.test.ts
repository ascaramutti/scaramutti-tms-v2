import { describe, expect, it } from 'vitest'
import {
  buildFleetUnitSchema,
  displayPlate,
  fleetUnitCreateDefaults,
  toFleetUnitCreateRequest,
  type FleetUnitFormValues,
} from './fleetUnit.schema'

const TOPE = 2027

function valores(overrides: Partial<FleetUnitFormValues> = {}): FleetUnitFormValues {
  return { ...fleetUnitCreateDefaults(), plate: 'ZT1234', ...overrides }
}

function errores(values: FleetUnitFormValues) {
  const resultado = buildFleetUnitSchema({ maxYear: TOPE }).safeParse(values)
  return resultado.success ? {} : Object.fromEntries(resultado.error.issues.map((issue) => [issue.path.join('.'), issue.message]))
}

describe('displayPlate', () => {
  it.each([
    ['abc-123', 'ABC123'],
    ['a b\tc\n1-2-3', 'ABC123'],
    // Los separadores de Unicode y el NEL salen; el resto de lo invisible, no.
    ['ab\u00a0c\u2003123\u0085', 'ABC123'],
    ['abc\u200b123', 'ABC\u200b123'],
    ['abc\ufeff123', 'ABC\ufeff123'],
    // Solo las letras latinas sin tilde pasan a mayúsculas: una ß no se vuelve dos letras.
    ['abcß12', 'ABCß12'],
    ['ñandú1', 'ñANDú1'],
  ])('"%s" se muestra "%s"', (escrita, mostrada) => {
    expect(displayPlate(escrita)).toBe(mostrada)
  })
})

describe('buildFleetUnitSchema', () => {
  it('una placa con separadores que queda en seis letras o números con un número es válida', () => {
    expect(errores(valores({ plate: ' zt-12\u00a034 ' }))).toEqual({})
  })

  it.each([
    ['abc\u200b123', 'La placa tiene 6 letras o números.'],
    ['abc\ufeff123', 'La placa tiene 6 letras o números.'],
    ['abcß12', 'La placa tiene 6 letras o números.'],
  ])('un invisible o una letra de otro alfabeto no se quita: "%s"', (plate, aviso) => {
    expect(errores(valores({ plate }))).toEqual({ plate: aviso })
  })

  it('el año va de 1950 al tope que recibe', () => {
    expect(errores(valores({ year: '1950' }))).toEqual({})
    expect(errores(valores({ year: String(TOPE) }))).toEqual({})
    expect(errores(valores({ year: '1949' }))).toEqual({ year: `Escribe un año entre 1950 y ${TOPE}.` })
    expect(errores(valores({ year: String(TOPE + 1) }))).toEqual({ year: `Escribe un año entre 1950 y ${TOPE}.` })
  })

  it('en una carreta, el modelo y el año no se miden: no viajan', () => {
    expect(
      errores(valores({ kind: 'TRAILER', trailerFamily: 'CAMACUNA', model: 'm'.repeat(51), year: '1800' })),
    ).toEqual({})
  })

  it('en un tracto o una escolta, el tipo de carreta no se exige', () => {
    expect(errores(valores({ kind: 'TRACTOR', trailerFamily: null }))).toEqual({})
    expect(errores(valores({ kind: 'ESCORT', trailerFamily: null }))).toEqual({})
  })

  it('el modelo y la marca topan en 50 y la descripción en 100, sin contar los bordes', () => {
    expect(errores(valores({ brand: ` ${'b'.repeat(50)} `, model: ` ${'m'.repeat(50)} `, detail: ` ${'d'.repeat(100)} ` }))).toEqual({})
    expect(errores(valores({ brand: 'b'.repeat(51), model: 'm'.repeat(51), detail: 'd'.repeat(101) }))).toEqual({
      brand: 'Escribe hasta 50 caracteres.',
      model: 'Escribe hasta 50 caracteres.',
      detail: 'Escribe hasta 100 caracteres.',
    })
  })
})

describe('toFleetUnitCreateRequest', () => {
  it('nunca manda la insignia de la placa: se calcula', () => {
    expect(toFleetUnitCreateRequest(valores())).not.toHaveProperty('hasOfficialPlate')
  })

  it('una carreta no manda modelo ni año aunque los tenga escritos', () => {
    expect(
      toFleetUnitCreateRequest(valores({ kind: 'TRAILER', trailerFamily: 'MODULAR', model: 'FH', year: '2019' })),
    ).toEqual({ kind: 'TRAILER', plate: 'ZT1234', trailerFamily: 'MODULAR' })
  })

  it('un tracto no manda el tipo de carreta aunque lo tenga elegido', () => {
    expect(toFleetUnitCreateRequest(valores({ kind: 'TRACTOR', trailerFamily: 'MODULAR' }))).toEqual({
      kind: 'TRACTOR',
      plate: 'ZT1234',
    })
  })
})
