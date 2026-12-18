import { Pencil, Power } from 'lucide-react'
import { Link } from 'react-router-dom'
import type { FleetUnitDetailResponse } from '../../../api'
import { fleetUnitLabel } from '../../../shared/catalogs/fleetUnit'
import { fleetUnitEditPath } from '../../../shared/paths'
import { Badge } from '../../../shared/ui/Badge'
import { Button } from '../../../shared/ui/Button'
import { buttonClasses } from '../../../shared/ui/buttonClasses'
import { cn } from '../../../shared/utils/cn'
import { formatDate } from '../../../shared/utils/formatters'
import { fleetUnitSubtitle } from '../fleetUnitLabels'
import { FleetUnitStatusBadge } from './FleetUnitStatusBadge'

function deactivationLine(unit: FleetUnitDetailResponse): string {
  if (!unit.deactivatedAt) return 'De baja, sin motivo registrado'
  const reason = unit.deactivationReason ? ` · Motivo: ${unit.deactivationReason}` : ''
  return `De baja desde el ${formatDate(unit.deactivatedAt)}${reason}`
}

export function FleetUnitDetailHeader({
  unit,
  onChangeStatus,
}: {
  unit: FleetUnitDetailResponse
  onChangeStatus: () => void
}) {
  const subtitle = fleetUnitSubtitle(unit)
  return (
    <header className="border-b border-border pb-5">
      <div className="flex flex-wrap items-center gap-3">
        <h1 className="text-2xl font-semibold text-fg">{fleetUnitLabel(unit)}</h1>
        {!unit.hasOfficialPlate && (
          <Badge variant="info" bordered>
            Sin placa oficial
          </Badge>
        )}
        <FleetUnitStatusBadge isActive={unit.isActive} />
        <Link to={fleetUnitEditPath(unit.kind, unit.id)} className={cn(buttonClasses({ variant: 'secondary' }), 'ml-auto')}>
          <Pencil className="mr-2 h-4 w-4" aria-hidden="true" />
          Editar
        </Link>
        <Button variant={unit.isActive ? 'danger' : 'success'} onClick={onChangeStatus}>
          <Power className="mr-2 h-4 w-4" aria-hidden="true" />
          {unit.isActive ? 'Dar de baja' : 'Reactivar'}
        </Button>
      </div>
      {subtitle && <p className="mt-1 break-words text-sm text-fg-muted">{subtitle}</p>}
      {!unit.isActive && <p className="mt-1 break-words text-sm text-fg-body">{deactivationLine(unit)}</p>}
      {!unit.hasOfficialPlate && <p className="mt-1 text-sm text-fg-body">Esta unidad no tiene placa oficial. Cuando llegue, cárgala desde Editar.</p>}
    </header>
  )
}
