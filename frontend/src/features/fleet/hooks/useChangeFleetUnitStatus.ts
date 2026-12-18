import { useMutation, useQueryClient } from '@tanstack/react-query'
import {
  deactivateFleetUnit,
  reactivateFleetUnit,
  type FleetUnitDeactivateRequest,
  type FleetUnitDetailResponse,
} from '../../../api'
import { refreshAfterFleetUnitSaved } from './refreshAfterFleetUnitSaved'

export type FleetUnitStatusChange =
  | { action: 'deactivate'; body: FleetUnitDeactivateRequest }
  | { action: 'reactivate' }

export function useChangeFleetUnitStatus(unit: Pick<FleetUnitDetailResponse, 'kind' | 'id'>) {
  const queryClient = useQueryClient()
  return useMutation<FleetUnitDetailResponse, unknown, FleetUnitStatusChange>({
    mutationFn: async (change) => {
      const path = { kind: unit.kind, id: unit.id }
      const { data } =
        change.action === 'deactivate'
          ? await deactivateFleetUnit({ path, body: change.body, throwOnError: true })
          : await reactivateFleetUnit({ path, throwOnError: true })
      if (!data) {
        throw new Error(`Respuesta vacía del backend en POST /fleet-units/{kind}/{id}/${change.action}`)
      }
      return data
    },
    onSuccess: (changed) => refreshAfterFleetUnitSaved(queryClient, changed, { statusChanged: true }),
  })
}
