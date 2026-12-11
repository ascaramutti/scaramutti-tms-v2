import { describe, expect, it } from 'vitest'
import {
  buildFleetUnitSchema,
  displayPlate,
  fleetUnitCreateDefaults,
  fleetUnitEditDefaults,
  plateChanged,
  toFleetUnitCreateRequest,
  toFleetUnitUpdateRequest,
  type FleetUnitFormValues,
} from './fleetUnit.schema'
import { fakeFleetUnitDetail, fakeFleetUnitDetailOfKind } from '../../../test/mocks/handlers/fleet'

const TOPE = 2027

function valores(overrides: Partial<FleetUnitFormValues> = {}): FleetUnitFormValues {
  return { ...fleetUnitCreateDefaults(), plate: 'ZT1234', ...overrides }
}

function errores(values: FleetUnitFormValues, savedPlate?: string) {
  const resultado = buildFleetUnitSchema({ maxYear: TOPE, savedPlate }).safeParse(values)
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

describe('la edición', () => {
  it.each([
    ['ZT1234', false],
    ['zt-1234', false],
    [' z t 1 2 3 4 ', false],
    ['ZT1235', true],
    ['ZT123', true],
  ])('"%s" contra ZT1234: ¿cambió la placa? %s', (plate, cambio) => {
    expect(plateChanged(plate, 'ZT1234')).toBe(cambio)
  })

  it('en el alta no hay placa guardada: nunca cambia', () => {
    expect(plateChanged('ZT1235', undefined)).toBe(false)
  })

  it('el código sin números de una unidad sin placa oficial se acepta mientras no cambie', () => {
    expect(errores(valores({ plate: 'zq-aaaa' }), 'ZQAAAA')).toEqual({})
    expect(errores(valores({ plate: 'ZQAAAB', plateChangeReason: 'abc' }), 'ZQAAAA')).toEqual({
      plate: 'La placa lleva al menos un número.',
    })
  })

  it('la forma se exige aunque la placa no cambie', () => {
    expect(errores(valores({ plate: 'ZT12' }), 'ZT12')).toEqual({ plate: 'La placa tiene 6 letras o números.' })
  })

  it('el motivo se pide solo con la placa cambiada, de 3 a 200 sin contar los invisibles de los bordes', () => {
    const motivo = 'Escribe el motivo del cambio de placa (al menos 3 caracteres).'
    expect(errores(valores({ plateChangeReason: '' }), 'ZT1234')).toEqual({})
    expect(errores(valores({ plateChangeReason: 'm'.repeat(201) }), 'ZT1234')).toEqual({})
    expect(errores(valores({ plate: 'ZT1235' }), 'ZT1234')).toEqual({ plateChangeReason: motivo })
    expect(errores(valores({ plate: 'ZT1235', plateChangeReason: '\u3000ab\u200b' }), 'ZT1234')).toEqual({
      plateChangeReason: motivo,
    })
    expect(errores(valores({ plate: 'ZT1235', plateChangeReason: '\u3000abc\u200b' }), 'ZT1234')).toEqual({})
    expect(errores(valores({ plate: 'ZT1235', plateChangeReason: ` ${'m'.repeat(200)} ` }), 'ZT1234')).toEqual({})
    expect(errores(valores({ plate: 'ZT1235', plateChangeReason: 'm'.repeat(201) }), 'ZT1234')).toEqual({
      plateChangeReason: 'Escribe hasta 200 caracteres.',
    })
  })

  it('en el alta el motivo no se mide', () => {
    expect(errores(valores({ plateChangeReason: 'm'.repeat(201) }))).toEqual({})
  })

  it('abre con lo guardado, y lo que no tiene, vacío', () => {
    expect(fleetUnitEditDefaults(fakeFleetUnitDetail())).toEqual({
      kind: 'TRACTOR',
      plate: 'ZT1234',
      brand: 'Volvo',
      model: 'FH',
      year: '2019',
      trailerFamily: null,
      detail: 'brazo grúa',
      plateChangeReason: '',
    })
    expect(fleetUnitEditDefaults(fakeFleetUnitDetailOfKind('TRAILER'))).toEqual({
      kind: 'TRAILER',
      plate: 'ZC2345',
      brand: 'Randon',
      model: '',
      year: '',
      trailerFamily: 'CAMACUNA',
      detail: 'c/ motor 45',
      plateChangeReason: '',
    })
  })

  it('el cuerpo no lleva el tipo; el motivo, recortado, solo si la placa cambió', () => {
    const tracto = fleetUnitEditDefaults(fakeFleetUnitDetail())
    expect(toFleetUnitUpdateRequest({ ...tracto, plateChangeReason: 'abc' }, 'ZT1234')).toEqual({
      plate: 'ZT1234',
      brand: 'Volvo',
      model: 'FH',
      year: 2019,
      detail: 'brazo grúa',
    })
    expect(
      toFleetUnitUpdateRequest({ ...tracto, plate: 'zt-1235', plateChangeReason: '\u3000 abc \u200b' }, 'ZT1234'),
    ).toEqual({ plate: 'zt-1235', plateChangeReason: 'abc', brand: 'Volvo', model: 'FH', year: 2019, detail: 'brazo grúa' })
  })
})
