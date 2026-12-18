import { useEffect, useState } from 'react'
import { zodResolver } from '@hookform/resolvers/zod'
import { isAxiosError } from 'axios'
import { TriangleAlert } from 'lucide-react'
import { useForm } from 'react-hook-form'
import { toast } from 'sonner'
import type { FleetUnitActiveService, FleetUnitDetailResponse, FleetUnitKind, Problem } from '../../../api'
import { Alert } from '../../../shared/ui/Alert'
import { ConfirmActionDialog } from '../../../shared/ui/ConfirmActionDialog'
import { Textarea } from '../../../shared/ui/Textarea'
import { isNotFoundError } from '../../../shared/utils/getApiErrorMessage'
import { stripControlChars } from '../../../shared/utils/sanitizeText'
import { SERVICE_STATUS_PRESENTATION } from '../../operations/status/serviceStatusPresentation'
import { fleetUnitStatusErrorMessage } from '../fleetApiErrors'
import { useChangeFleetUnitStatus, type FleetUnitStatusChange } from '../hooks/useChangeFleetUnitStatus'
import {
  DEACTIVATION_REASON_MESSAGE,
  fleetUnitDeactivateSchema,
  toFleetUnitDeactivateRequest,
  type FleetUnitDeactivateValues,
} from '../schemas/fleetUnitDeactivate.schema'

interface FleetUnitStatusDialogProps {
  unit: FleetUnitDetailResponse
  onClose: () => void
  /** Un 404 al confirmar: lo resuelve la página. */
  onNotFound: () => void
}

type FleetUnitStatusAction = FleetUnitStatusChange['action']

export function FleetUnitStatusDialog({ unit, onClose, onNotFound }: FleetUnitStatusDialogProps) {
  // Fijada al abrir: al confirmar, la ficha se siembra con el estado nuevo antes de cerrar.
  const [action] = useState<FleetUnitStatusAction>(unit.isActive ? 'deactivate' : 'reactivate')
  const changeStatus = useChangeFleetUnitStatus(unit)
  const [error, setError] = useState<string | null>(null)
  const {
    register,
    handleSubmit,
    setError: setFieldError,
    setFocus,
    formState: { errors },
  } = useForm<FleetUnitDeactivateValues>({
    resolver: zodResolver(fleetUnitDeactivateSchema),
    defaultValues: { reason: '' },
  })
  const copy = COPY[action]
  const noun = UNIT_NOUN[unit.kind]
  const [reasonRejected, setReasonRejected] = useState(false)

  // El motivo está deshabilitado mientras envía: el foco llega cuando vuelve a habilitarse.
  useEffect(() => {
    if (reasonRejected && !changeStatus.isPending) setFocus('reason')
  }, [reasonRejected, changeStatus.isPending, setFocus])

  function send(change: FleetUnitStatusChange) {
    setError(null)
    setReasonRejected(false)
    changeStatus.mutate(change, {
      onSuccess: () => {
        toast.success(copy.done)
        onClose()
      },
      onError: (mutationError) => {
        if (isNotFoundError(mutationError)) {
          onNotFound()
          return
        }
        if (problemCodeOf(mutationError) === 'FLT-004') {
          setFieldError('reason', { message: DEACTIVATION_REASON_MESSAGE })
          setReasonRejected(true)
          return
        }
        setError(fleetUnitStatusErrorMessage(mutationError))
      },
    })
  }

  const confirm =
    action === 'deactivate'
      ? handleSubmit((values) => send({ action: 'deactivate', body: toFleetUnitDeactivateRequest(values) }))
      : () => send({ action: 'reactivate' })

  return (
    <ConfirmActionDialog
      title={`${copy.question} ${noun.article} ${noun.name} ${unit.plate}?`}
      confirmLabel={copy.confirm}
      pendingLabel={copy.pending}
      confirmVariant={action === 'deactivate' ? 'danger' : 'success'}
      size="md"
      isPending={changeStatus.isPending}
      error={error}
      onConfirm={() => void confirm()}
      onClose={onClose}
    >
      {action === 'deactivate' ? (
        <>
          <p className="text-sm text-fg-body">
            Deja de ofrecerse para {noun.offeredIn} nuevos. Los {noun.offeredIn} que ya {noun.pronoun} tienen{' '}
            {noun.pronoun} siguen mostrando.
          </p>
          {unit.kind !== 'ESCORT' && unit.activeServices.length > 0 && (
            <ActiveTripsNotice services={unit.activeServices} />
          )}
          <Textarea
            id="flota-baja-motivo"
            label="Motivo de la baja"
            required
            error={errors.reason?.message}
            disabled={changeStatus.isPending}
            sanitize={stripControlChars}
            register={register('reason')}
          />
        </>
      ) : (
        <p className="text-sm text-fg-body">Vuelve a ofrecerse para {noun.offeredIn}.</p>
      )}
    </ConfirmActionDialog>
  )
}

const COPY = {
  deactivate: {
    question: '¿Das de baja',
    confirm: 'Dar de baja',
    pending: 'Dando de baja…',
    done: 'Unidad dada de baja.',
  },
  reactivate: {
    question: '¿Reactivas',
    confirm: 'Reactivar',
    pending: 'Reactivando…',
    done: 'Unidad reactivada.',
  },
} as const

const UNIT_NOUN: Record<FleetUnitKind, { article: string; name: string; pronoun: string; offeredIn: string }> = {
  TRACTOR: { article: 'el', name: 'tracto', pronoun: 'lo', offeredIn: 'viajes y retiros' },
  TRAILER: { article: 'la', name: 'carreta', pronoun: 'la', offeredIn: 'viajes y retiros' },
  ESCORT: { article: 'la', name: 'escolta', pronoun: 'la', offeredIn: 'retiros' },
}

function problemCodeOf(error: unknown): string | null | undefined {
  return isAxiosError(error) ? (error.response?.data as Problem | undefined)?.code : undefined
}

/** Se anuncia al abrir: es lo que la baja arrastra, y el foco va al motivo. */
function ActiveTripsNotice({ services }: { services: FleetUnitActiveService[] }) {
  const one = services.length === 1
  return (
    <Alert variant="warning" role="alert" className="rounded-lg px-4 py-3 text-sm text-warning-fg">
      <p className="flex items-center gap-2 font-medium">
        <TriangleAlert className="h-4 w-4 shrink-0" aria-hidden="true" />
        {one ? 'Está en 1 viaje en curso' : `Está en ${services.length} viajes en curso`}
      </p>
      <ul className="mt-2 space-y-1">
        {services.map((service) => (
          <li key={service.id}>
            {service.code} · {SERVICE_STATUS_PRESENTATION[service.status].label}
          </li>
        ))}
      </ul>
      <p className="mt-2">
        {one ? 'Quedará marcado' : 'Quedarán marcados'} {'"Requiere reasignación"'} en Operaciones.
      </p>
    </Alert>
  )
}
