import type { FleetUnitKind } from '../../api'

export type FleetUnitListParams = {
  kind?: FleetUnitKind
  isActive?: boolean
  q?: string
}

export const fleetKeys = {
  all: ['fleet'] as const,
  lists: () => [...fleetKeys.all, 'list'] as const,
  list: (params: FleetUnitListParams) => [...fleetKeys.lists(), params] as const,
  details: () => [...fleetKeys.all, 'detail'] as const,
  detail: (kind: FleetUnitKind, id: number) => [...fleetKeys.details(), kind, id] as const,
  create: () => [...fleetKeys.all, 'create'] as const,
  update: (kind: FleetUnitKind, id: number) => [...fleetKeys.all, 'update', kind, id] as const,
}
