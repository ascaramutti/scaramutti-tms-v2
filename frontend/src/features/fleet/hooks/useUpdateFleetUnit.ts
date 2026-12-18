import { useMutation, useQueryClient } from '@tanstack/react-query'
import { updateFleetUnit, type FleetUnitDetailResponse, type FleetUnitUpdateRequest } from '../../../api'
import { fleetKeys } from '../queryKeys'
import { refreshAfterFleetUnitSaved } from './refreshAfterFleetUnitSaved'

export function useUpdateFleetUnit(unit: Pick<FleetUnitDetailResponse, 'kind' | 'id' | 'plate'>) {
  const queryClient = useQueryClient()
  return useMutation<FleetUnitDetailResponse, unknown, FleetUnitUpdateRequest>({
    mutationKey: fleetKeys.update(unit.kind, unit.id),
    mutationFn: async (body) => {
      const { data } = await updateFleetUnit({ path: { kind: unit.kind, id: unit.id }, body, throwOnError: true })
      if (!data) {
        throw new Error('Respuesta vacía del backend en PUT /fleet-units/{kind}/{id}')
      }
      return data
    },
    onSuccess: (updated) =>
      refreshAfterFleetUnitSaved(queryClient, updated, { plateChanged: updated.plate !== unit.plate }),
  })
}
