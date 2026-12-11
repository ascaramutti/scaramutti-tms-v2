import { isAxiosError } from 'axios'
import type { Problem } from '../../api'
import { PLATE_REASON_MESSAGE, type FleetUnitFormValues } from './schemas/fleetUnit.schema'

export type FleetUnitField = keyof FleetUnitFormValues

export interface FleetUnitApiError {
  /** Sin campo, el texto va en el aviso general del formulario. */
  field?: FleetUnitField
  message: string
}

/** Textos propios por código, en lugar del detail del servidor. */
export const FLEET_UNIT_CREATE_ERRORS: Record<string, FleetUnitApiError> = {
  'FLT-002': { field: 'plate', message: 'Ya existe una unidad con esa placa. Puede estar en otro tipo o dada de baja.' },
  'FLT-005': { field: 'trailerFamily', message: 'Elige un tipo de carreta de la lista.' },
  'FLT-007': { message: 'Otra persona está modificando esta unidad. Intenta de nuevo.' },
  'COM-003': { message: 'No tienes permiso para modificar la flota.' },
}

/** La edición suma el motivo y la unidad que no existe; esta última la atiende la página. */
export const FLEET_UNIT_UPDATE_ERRORS: Record<string, FleetUnitApiError> = {
  ...FLEET_UNIT_CREATE_ERRORS,
  'FLT-003': { field: 'plateChangeReason', message: PLATE_REASON_MESSAGE },
  'FLT-001': { message: 'Esta unidad no existe.' },
}

/** El servidor pidió motivo sin que la placa cambiara aquí: otra persona la cambió desde que se abrió la edición. */
export const FLEET_UNIT_PLATE_CHANGED_ELSEWHERE =
  'La placa de esta unidad cambió mientras la editabas. Vuelve a abrirla para ver la actual.'

/** Dar de baja y reactivar: el motivo rechazado va en su campo y la unidad que no existe la atiende la página. */
const FLEET_UNIT_STATUS_ERRORS: Record<string, string> = {
  'FLT-007': FLEET_UNIT_CREATE_ERRORS['FLT-007'].message,
  'COM-003': FLEET_UNIT_CREATE_ERRORS['COM-003'].message,
}

/** El aviso del diálogo: el texto propio del código o, sin él, el del servidor. */
export function fleetUnitStatusErrorMessage(error: unknown): string {
  const fallback = 'No se pudo cambiar el estado de la unidad. Intenta de nuevo.'
  if (!isAxiosError(error)) return fallback
  if (!error.response) return 'No pudimos conectar. Intenta de nuevo.'
  const problem = error.response.data as Problem | undefined
  return (problem?.code && FLEET_UNIT_STATUS_ERRORS[problem.code]) || problem?.detail || fallback
}

/** Los campos que el servidor puede nombrar en un 400, en el orden del formulario. */
const FLEET_UNIT_FIELDS: readonly FleetUnitField[] = [
  'kind',
  'plate',
  'plateChangeReason',
  'trailerFamily',
  'brand',
  'model',
  'year',
  'detail',
]

export function firstInFormOrder(fields: readonly FleetUnitField[]): FleetUnitField | undefined {
  return [...fields].sort((a, b) => FLEET_UNIT_FIELDS.indexOf(a) - FLEET_UNIT_FIELDS.indexOf(b))[0]
}

export type FleetUnitErrorOutcome =
  | { kind: 'fields'; fields: { field: FleetUnitField; message: string }[] }
  | { kind: 'general'; message: string }

/** Un rechazo de validación del servidor que no nombra campos. */
export function isUnlistedValidationError(error: unknown): boolean {
  if (!isAxiosError(error) || error.response?.status !== 400) return false
  const problem = error.response.data as Problem | undefined
  return problem?.code === 'COM-001' && !problem.errors?.length
}

/** Dónde va un error del envío: en sus campos o, si no nombra ninguno del formulario, en el aviso general. */
export function readFleetUnitApiError(
  error: unknown,
  errors: Record<string, FleetUnitApiError>,
  fallbackMessage: string,
): FleetUnitErrorOutcome {
  if (!isAxiosError(error)) return { kind: 'general', message: fallbackMessage }
  const problem = error.response?.data as Problem | undefined
  const known = problem?.code ? errors[problem.code] : undefined
  if (known?.field) return { kind: 'fields', fields: [{ field: known.field, message: known.message }] }
  if (known) return { kind: 'general', message: known.message }
  const fields = (problem?.errors ?? []).flatMap((fieldError) =>
    FLEET_UNIT_FIELDS.includes(fieldError.field as FleetUnitField)
      ? [{ field: fieldError.field as FleetUnitField, message: fieldError.message }]
      : [],
  )
  if (error.response?.status === 400 && fields.length > 0) return { kind: 'fields', fields }
  return { kind: 'general', message: problem?.detail || fallbackMessage }
}
