import { z } from 'zod'
import type {
  FleetUnitCreateRequest,
  FleetUnitDetailResponse,
  FleetUnitKind,
  FleetUnitUpdateRequest,
  TrailerFamily,
} from '../../../api'
import { todayInLima } from '../../../shared/utils/limaDate'
import { trimToNull } from '../../../shared/utils/trimToNull'

/** Topes del contrato. */
export const FLEET_BRAND_MAX_LENGTH = 50
export const FLEET_MODEL_MAX_LENGTH = 50
export const FLEET_DETAIL_MAX_LENGTH = 100
export const FLEET_YEAR_MIN = 1950
export const FLEET_PLATE_REASON_MIN_LENGTH = 3
export const FLEET_PLATE_REASON_MAX_LENGTH = 200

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
  /** Solo en la edición, y solo si la placa cambia. */
  plateChangeReason: string
}

const PLATE_SEPARATORS = /[ \t\n\v\f\r\u0085\p{Z}-]/gu
const PLATE_SHAPE = /^[A-Za-z0-9]{6}$/
export const PLATE_REASON_MESSAGE = 'Escribe el motivo del cambio de placa (al menos 3 caracteres).'

// El servidor recorta también los invisibles de Unicode: con el recorte común, un motivo que se ve
// de tres caracteres pasaría aquí y volvería rechazado.
const EDGE_BLANKS = /^[\p{Z}\p{Cc}\p{Cf}]+|[\p{Z}\p{Cc}\p{Cf}]+$/gu

export function trimEdgeBlanks(text: string): string {
  return text.replace(EDGE_BLANKS, '')
}

function compactPlate(plate: string): string {
  return plate.replace(PLATE_SEPARATORS, '')
}

export function displayPlate(plate: string): string {
  return compactPlate(plate).replace(/[a-z]/g, (letter) => letter.toUpperCase())
}

/** La placa cambia si, normalizada, difiere de la guardada: así lo mide el servidor. */
export function plateChanged(plate: string, savedPlate: string | undefined): boolean {
  return savedPlate !== undefined && displayPlate(plate) !== savedPlate
}

export function currentYearInLima(): number {
  return Number(todayInLima().slice(0, 4))
}

interface FleetUnitSchemaOptions {
  maxYear?: number
  /** En la edición, la placa guardada: decide si se exige el número y se pide el motivo. */
  savedPlate?: string
}

export function buildFleetUnitSchema({ maxYear = currentYearInLima() + 1, savedPlate }: FleetUnitSchemaOptions = {}) {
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
      plateChangeReason: z.string(),
    })
    .superRefine((values, ctx) => {
      const plate = compactPlate(values.plate)
      // Una unidad sin placa oficial guarda su código sin números: se acepta mientras no cambie.
      const changed = savedPlate === undefined || plateChanged(values.plate, savedPlate)
      if (plate === '') {
        ctx.addIssue({ code: 'custom', path: ['plate'], message: 'Indica la placa.' })
      } else if (!PLATE_SHAPE.test(plate)) {
        ctx.addIssue({ code: 'custom', path: ['plate'], message: 'La placa tiene 6 letras o números.' })
      } else if (!/\d/.test(plate)) {
        if (changed) ctx.addIssue({ code: 'custom', path: ['plate'], message: 'La placa lleva al menos un número.' })
      }
      if (savedPlate !== undefined && changed) {
        const reason = trimEdgeBlanks(values.plateChangeReason)
        if (reason.length < FLEET_PLATE_REASON_MIN_LENGTH) {
          ctx.addIssue({ code: 'custom', path: ['plateChangeReason'], message: PLATE_REASON_MESSAGE })
        } else if (reason.length > FLEET_PLATE_REASON_MAX_LENGTH) {
          ctx.addIssue({
            code: 'custom',
            path: ['plateChangeReason'],
            message: `Escribe hasta ${FLEET_PLATE_REASON_MAX_LENGTH} caracteres.`,
          })
        }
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
  return { kind: 'TRACTOR', plate: '', brand: '', model: '', year: '', trailerFamily: null, detail: '', plateChangeReason: '' }
}

export function fleetUnitEditDefaults(unit: FleetUnitDetailResponse): FleetUnitFormValues {
  return {
    kind: unit.kind,
    plate: unit.plate,
    brand: unit.brand ?? '',
    model: unit.model ?? '',
    year: unit.year === null || unit.year === undefined ? '' : String(unit.year),
    trailerFamily: unit.trailerFamily ?? null,
    detail: unit.detail ?? '',
    plateChangeReason: '',
  }
}

/** Lo que el tipo lleva, sin los opcionales vacíos. */
function addFleetUnitFields(values: FleetUnitFormValues, request: FleetUnitUpdateRequest) {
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
}

/** La placa viaja como se escribió, para que la normalización tenga un solo dueño. */
export function toFleetUnitCreateRequest(values: FleetUnitFormValues): FleetUnitCreateRequest {
  const request: FleetUnitCreateRequest = { kind: values.kind, plate: values.plate }
  addFleetUnitFields(values, request)
  return request
}

/** El tipo va en la URL; el motivo, solo si la placa cambió. */
export function toFleetUnitUpdateRequest(values: FleetUnitFormValues, savedPlate: string): FleetUnitUpdateRequest {
  const request: FleetUnitUpdateRequest = { plate: values.plate }
  addFleetUnitFields(values, request)
  if (plateChanged(values.plate, savedPlate)) request.plateChangeReason = trimEdgeBlanks(values.plateChangeReason)
  return request
}
