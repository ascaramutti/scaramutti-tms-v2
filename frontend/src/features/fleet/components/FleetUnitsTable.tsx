import { useNavigate } from 'react-router-dom'
import type { FleetUnitResponse } from '../../../api'
import { FLEET_UNIT_KIND_LABEL, fleetUnitKey, fleetUnitLabel } from '../../../shared/catalogs/fleetUnit'
import { fleetUnitDetailPath } from '../../../shared/paths'
import { Badge } from '../../../shared/ui/Badge'
import { DataTable, type Column } from '../../../shared/ui/DataTable'
import { FLEET_NO_VALUE, fleetUnitDescription } from '../fleetUnitLabels'
import { FleetUnitStatusBadge } from './FleetUnitStatusBadge'

interface FleetUnitsTableProps {
  units: FleetUnitResponse[]
  isSearch: boolean
  isLoading: boolean
  isPlaceholderData: boolean
  isFetching: boolean
  isError: boolean
  errorMessage: string
  onRetry?: () => void
}

const COLUMNS: Column<FleetUnitResponse>[] = [
  {
    key: 'kind',
    header: 'Tipo',
    className: 'whitespace-nowrap',
    render: (unit) => FLEET_UNIT_KIND_LABEL[unit.kind],
  },
  {
    key: 'plate',
    header: 'Placa',
    className: 'whitespace-nowrap',
    render: (unit) => (
      <span className="inline-flex items-center gap-2">
        <span className="font-medium text-fg">{unit.plate}</span>
        {!unit.hasOfficialPlate && (
          <Badge variant="info" bordered>
            Sin placa oficial
          </Badge>
        )}
      </span>
    ),
  },
  {
    key: 'description',
    header: 'Descripción',
    // Con ancho cero la columna toma lo que sobra y el texto se corta; entero sigue en la celda.
    className: 'w-full max-w-0',
    render: (unit) => <span className="block truncate">{fleetUnitDescription(unit) ?? FLEET_NO_VALUE}</span>,
  },
  {
    key: 'status',
    header: 'Estado',
    className: 'whitespace-nowrap',
    render: (unit) => <FleetUnitStatusBadge isActive={unit.isActive} />,
  },
]

// La fila entera es el botón y su nombre tapa las celdas: tiene que decir todo lo que ellas dicen.
function rowLabel(unit: FleetUnitResponse): string {
  return [
    `Ver la ficha de ${fleetUnitLabel(unit)}`,
    ...(unit.hasOfficialPlate ? [] : ['sin placa oficial']),
    fleetUnitDescription(unit) ?? 'sin descripción',
    unit.isActive ? 'activa' : 'de baja',
  ].join(', ')
}

export function FleetUnitsTable({
  units,
  isSearch,
  isLoading,
  isPlaceholderData,
  isFetching,
  isError,
  errorMessage,
  onRetry,
}: FleetUnitsTableProps) {
  const navigate = useNavigate()
  return (
    <DataTable
      columns={COLUMNS}
      data={units}
      keyExtractor={fleetUnitKey}
      page={0}
      size={units.length}
      total={units.length}
      totalPages={1}
      onPageChange={() => {}}
      // Un vacío heredado del filtro anterior no es la respuesta a este: se muestra como carga.
      isLoading={isLoading || (isPlaceholderData && units.length === 0)}
      loadingLabel="Cargando la flota"
      isFetching={isFetching}
      isError={isError}
      errorMessage={errorMessage}
      onRetry={onRetry}
      emptyTitle={isSearch ? 'No encontramos unidades con esa búsqueda' : 'No hay unidades con este filtro'}
      emptyDescription={
        isSearch ? 'Revisa la escritura, prueba con menos palabras o cambia el filtro.' : undefined
      }
      caption="Unidades de la flota"
      onRowClick={(unit) => navigate(fleetUnitDetailPath(unit.kind, unit.id))}
      rowLabel={rowLabel}
    />
  )
}
