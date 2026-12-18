import type { QueryClient } from '@tanstack/react-query'
import type { FleetUnitDetailResponse } from '../../../api'
import { sharedCatalogKeys } from '../../../shared/catalogs/queryKeys'
import { operationsKeys } from '../../operations/queryKeys'
import { warehouseKeys } from '../../warehouse/queryKeys'
import { fleetKeys } from '../queryKeys'

/**
 * Lo guardado tiene que verse en la lista, en las fichas y en los combos de unidades; una placa
 * nueva, también en los viajes y en lo de almacén que la muestra; una baja o una reactivación, en los
 * viajes y en sus indicadores. Después de invalidar, la ficha queda sembrada con la respuesta: abre
 * sin spinner.
 */
export async function refreshAfterFleetUnitSaved(
  queryClient: QueryClient,
  saved: FleetUnitDetailResponse,
  { plateChanged = false, statusChanged = false }: { plateChanged?: boolean; statusChanged?: boolean } = {},
) {
  await Promise.all([
    queryClient.invalidateQueries({ queryKey: fleetKeys.lists() }),
    queryClient.invalidateQueries({ queryKey: fleetKeys.details() }),
    queryClient.invalidateQueries({ queryKey: sharedCatalogKeys.fleetUnitLists() }),
    ...(plateChanged || statusChanged
      ? [
          queryClient.invalidateQueries({ queryKey: operationsKeys.serviceLists() }),
          queryClient.invalidateQueries({ queryKey: operationsKeys.serviceDetails() }),
        ]
      : []),
    ...(statusChanged ? [queryClient.invalidateQueries({ queryKey: operationsKeys.serviceStats() })] : []),
    ...(plateChanged
      ? [
          queryClient.invalidateQueries({ queryKey: warehouseKeys.withdrawals() }),
          queryClient.invalidateQueries({ queryKey: warehouseKeys.kardexes() }),
          queryClient.invalidateQueries({ queryKey: warehouseKeys.reports() }),
        ]
      : []),
  ])
  queryClient.setQueryData(fleetKeys.detail(saved.kind, saved.id), saved)
}
