import { isAxiosError } from 'axios'
import type { Problem } from '../../api'
import type { FleetUnitFormValues } from './schemas/fleetUnit.schema'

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

/** Los campos que el servidor puede nombrar en un 400, en el orden del formulario. */
const FLEET_UNIT_FIELDS: readonly FleetUnitField[] = [
  'kind',
  'plate',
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
