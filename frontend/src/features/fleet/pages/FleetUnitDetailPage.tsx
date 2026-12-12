import { useState, type ReactNode } from 'react'
import { Truck } from 'lucide-react'
import { useNavigate, useParams } from 'react-router-dom'
import { toast } from 'sonner'
import type { FleetUnitKind } from '../../../api'
import { LandingRedirect } from '../../../shared/auth/LandingRedirect'
import { FLEET_BASE, fleetUnitKindFromSegment } from '../../../shared/paths'
import { BackLink } from '../../../shared/ui/BackLink'
import { Button } from '../../../shared/ui/Button'
import { EmptyState } from '../../../shared/ui/EmptyState'
import { Spinner } from '../../../shared/ui/Spinner'
import { getApiErrorMessage, isForbiddenError, isNotFoundError } from '../../../shared/utils/getApiErrorMessage'
import { FleetUnitActiveTrips } from '../components/FleetUnitActiveTrips'
import { FleetUnitAuditFooter } from '../components/FleetUnitAuditFooter'
import { FleetUnitDetailCard } from '../components/FleetUnitDetailCard'
import { FleetUnitDetailHeader } from '../components/FleetUnitDetailHeader'
import { FleetUnitStatusDialog } from '../components/FleetUnitStatusDialog'
import { FLEET_UNIT_UPDATE_ERRORS } from '../fleetApiErrors'
import { useFleetUnit } from '../hooks/useFleetUnit'

export function FleetUnitDetailPage() {
  const { tipo, id } = useParams()
  const kind = fleetUnitKindFromSegment(tipo)
  if (kind === undefined) {
    return <LandingRedirect />
  }
  return <FleetUnitDetail kind={kind} id={Number(id)} />
}

function FleetUnitDetail({ kind, id }: { kind: FleetUnitKind; id: number }) {
  const navigate = useNavigate()
  const { data, isLoading, isError, error, refetch } = useFleetUnit(kind, id)
  const [changingStatus, setChangingStatus] = useState(false)

  if (isLoading) {
    return (
      <Shell>
        <div className="flex justify-center py-10">
          <Spinner size={28} label="Cargando la unidad" className="text-accent" />
        </div>
      </Shell>
    )
  }

  if (isNotFoundError(error)) {
    return (
      <Shell>
        <EmptyState
          icon={Truck}
          title="Esta unidad no existe"
          description="Revisa el enlace o búscala en Flota."
          action={
            <Button variant="secondary" onClick={() => navigate(FLEET_BASE)}>
              Volver a Flota
            </Button>
          }
        />
      </Shell>
    )
  }

  if (isError || !data) {
    const forbidden = isForbiddenError(error)
    return (
      <Shell>
        <div role="alert" className="flex flex-col items-center gap-3 py-10 text-center">
          <p className="text-sm text-fg-body">
            {getApiErrorMessage(
              error,
              forbidden ? 'No tienes permiso para ver esta unidad.' : 'No se pudo cargar la unidad. Intenta de nuevo.',
            )}
          </p>
          {!forbidden && (
            <Button variant="secondary" onClick={() => void refetch()}>
              Reintentar
            </Button>
          )}
        </div>
      </Shell>
    )
  }

  return (
    <Shell>
      <FleetUnitDetailHeader unit={data} onChangeStatus={() => setChangingStatus(true)} />
      <FleetUnitDetailCard unit={data} />
      {data.kind !== 'ESCORT' && data.activeServices.length > 0 && (
        <FleetUnitActiveTrips services={data.activeServices} />
      )}
      <FleetUnitAuditFooter
        createdAt={data.createdAt}
        createdBy={data.createdBy}
        updatedAt={data.updatedAt}
        updatedBy={data.updatedBy}
      />
      {changingStatus && (
        <FleetUnitStatusDialog
          unit={data}
          onClose={() => setChangingStatus(false)}
          onNotFound={() => {
            toast.error(FLEET_UNIT_UPDATE_ERRORS['FLT-001'].message)
            navigate(FLEET_BASE, { replace: true })
          }}
        />
      )}
    </Shell>
  )
}

function Shell({ children }: { children: ReactNode }) {
  return (
    <div className="mx-auto max-w-[860px] space-y-6 px-6 py-8">
      <BackLink to={FLEET_BASE}>Volver a Flota</BackLink>
      {children}
    </div>
  )
}
