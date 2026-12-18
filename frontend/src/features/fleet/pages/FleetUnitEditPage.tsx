import type { ReactNode } from 'react'
import { useIsMutating } from '@tanstack/react-query'
import { Truck } from 'lucide-react'
import { useNavigate, useParams } from 'react-router-dom'
import { toast } from 'sonner'
import type { FleetUnitDetailResponse, FleetUnitKind } from '../../../api'
import { LandingRedirect } from '../../../shared/auth/LandingRedirect'
import { fleetUnitLabel } from '../../../shared/catalogs/fleetUnit'
import { FLEET_BASE, fleetUnitDetailPath, fleetUnitKindFromSegment } from '../../../shared/paths'
import { Badge } from '../../../shared/ui/Badge'
import { BackLink } from '../../../shared/ui/BackLink'
import { Button } from '../../../shared/ui/Button'
import { EmptyState } from '../../../shared/ui/EmptyState'
import { Spinner } from '../../../shared/ui/Spinner'
import { getApiErrorMessage, isForbiddenError, isNotFoundError } from '../../../shared/utils/getApiErrorMessage'
import { FleetUnitEditForm } from '../components/FleetUnitEditForm'
import { FleetUnitStatusBadge } from '../components/FleetUnitStatusBadge'
import { FLEET_UNIT_UPDATE_ERRORS } from '../fleetApiErrors'
import { useFleetUnit } from '../hooks/useFleetUnit'
import { fleetKeys } from '../queryKeys'

export function FleetUnitEditPage() {
  const { tipo, id } = useParams()
  const kind = fleetUnitKindFromSegment(tipo)
  if (kind === undefined) {
    return <LandingRedirect />
  }
  return <FleetUnitEdit kind={kind} id={Number(id)} />
}

function FleetUnitEdit({ kind, id }: { kind: FleetUnitKind; id: number }) {
  const navigate = useNavigate()
  const { data, isLoading, isFetchedAfterMount, error, refetch } = useFleetUnit(kind, id)

  // Abierta desde la ficha, la unidad ya está en caché: el formulario espera la que se vuelve a pedir,
  // para no partir de una versión que otra persona ya cambió.
  if (isLoading || !isFetchedAfterMount) {
    return (
      <Shell kind={kind} id={id}>
        <div className="flex justify-center py-10">
          <Spinner size={28} label="Cargando la unidad" className="text-accent" />
        </div>
      </Shell>
    )
  }

  if (isNotFoundError(error)) {
    return (
      <Shell kind={kind} id={id} notFound>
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

  // Solo sin datos: si falla la recarga de la unidad ya abierta, el formulario sigue con lo escrito.
  if (!data) {
    const forbidden = isForbiddenError(error)
    return (
      <Shell kind={kind} id={id}>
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
    <Shell kind={kind} id={id} unit={data}>
      <FleetUnitEditForm
        unit={data}
        handleOwnError={(saveError) => {
          if (!isNotFoundError(saveError)) return false
          toast.error(FLEET_UNIT_UPDATE_ERRORS['FLT-001'].message)
          navigate(FLEET_BASE, { replace: true })
          return true
        }}
        onSaved={(saved) => {
          toast.success('Cambios guardados.')
          navigate(fleetUnitDetailPath(saved.kind, saved.id))
        }}
        onCancel={() => navigate(fleetUnitDetailPath(kind, id))}
      />
    </Shell>
  )
}

interface ShellProps {
  kind: FleetUnitKind
  id: number
  unit?: FleetUnitDetailResponse
  /** Sin unidad no hay ficha a la que volver: el enlace lleva a la lista. */
  notFound?: boolean
  children: ReactNode
}

function Shell({ kind, id, unit, notFound = false, children }: ShellProps) {
  // Como Cancelar: con la edición en vuelo, volver queda deshabilitado; al responder abriría la ficha igual.
  const saving = useIsMutating({ mutationKey: fleetKeys.update(kind, id) }) > 0
  return (
    <div className="mx-auto max-w-[860px] space-y-6 px-6 py-8">
      <BackLink to={notFound ? FLEET_BASE : fleetUnitDetailPath(kind, id)} disabled={saving}>
        {notFound ? 'Volver a Flota' : 'Volver a la ficha'}
      </BackLink>
      <header className="border-b border-border pb-5">
        <div className="flex flex-wrap items-center gap-3">
          <h1 className="text-2xl font-semibold text-fg">{unit ? `Editar ${fleetUnitLabel(unit)}` : 'Editar unidad'}</h1>
          {unit && !unit.hasOfficialPlate && (
            <Badge variant="info" bordered>
              Sin placa oficial
            </Badge>
          )}
          {unit && !unit.isActive && <FleetUnitStatusBadge isActive={false} />}
        </div>
      </header>
      {children}
    </div>
  )
}
