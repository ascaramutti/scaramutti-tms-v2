import type { FleetUnitDetailResponse } from '../../../api'
import { FLEET_UNIT_KIND_LABEL } from '../../../shared/catalogs/fleetUnit'
import { DetailCard, Field } from '../../operations/components/detail/DetailCard'
import { FLEET_NO_VALUE, TRAILER_FAMILY_LABEL } from '../fleetUnitLabels'

function orDash(value: string | number | null | undefined): string {
  return value == null || String(value).trim() === '' ? FLEET_NO_VALUE : String(value)
}

export function FleetUnitDetailCard({ unit }: { unit: FleetUnitDetailResponse }) {
  return (
    <DetailCard title="Datos de la unidad" headingId="unidad-datos">
      <dl className="mt-4 grid grid-cols-2 gap-4 sm:grid-cols-5">
        <Field label="Tipo" value={FLEET_UNIT_KIND_LABEL[unit.kind]} />
        <Field label="Placa" value={unit.plate} />
        {unit.kind === 'TRAILER' ? (
          <>
            <Field
              label="Tipo de carreta"
              value={unit.trailerFamily ? TRAILER_FAMILY_LABEL[unit.trailerFamily] : FLEET_NO_VALUE}
            />
            <Field label="Marca" value={orDash(unit.brand)} />
          </>
        ) : (
          <>
            <Field label="Marca" value={orDash(unit.brand)} />
            <Field label="Modelo" value={orDash(unit.model)} />
            <Field label="Año" value={orDash(unit.year)} />
          </>
        )}
        <Field label="Descripción" value={orDash(unit.detail)} className="col-span-full break-words" />
      </dl>
    </DetailCard>
  )
}
