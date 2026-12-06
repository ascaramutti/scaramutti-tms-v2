import { keepPreviousData, useQuery } from '@tanstack/react-query'
import { listFleetUnits, type FleetUnitKind, type FleetUnitResponse } from '../../../api'
import { isForbiddenError } from '../../../shared/utils/getApiErrorMessage'
import { fleetKeys, type FleetUnitListParams } from '../queryKeys'

export const FLEET_SEARCH_MIN_LENGTH = 3
export const FLEET_SEARCH_MAX_LENGTH = 200

/**
 * El mínimo se cuenta sin los espacios de los bordes, pero `q` viaja tal como se escribió: partir y
 * descartar palabras es de la búsqueda, no de la pantalla.
 */
export function fleetUnitListParams({
  kind,
  isActive,
  text,
}: {
  kind?: FleetUnitKind
  isActive?: boolean
  text: string
}): FleetUnitListParams {
  return {
    ...(kind !== undefined && { kind }),
    ...(isActive !== undefined && { isActive }),
    ...(text.trim().length >= FLEET_SEARCH_MIN_LENGTH && { q: text }),
  }
}

async function fetchFleetUnits(params: FleetUnitListParams): Promise<FleetUnitResponse[]> {
  const { data } = await listFleetUnits({ query: params, throwOnError: true })
  if (!data) {
    throw new Error('Respuesta vacía del backend en GET /fleet-units')
  }
  return data
}

/** La lista de mantenimiento. No reusa la de los combos: aquella fija las activas y no busca. */
export function useFleetUnitList(params: FleetUnitListParams) {
  return useQuery({
    queryKey: fleetKeys.list(params),
    queryFn: () => fetchFleetUnits(params),
    placeholderData: keepPreviousData,
    // Sin frescura propia: volver a la pantalla muestra la baja que otro acaba de dar.
    staleTime: 0,
    retry: (intentos, error) => !isForbiddenError(error) && intentos < 1,
  })
}
