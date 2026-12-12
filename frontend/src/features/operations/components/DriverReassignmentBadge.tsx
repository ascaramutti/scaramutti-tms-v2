import { ResourceWarningBadge } from './ResourceWarningBadge'

const DRIVER_REASSIGNMENT_LABEL = 'Reasignar conductor'
const DRIVER_REASSIGNMENT_REASON = 'Dado de baja, ficha apagada o cambió de cargo'

/**
 * La alerta del conductor que ya no se puede asignar, junto a su nombre en el detalle del viaje.
 * Se lee sin el color: ícono y texto, y debajo el porqué a la vista, una sola vez.
 */
export function DriverReassignmentBadge() {
  return (
    <>
      <ResourceWarningBadge label={DRIVER_REASSIGNMENT_LABEL} />
      <p className="mt-0.5 text-xs text-warning-fg">{DRIVER_REASSIGNMENT_REASON}</p>
    </>
  )
}
