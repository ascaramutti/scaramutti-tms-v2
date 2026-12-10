import type { QueryClient } from '@tanstack/react-query'
import type { FleetUnitDetailResponse } from '../../../api'
import { sharedCatalogKeys } from '../../../shared/catalogs/queryKeys'
import { fleetKeys } from '../queryKeys'

/**
 * Lo guardado tiene que verse en la lista, en las fichas y en los combos de unidades. Después de
 * invalidar, la ficha queda sembrada con la respuesta: abre sin spinner.
 */
export async function refreshAfterFleetUnitSaved(queryClient: QueryClient, saved: FleetUnitDetailResponse) {
  await Promise.all([
    queryClient.invalidateQueries({ queryKey: fleetKeys.lists() }),
    queryClient.invalidateQueries({ queryKey: fleetKeys.details() }),
    queryClient.invalidateQueries({ queryKey: sharedCatalogKeys.fleetUnitLists() }),
  ])
  queryClient.setQueryData(fleetKeys.detail(saved.kind, saved.id), saved)
}
