import { useEffect, useMemo, useRef, useState, type MouseEvent } from 'react'
import { useForm, useWatch, type FieldPath } from 'react-hook-form'
import { zodResolver } from '@hookform/resolvers/zod'
import type { FleetUnitDetailResponse, FleetUnitKind, TrailerFamily } from '../../../api'
import { FLEET_UNIT_KIND_LABEL } from '../../../shared/catalogs/fleetUnit'
import { Alert } from '../../../shared/ui/Alert'
import { Button } from '../../../shared/ui/Button'
import { Card } from '../../../shared/ui/Card'
import { SelectField } from '../../../shared/ui/SelectField'
import { TextField } from '../../../shared/ui/TextField'
import {
  FLEET_UNIT_PLATE_CHANGED_ELSEWHERE,
  firstInFormOrder,
  isUnlistedValidationError,
  readFleetUnitApiError,
  type FleetUnitApiError,
  type FleetUnitField,
} from '../fleetApiErrors'
import { TRAILER_FAMILY_LABEL } from '../fleetUnitLabels'
import { buildFleetUnitSchema, displayPlate, plateChanged, type FleetUnitFormValues } from '../schemas/fleetUnit.schema'

interface FleetUnitFormProps {
  defaultValues: FleetUnitFormValues
  /** En la edición, la unidad guardada: el tipo queda fijo y un cambio de placa pide motivo. */
  editing?: Pick<FleetUnitDetailResponse, 'plate' | 'hasOfficialPlate'>
  save: (values: FleetUnitFormValues) => Promise<FleetUnitDetailResponse>
  errors: Record<string, FleetUnitApiError>
  fallbackMessage: string
  submitLabel: string
  onSaved: (saved: FleetUnitDetailResponse) => void
  onCancel: () => void
  /** Un error que atiende la página; si devuelve true, el formulario no lo muestra. */
  handleOwnError?: (error: unknown) => boolean
}

const KIND_OPTIONS = (Object.keys(FLEET_UNIT_KIND_LABEL) as FleetUnitKind[]).map((kind) => ({
  value: kind,
  label: FLEET_UNIT_KIND_LABEL[kind],
}))

const FAMILY_OPTIONS = (Object.keys(TRAILER_FAMILY_LABEL) as TrailerFamily[]).map((family) => ({
  value: family,
  label: TRAILER_FAMILY_LABEL[family],
}))

export function FleetUnitForm({
  defaultValues,
  editing,
  save,
  errors: apiErrors,
  fallbackMessage,
  submitLabel,
  onSaved,
  onCancel,
  handleOwnError,
}: FleetUnitFormProps) {
  const savedPlate = editing?.plate
  const schema = useMemo(() => buildFleetUnitSchema({ savedPlate }), [savedPlate])
  const { register, control, handleSubmit, setError, setValue, clearErrors, setFocus, formState } =
    useForm<FleetUnitFormValues>({
      resolver: zodResolver(schema),
      defaultValues,
      // Como el resto de los formularios: avisa al salir del campo y después corrige en vivo.
      mode: 'onTouched',
      // El foco lo pone el formulario, en su orden: los campos de la carreta se registran después.
      shouldFocusError: false,
    })
  const { errors, isSubmitting } = formState
  // Guardado, el formulario sigue a la vista hasta que la página cambia: no tiene que aceptar otro envío.
  const [saved, setSaved] = useState(false)
  const locked = isSubmitting || saved
  const [generalError, setGeneralError] = useState<string | null>(null)
  const kind = useWatch({ control, name: 'kind' })
  const isTrailer = kind === 'TRAILER'
  const plateValue = useWatch({ control, name: 'plate' })
  const asksReason = plateChanged(plateValue, savedPlate)

  // Lo que el tipo nuevo no lleva se borra: oculto, no se ve ni se envía. Marca y descripción
  // las llevan los tres y se quedan.
  const measuredKind = useRef(kind)
  useEffect(() => {
    if (measuredKind.current === kind) return
    measuredKind.current = kind
    if (kind === 'TRAILER') {
      setValue('model', '')
      setValue('year', '')
      clearErrors(['model', 'year'])
    } else {
      setValue('trailerFamily', null)
      clearErrors('trailerFamily')
    }
  }, [kind, setValue, clearErrors])

  // Tras un error del servidor, el foco va al primer campo marcado, o al botón de guardar si el
  // error no tiene campo. Recién al terminar el envío: un control deshabilitado no recibe foco.
  const pendingFocus = useRef<FieldPath<FleetUnitFormValues> | 'submit' | null>(null)
  const submitRef = useRef<HTMLButtonElement>(null)
  useEffect(() => {
    if (isSubmitting || !pendingFocus.current) return
    if (pendingFocus.current === 'submit') submitRef.current?.focus()
    else setFocus(pendingFocus.current)
    pendingFocus.current = null
  }, [isSubmitting, setFocus])

  const submitFleetUnit = async (values: FleetUnitFormValues) => {
    setGeneralError(null)
    try {
      const result = await save(values)
      setSaved(true)
      onSaved(result)
    } catch (error) {
      if (handleOwnError?.(error)) return
      const outcome = readFleetUnitApiError(error, apiErrors, fallbackMessage)
      if (outcome.kind === 'general') {
        // Sin placa oficial y sin tocarla, el número solo se pide si otra persona ya le cargó la placa.
        const plateLoadedElsewhere =
          editing !== undefined &&
          !editing.hasOfficialPlate &&
          !plateChanged(values.plate, savedPlate) &&
          isUnlistedValidationError(error)
        setGeneralError(plateLoadedElsewhere ? FLEET_UNIT_PLATE_CHANGED_ELSEWHERE : outcome.message)
        pendingFocus.current = 'submit'
        return
      }
      // Un campo que no está a la vista no mostraría su error: lo dice el aviso general.
      const shown = outcome.fields.filter(({ field }) => isOnScreen(field, values))
      const hidden = outcome.fields.filter(({ field }) => !isOnScreen(field, values))
      for (const { field, message } of shown) setError(field, { type: 'backend', message })
      if (hidden.length > 0) {
        setGeneralError(
          hidden.some(({ field }) => field === 'plateChangeReason')
            ? FLEET_UNIT_PLATE_CHANGED_ELSEWHERE
            : hidden.map(({ message }) => message).join(' '),
        )
      }
      pendingFocus.current = firstInFormOrder(shown.map(({ field }) => field)) ?? 'submit'
    }
  }

  const isOnScreen = (field: FleetUnitField, values: FleetUnitFormValues) => {
    if (field === 'plateChangeReason') return plateChanged(values.plate, savedPlate)
    if (field === 'trailerFamily') return values.kind === 'TRAILER'
    if (field === 'model' || field === 'year') return values.kind !== 'TRAILER'
    return true
  }

  const focusFirstInvalid = (invalid: Partial<Record<FleetUnitField, unknown>>) => {
    const first = firstInFormOrder(Object.keys(invalid) as FleetUnitField[])
    if (first) setFocus(first)
  }

  const plate = register('plate', {
    onBlur: (event: { target: { value: string } }) => setValue('plate', displayPlate(event.target.value)),
  })
  // El botón no se lleva el foco al presionarlo: si el campo que se deja mostrara su error en
  // ese momento, el aviso correría los botones y el clic caería afuera. El teclado no cambia.
  const keepFieldFocus = (event: MouseEvent<HTMLButtonElement>) => event.preventDefault()

  return (
    <form noValidate onSubmit={(event) => handleSubmit(submitFleetUnit, focusFirstInvalid)(event)} aria-busy={locked} className="space-y-6">
      <Card padding="md" className="space-y-4">
        <div className="sm:max-w-xs">
          <SelectField<FleetUnitFormValues>
            id="flota-kind"
            label="Tipo de unidad"
            name="kind"
            control={control}
            options={KIND_OPTIONS}
            error={errors.kind?.message}
            helperText={editing && 'No se cambia.'}
            disabled={locked || editing !== undefined}
            required={!editing}
          />
        </div>
        <div className="sm:max-w-xs">
          <TextField
            id="flota-plate"
            label="Placa"
            helperText={
              editing && !editing.hasOfficialPlate
                ? 'Esta unidad no tiene placa oficial. Cuando llegue, escríbela aquí.'
                : '6 letras o números, sin guion'
            }
            error={errors.plate?.message}
            disabled={locked}
            required
            register={plate}
          />
        </div>
        {asksReason && (
          <TextField
            id="flota-plate-reason"
            label="Motivo del cambio de placa"
            helperText={`Cambias la placa de ${savedPlate} a ${displayPlate(plateValue)}. Este cambio queda registrado.`}
            error={errors.plateChangeReason?.message}
            disabled={locked}
            required
            register={register('plateChangeReason')}
          />
        )}
        {/* Con clave: sin ella, React reusa el campo de un tipo para el del otro y borrar uno borra el otro. */}
        {isTrailer ? (
          <div key="trailer" className="grid grid-cols-1 gap-4 sm:grid-cols-2">
            <SelectField<FleetUnitFormValues>
              id="flota-trailer-family"
              label="Tipo de carreta"
              name="trailerFamily"
              control={control}
              placeholder="Elige el tipo de carreta"
              options={FAMILY_OPTIONS}
              error={errors.trailerFamily?.message}
              disabled={locked}
              required
            />
            <TextField id="flota-brand" label="Marca" error={errors.brand?.message} disabled={locked}
              register={register('brand')} />
          </div>
        ) : (
          <div key="motor" className="grid grid-cols-1 gap-4 sm:grid-cols-3">
            <TextField id="flota-brand" label="Marca" error={errors.brand?.message} disabled={locked}
              register={register('brand')} />
            <TextField id="flota-model" label="Modelo" error={errors.model?.message} disabled={locked}
              register={register('model')} />
            <TextField id="flota-year" label="Año" error={errors.year?.message} disabled={locked}
              register={register('year')} />
          </div>
        )}
        <TextField
          id="flota-detail"
          label="Descripción"
          helperText={isTrailer ? 'Opcional: la configuración de la carreta' : 'Opcional: lo que distingue a la unidad'}
          error={errors.detail?.message}
          disabled={locked}
          register={register('detail')}
        />
      </Card>
      {generalError && (
        <Alert as="p" bordered={false} role="alert" className="rounded-lg px-4 py-2.5 text-sm text-danger-fg">
          {generalError}
        </Alert>
      )}
      <div className="flex items-center justify-end gap-3">
        <Button type="button" variant="secondary" onMouseDown={keepFieldFocus} onClick={onCancel} disabled={locked}>
          Cancelar
        </Button>
        <Button ref={submitRef} type="submit" onMouseDown={keepFieldFocus} disabled={locked}>
          {locked ? 'Guardando…' : submitLabel}
        </Button>
      </div>
    </form>
  )
}
