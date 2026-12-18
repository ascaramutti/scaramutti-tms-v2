import { useQuery } from '@tanstack/react-query'
import { getFleetUnit, type FleetUnitDetailResponse, type FleetUnitKind } from '../../../api'
import { isForbiddenError, isNotFoundError } from '../../../shared/utils/getApiErrorMessage'
import { fleetKeys } from '../queryKeys'

export function useFleetUnit(kind: FleetUnitKind, id: number) {
  return useQuery<FleetUnitDetailResponse>({
    queryKey: fleetKeys.detail(kind, id),
    queryFn: async () => {
      const { data } = await getFleetUnit({ path: { kind, id }, throwOnError: true })
      if (!data) {
        throw new Error('Respuesta vacía del backend en GET /fleet-units/{kind}/{id}')
      }
      return data
    },
    // Sin frescura propia: volver a la ficha muestra lo que otro acaba de cambiar.
    staleTime: 0,
    retry: (intentos, error) => !isNotFoundError(error) && !isForbiddenError(error) && intentos < 1,
  })
}
