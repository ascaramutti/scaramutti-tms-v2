import { Badge } from '../../../shared/ui/Badge'

export function FleetUnitStatusBadge({ isActive }: { isActive: boolean }) {
  return isActive ? <Badge variant="success">Activa</Badge> : <Badge>De baja</Badge>
}
