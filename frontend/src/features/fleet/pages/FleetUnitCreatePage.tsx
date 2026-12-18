import { useIsMutating } from '@tanstack/react-query'
import { useNavigate } from 'react-router-dom'
import { toast } from 'sonner'
import { FLEET_BASE, fleetUnitDetailPath } from '../../../shared/paths'
import { BackLink } from '../../../shared/ui/BackLink'
import { PageHeader } from '../../../shared/ui/PageHeader'
import { FleetUnitCreateForm } from '../components/FleetUnitCreateForm'
import { fleetKeys } from '../queryKeys'

export function FleetUnitCreatePage() {
  const navigate = useNavigate()
  // Como Cancelar: con el alta en vuelo, volver queda deshabilitado; al responder abriría la ficha igual.
  const saving = useIsMutating({ mutationKey: fleetKeys.create() }) > 0
  return (
    <div className="mx-auto max-w-[860px] space-y-6 px-6 py-8">
      <BackLink to={FLEET_BASE} disabled={saving}>
        Volver a Flota
      </BackLink>
      <PageHeader title="Nueva unidad" divider />
      <FleetUnitCreateForm
        onCreated={(created) => {
          toast.success('Unidad creada.')
          navigate(fleetUnitDetailPath(created.kind, created.id))
        }}
        onCancel={() => navigate(FLEET_BASE)}
      />
    </div>
  )
}
