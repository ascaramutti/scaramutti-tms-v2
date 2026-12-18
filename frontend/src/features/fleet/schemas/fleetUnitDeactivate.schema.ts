import { z } from 'zod'
import type { FleetUnitDeactivateRequest } from '../../../api'
import { trimEdgeBlanks } from './fleetUnit.schema'

export const FLEET_DEACTIVATION_REASON_MIN_LENGTH = 3
export const FLEET_DEACTIVATION_REASON_MAX_LENGTH = 200
export const DEACTIVATION_REASON_MESSAGE = 'Escribe el motivo de la baja (al menos 3 caracteres).'

export const fleetUnitDeactivateSchema = z.object({
  reason: z.string().superRefine((reason, ctx) => {
    const trimmed = trimEdgeBlanks(reason)
    if (trimmed.length < FLEET_DEACTIVATION_REASON_MIN_LENGTH) {
      ctx.addIssue({ code: 'custom', message: DEACTIVATION_REASON_MESSAGE })
    } else if (trimmed.length > FLEET_DEACTIVATION_REASON_MAX_LENGTH) {
      ctx.addIssue({ code: 'custom', message: `Escribe hasta ${FLEET_DEACTIVATION_REASON_MAX_LENGTH} caracteres.` })
    }
  }),
})

export type FleetUnitDeactivateValues = z.infer<typeof fleetUnitDeactivateSchema>

export function toFleetUnitDeactivateRequest(values: FleetUnitDeactivateValues): FleetUnitDeactivateRequest {
  return { reason: trimEdgeBlanks(values.reason) }
}
