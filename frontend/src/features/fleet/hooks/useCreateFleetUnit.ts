import { useMutation, useQueryClient } from '@tanstack/react-query'
import { createFleetUnit, type FleetUnitCreateRequest, type FleetUnitDetailResponse } from '../../../api'
import { fleetKeys } from '../queryKeys'
import { refreshAfterFleetUnitSaved } from './refreshAfterFleetUnitSaved'

export function useCreateFleetUnit() {
  const queryClient = useQueryClient()
  return useMutation<FleetUnitDetailResponse, unknown, FleetUnitCreateRequest>({
    mutationKey: fleetKeys.create(),
    mutationFn: async (body) => {
      const { data } = await createFleetUnit({ body, throwOnError: true })
      if (!data) {
        throw new Error('Respuesta vacía del backend en POST /fleet-units')
      }
      return data
    },
    onSuccess: (created) => refreshAfterFleetUnitSaved(queryClient, created),
  })
}
