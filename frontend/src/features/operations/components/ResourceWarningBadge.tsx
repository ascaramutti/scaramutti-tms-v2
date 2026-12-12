import { TriangleAlert } from 'lucide-react'
import { Badge } from '../../../shared/ui/Badge'

/**
 * La pastilla de un recurso del viaje que hay que atender, debajo de él en el detalle. Nunca se
 * parte: en dos líneas pierde la forma en la columna angosta.
 */
export function ResourceWarningBadge({ label }: { label: string }) {
  return (
    <span className="mt-1 block whitespace-nowrap">
      <Badge variant="warning">
        <TriangleAlert className="h-3.5 w-3.5" aria-hidden="true" />
        {label}
      </Badge>
    </span>
  )
}
