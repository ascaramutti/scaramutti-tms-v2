import type { FleetUnitKind } from '../../api'

export type FleetKindFilter = 'all' | FleetUnitKind

export const FLEET_KIND_FILTER_DEFAULT: FleetKindFilter = 'all'

export const FLEET_KIND_FILTER_OPTIONS: ReadonlyArray<{ value: FleetKindFilter; label: string }> = [
  { value: 'all', label: 'Todos' },
  { value: 'TRACTOR', label: 'Tractos' },
  { value: 'TRAILER', label: 'Carretas' },
  { value: 'ESCORT', label: 'Escoltas' },
]

export function kindParam(kindFilter: FleetKindFilter): FleetUnitKind | undefined {
  return kindFilter === 'all' ? undefined : kindFilter
}

export type FleetStatusFilter = 'active' | 'inactive' | 'all'

export const FLEET_STATUS_FILTER_DEFAULT: FleetStatusFilter = 'active'

export const FLEET_STATUS_FILTER_OPTIONS: ReadonlyArray<{ value: FleetStatusFilter; label: string }> = [
  { value: 'active', label: 'Activas' },
  { value: 'inactive', label: 'De baja' },
  { value: 'all', label: 'Todas' },
]

const IS_ACTIVE_BY_FILTER: Record<FleetStatusFilter, boolean | undefined> = {
  active: true,
  inactive: false,
  all: undefined,
}

export function isActiveParam(statusFilter: FleetStatusFilter): boolean | undefined {
  return IS_ACTIVE_BY_FILTER[statusFilter]
}
