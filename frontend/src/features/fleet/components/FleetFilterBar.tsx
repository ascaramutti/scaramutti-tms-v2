import { Search } from 'lucide-react'
import { cn } from '../../../shared/utils/cn'
import { Card } from '../../../shared/ui/Card'
import { FIELD_LABEL, fieldClasses } from '../../../shared/ui/fieldClasses'
import { FLEET_SEARCH_MAX_LENGTH, FLEET_SEARCH_MIN_LENGTH } from '../hooks/useFleetUnitList'
import {
  FLEET_KIND_FILTER_OPTIONS,
  FLEET_STATUS_FILTER_OPTIONS,
  type FleetKindFilter,
  type FleetStatusFilter,
} from '../fleetUnitFilters'

interface FleetFilterBarProps {
  query: string
  onQueryChange: (next: string) => void
  kind: FleetKindFilter
  onKindChange: (next: FleetKindFilter) => void
  status: FleetStatusFilter
  onStatusChange: (next: FleetStatusFilter) => void
  announcement: string
}

const inputClasses = cn('w-full', fieldClasses({ density: 'compact' }))

export function FleetFilterBar({
  query,
  onQueryChange,
  kind,
  onKindChange,
  status,
  onStatusChange,
  announcement,
}: FleetFilterBarProps) {
  const typedLength = query.trim().length
  const showHint = typedLength > 0 && typedLength < FLEET_SEARCH_MIN_LENGTH

  return (
    <Card padding="md">
      <div className="grid gap-x-4 gap-y-1.5 sm:grid-cols-[1fr_12rem_12rem]">
        <div>
          <label htmlFor="q" className={FIELD_LABEL}>
            Buscar
          </label>
          <div className="relative">
            <Search
              className="pointer-events-none absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 text-fg-subtle"
              aria-hidden="true"
            />
            <input
              id="q"
              type="search"
              value={query}
              onChange={(event) => onQueryChange(event.target.value)}
              maxLength={FLEET_SEARCH_MAX_LENGTH}
              aria-describedby={showHint ? 'q-hint' : 'q-help'}
              className={cn(inputClasses, 'pl-9 pr-3')}
            />
          </div>
        </div>
        <div>
          <label htmlFor="kind" className={FIELD_LABEL}>
            Tipo
          </label>
          <select
            id="kind"
            value={kind}
            onChange={(event) => onKindChange(event.target.value as FleetKindFilter)}
            className={inputClasses}
          >
            {FLEET_KIND_FILTER_OPTIONS.map((option) => (
              <option key={option.value} value={option.value}>
                {option.label}
              </option>
            ))}
          </select>
        </div>
        <div>
          <label htmlFor="status" className={FIELD_LABEL}>
            Estado
          </label>
          <select
            id="status"
            value={status}
            onChange={(event) => onStatusChange(event.target.value as FleetStatusFilter)}
            className={inputClasses}
          >
            {FLEET_STATUS_FILTER_OPTIONS.map((option) => (
              <option key={option.value} value={option.value}>
                {option.label}
              </option>
            ))}
          </select>
        </div>
        {showHint ? (
          <p id="q-hint" className="text-xs text-fg-muted">
            Ingresa al menos {FLEET_SEARCH_MIN_LENGTH} caracteres para buscar.
          </p>
        ) : (
          <p id="q-help" className="text-xs text-fg-muted">
            Placa, descripción, tipo de carreta, marca o modelo
          </p>
        )}
        {/* Siempre montada: una región viva que entra al árbol con su texto no se anuncia. */}
        <p aria-live="polite" className="text-xs text-fg-muted sm:col-span-2 sm:text-right">
          {announcement}
        </p>
      </div>
    </Card>
  )
}
