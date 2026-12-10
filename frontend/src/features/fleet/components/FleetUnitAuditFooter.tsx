import type { FleetUnitDetailResponse } from '../../../api'
import { formatDate } from '../../../shared/utils/formatters'

type Audit = Pick<FleetUnitDetailResponse, 'createdAt' | 'createdBy' | 'updatedAt' | 'updatedBy'>

export function FleetUnitAuditFooter({ createdAt, createdBy, updatedAt, updatedBy }: Audit) {
  const parts = [
    createdBy ? `Creada por ${createdBy.fullName} el ${formatDate(createdAt)}` : 'Sin registro de quién la creó',
    ...(updatedBy ? [`Modificada por ${updatedBy.fullName} el ${formatDate(updatedAt)}`] : []),
  ]
  return (
    <footer className="text-xs text-fg-muted">
      <p>{parts.join(' · ')}</p>
    </footer>
  )
}
