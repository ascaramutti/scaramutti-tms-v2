import { useMemo } from 'react'
import type { FleetUnitDetailResponse } from '../../../api'
import { FLEET_UNIT_CREATE_ERRORS } from '../fleetApiErrors'
import { useCreateFleetUnit } from '../hooks/useCreateFleetUnit'
import { fleetUnitCreateDefaults, toFleetUnitCreateRequest } from '../schemas/fleetUnit.schema'
import { FleetUnitForm } from './FleetUnitForm'

interface FleetUnitCreateFormProps {
  onCreated: (created: FleetUnitDetailResponse) => void
  onCancel: () => void
}

/** El alta: el formulario común, vacío, que crea. */
export function FleetUnitCreateForm({ onCreated, onCancel }: FleetUnitCreateFormProps) {
  const createFleetUnit = useCreateFleetUnit()
  const defaultValues = useMemo(() => fleetUnitCreateDefaults(), [])
  return (
    <FleetUnitForm
      defaultValues={defaultValues}
      save={(values) => createFleetUnit.mutateAsync(toFleetUnitCreateRequest(values))}
      errors={FLEET_UNIT_CREATE_ERRORS}
      fallbackMessage="No se pudo crear la unidad. Intenta de nuevo."
      submitLabel="Crear unidad"
      onSaved={onCreated}
      onCancel={onCancel}
    />
  )
}
