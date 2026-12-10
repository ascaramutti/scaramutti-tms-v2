import { z } from 'zod'
import type { FleetUnitCreateRequest, FleetUnitKind, TrailerFamily } from '../../../api'
import { todayInLima } from '../../../shared/utils/limaDate'
import { trimToNull } from '../../../shared/utils/trimToNull'

/** Topes del contrato. */
export const FLEET_BRAND_MAX_LENGTH = 50
export const FLEET_MODEL_MAX_LENGTH = 50
export const FLEET_DETAIL_MAX_LENGTH = 100
export const FLEET_YEAR_MIN = 1950

export interface FleetUnitFormValues {
  kind: FleetUnitKind
  plate: string
  brand: string
  /** Solo tractos y escoltas. */
  model: string
  /** Solo tractos y escoltas; viaja como número. */
  year: string
  /** Solo carretas, y obligatoria en ellas. */
  trailerFamily: TrailerFamily | null
  detail: string
}

const PLATE_SEPARATORS = /[ \t\n\v\f\r\u0085\p{Z}-]/gu
const PLATE_SHAPE = /^[A-Za-z0-9]{6}$/

function compactPlate(plate: string): string {
  return plate.replace(PLATE_SEPARATORS, '')
}

export function displayPlate(plate: string): string {
  return compactPlate(plate).replace(/[a-z]/g, (letter) => letter.toUpperCase())
}

export function currentYearInLima(): number {
  return Number(todayInLima().slice(0, 4))
}

export function buildFleetUnitSchema({ maxYear = currentYearInLima() + 1 }: { maxYear?: number } = {}) {
  const yearMessage = `Escribe un año entre ${FLEET_YEAR_MIN} y ${maxYear}.`
  return z
    .object({
      kind: z.enum(['TRACTOR', 'TRAILER', 'ESCORT']),
      plate: z.string(),
      brand: z.string().trim().max(FLEET_BRAND_MAX_LENGTH, `Escribe hasta ${FLEET_BRAND_MAX_LENGTH} caracteres.`),
      model: z.string(),
      year: z.string(),
      trailerFamily: z
        .enum(['PLATAFORMA', 'PLATAFORMA_EXTENSIBLE', 'PLATAFORMA_CONTAINERA', 'CAMABAJA', 'CAMACUNA', 'MODULAR'])
        .nullable(),
      detail: z.string().trim().max(FLEET_DETAIL_MAX_LENGTH, `Escribe hasta ${FLEET_DETAIL_MAX_LENGTH} caracteres.`),
    })
    .superRefine((values, ctx) => {
      const plate = compactPlate(values.plate)
      if (plate === '') {
        ctx.addIssue({ code: 'custom', path: ['plate'], message: 'Indica la placa.' })
      } else if (!PLATE_SHAPE.test(plate)) {
        ctx.addIssue({ code: 'custom', path: ['plate'], message: 'La placa tiene 6 letras o números.' })
      } else if (!/\d/.test(plate)) {
        ctx.addIssue({ code: 'custom', path: ['plate'], message: 'La placa lleva al menos un número.' })
      }
      if (values.kind === 'TRAILER') {
        if (values.trailerFamily === null) {
          ctx.addIssue({ code: 'custom', path: ['trailerFamily'], message: 'Elige el tipo de carreta.' })
        }
        return
      }
      if (values.model.trim().length > FLEET_MODEL_MAX_LENGTH) {
        ctx.addIssue({ code: 'custom', path: ['model'], message: `Escribe hasta ${FLEET_MODEL_MAX_LENGTH} caracteres.` })
      }
      const year = values.year.trim()
      if (year !== '' && (!/^\d{4}$/.test(year) || Number(year) < FLEET_YEAR_MIN || Number(year) > maxYear)) {
        ctx.addIssue({ code: 'custom', path: ['year'], message: yearMessage })
      }
    })
}

export function fleetUnitCreateDefaults(): FleetUnitFormValues {
  return { kind: 'TRACTOR', plate: '', brand: '', model: '', year: '', trailerFamily: null, detail: '' }
}

/** La placa viaja como se escribió, para que la normalización tenga un solo dueño. */
export function toFleetUnitCreateRequest(values: FleetUnitFormValues): FleetUnitCreateRequest {
  const request: FleetUnitCreateRequest = { kind: values.kind, plate: values.plate }
  const brand = trimToNull(values.brand)
  if (brand !== null) request.brand = brand
  if (values.kind === 'TRAILER') {
    request.trailerFamily = values.trailerFamily
  } else {
    const model = trimToNull(values.model)
    if (model !== null) request.model = model
    const year = trimToNull(values.year)
    if (year !== null) request.year = Number(year)
  }
  const detail = trimToNull(values.detail)
  if (detail !== null) request.detail = detail
  return request
}
