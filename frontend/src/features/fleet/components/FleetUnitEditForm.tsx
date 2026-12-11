import { useMemo, useState } from 'react'
import type { FleetUnitDetailResponse } from '../../../api'
import { FLEET_UNIT_UPDATE_ERRORS } from '../fleetApiErrors'
import { useUpdateFleetUnit } from '../hooks/useUpdateFleetUnit'
import { fleetUnitEditDefaults, toFleetUnitUpdateRequest } from '../schemas/fleetUnit.schema'
import { FleetUnitForm } from './FleetUnitForm'

interface FleetUnitEditFormProps {
  unit: FleetUnitDetailResponse
  onSaved: (saved: FleetUnitDetailResponse) => void
  onCancel: () => void
  handleOwnError: (error: unknown) => boolean
}

/**
 * La edición: el formulario común, abierto con lo guardado, con el tipo fijo. Trabaja contra la
 * unidad como estaba al abrir: el refresco al guardar no le cambia la placa de comparación.
 */
export function FleetUnitEditForm({ unit, onSaved, onCancel, handleOwnError }: FleetUnitEditFormProps) {
  const [opened] = useState(unit)
  const updateFleetUnit = useUpdateFleetUnit(opened)
  const defaultValues = useMemo(() => fleetUnitEditDefaults(opened), [opened])
  return (
    <FleetUnitForm
      defaultValues={defaultValues}
      editing={opened}
      save={(values) => updateFleetUnit.mutateAsync(toFleetUnitUpdateRequest(values, opened.plate))}
      errors={FLEET_UNIT_UPDATE_ERRORS}
      fallbackMessage="No se pudieron guardar los cambios. Intenta de nuevo."
      submitLabel="Guardar cambios"
      onSaved={onSaved}
      onCancel={onCancel}
      handleOwnError={handleOwnError}
    />
  )
}
