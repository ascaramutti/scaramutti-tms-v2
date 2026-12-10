import { useState } from 'react'
import { Plus } from 'lucide-react'
import { Link } from 'react-router-dom'
import { useDebouncedValue } from '../../../shared/hooks/useDebouncedValue'
import { fleetUnitCreatePath } from '../../../shared/paths'
import { buttonClasses } from '../../../shared/ui/buttonClasses'
import { PageHeader } from '../../../shared/ui/PageHeader'
import { cn } from '../../../shared/utils/cn'
import { getApiErrorMessage, isForbiddenError } from '../../../shared/utils/getApiErrorMessage'
import { FleetFilterBar } from '../components/FleetFilterBar'
import { FleetUnitsTable } from '../components/FleetUnitsTable'
import {
  FLEET_KIND_FILTER_DEFAULT,
  FLEET_STATUS_FILTER_DEFAULT,
  isActiveParam,
  kindParam,
  type FleetKindFilter,
  type FleetStatusFilter,
} from '../fleetUnitFilters'
import { fleetUnitListParams, useFleetUnitList } from '../hooks/useFleetUnitList'

/** Espera desde la última tecla antes de buscar; los tests derivan de acá sus esperas. */
export const SEARCH_DEBOUNCE_MS = 300

// El conteo nombra el tipo y el estado: con el mismo número de filas en dos filtros, un texto
// idéntico no se vuelve a leer y el cambio pasaría en silencio.
const KIND_NOUNS: Record<FleetKindFilter, { one: string; many: string; masculine: boolean }> = {
  all: { one: 'unidad', many: 'unidades', masculine: false },
  TRACTOR: { one: 'tracto', many: 'tractos', masculine: true },
  TRAILER: { one: 'carreta', many: 'carretas', masculine: false },
  ESCORT: { one: 'escolta', many: 'escoltas', masculine: false },
}

function statusWord(status: FleetStatusFilter, masculine: boolean, plural: boolean): string | null {
  if (status === 'all') return null
  if (status === 'inactive') return 'de baja'
  return (masculine ? 'activo' : 'activa') + (plural ? 's' : '')
}

function unitsAnnouncement(count: number, kind: FleetKindFilter, status: FleetStatusFilter): string {
  const noun = KIND_NOUNS[kind]
  if (count === 0) {
    if (kind === 'all' && status === 'all') return 'Sin resultados'
    return ['Sin', noun.many, statusWord(status, noun.masculine, true)].filter(Boolean).join(' ')
  }
  const plural = count !== 1
  return [count, plural ? noun.many : noun.one, statusWord(status, noun.masculine, plural)]
    .filter((part) => part !== null)
    .join(' ')
}

export function FleetListPage() {
  const [query, setQuery] = useState('')
  const [kind, setKind] = useState<FleetKindFilter>(FLEET_KIND_FILTER_DEFAULT)
  const [status, setStatus] = useState<FleetStatusFilter>(FLEET_STATUS_FILTER_DEFAULT)
  const debounced = useDebouncedValue(query, SEARCH_DEBOUNCE_MS)
  const params = fleetUnitListParams({ kind: kindParam(kind), isActive: isActiveParam(status), text: debounced })
  const { data, isLoading, isFetching, isPlaceholderData, isError, error, refetch } = useFleetUnitList(params)

  const units = data ?? []
  const forbidden = isError && isForbiddenError(error)
  const announcement =
    !isLoading && !isError && !isPlaceholderData ? unitsAnnouncement(units.length, kind, status) : ''

  return (
    <div className="mx-auto max-w-[1024px] space-y-6 px-6 py-8">
      <PageHeader
        title="Flota"
        divider
        action={
          <Link to={fleetUnitCreatePath()} className={cn(buttonClasses({ variant: 'primary' }), 'gap-1.5')}>
            <Plus className="h-4 w-4" aria-hidden="true" />
            Nueva unidad
          </Link>
        }
      />

      <FleetFilterBar
        query={query}
        onQueryChange={setQuery}
        kind={kind}
        onKindChange={setKind}
        status={status}
        onStatusChange={setStatus}
        announcement={announcement}
      />

      <FleetUnitsTable
        units={units}
        isSearch={params.q !== undefined}
        isLoading={isLoading}
        isPlaceholderData={isPlaceholderData}
        isFetching={isFetching}
        isError={isError}
        errorMessage={getApiErrorMessage(
          error,
          forbidden ? 'No tienes permiso para ver la flota.' : 'No se pudo cargar la flota. Intenta de nuevo.',
        )}
        // Repetir un 403 no lo cambia.
        onRetry={forbidden ? undefined : () => void refetch()}
      />
    </div>
  )
}
