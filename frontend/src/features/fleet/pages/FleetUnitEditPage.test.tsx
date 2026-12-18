import { afterEach, describe, expect, it, vi } from 'vitest'
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { createMemoryRouter, RouterProvider } from 'react-router-dom'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { delay, http } from 'msw'
import { toast } from 'sonner'
import { axe } from 'vitest-axe'
import type { FleetUnitDetailResponse } from '../../../api'
import { FleetUnitEditPage } from './FleetUnitEditPage'
import { FleetUnitEditForm } from '../components/FleetUnitEditForm'
import { FLEET_BASE, fleetUnitDetailPath, fleetUnitEditPath } from '../../../shared/paths'
import { sharedCatalogKeys } from '../../../shared/catalogs/queryKeys'
import { server } from '../../../test/mocks/server'
import {
  fakeFleetUnitDetail,
  fakeFleetUnitDetailOfKind,
  fleetUnitDetailError,
  fleetUnitDetailForbidden,
  fleetUnitDetailNotFound,
  fleetUnitDetailOk,
  updateFleetUnitCapture,
  updateFleetUnitNetworkError,
  updateFleetUnitProblem,
  type FleetUnitDetailSink,
  type FleetUnitUpdateSink,
} from '../../../test/mocks/handlers/fleet'
import { operationsKeys } from '../../operations/queryKeys'
import { warehouseKeys } from '../../warehouse/queryKeys'
import { fleetKeys } from '../queryKeys'

vi.mock('sonner', () => ({
  toast: { success: vi.fn(), error: vi.fn() },
}))

const API = 'http://localhost:8080/api/v1'
const TRACTO = fakeFleetUnitDetail()
const CARRETA = fakeFleetUnitDetailOfKind('TRAILER')
const ESCOLTA = fakeFleetUnitDetailOfKind('ESCORT')
/** Una carreta sin placa oficial: su código no tiene números. */
const SIN_PLACA = fakeFleetUnitDetail({ ...CARRETA, plate: 'ZQAAAA', hasOfficialPlate: false })
const REPORTE = warehouseKeys.report({ cut: 'BY_UNIT', dateFrom: '2026-11-01', dateTo: '2026-11-30' })
const MOTIVO = 'Escribe el motivo del cambio de placa (al menos 3 caracteres).'
const PISTA_SIN_PLACA = 'Esta unidad no tiene placa oficial. Cuando llegue, escríbela aquí.'

function newQueryClient() {
  return new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } })
}

/** Cachés sembradas: las que la edición tiene que invalidar y otras que no. */
function sembrar(queryClient: QueryClient) {
  queryClient.setQueryData(fleetKeys.list({ isActive: true }), [])
  queryClient.setQueryData(fleetKeys.detail('ESCORT', 3), ESCOLTA)
  queryClient.setQueryData(sharedCatalogKeys.fleetUnits({ isActive: true }), [])
  queryClient.setQueryData(operationsKeys.serviceList({ page: 0 }), [])
  queryClient.setQueryData(operationsKeys.serviceDetail(9), {})
  queryClient.setQueryData(operationsKeys.serviceStats(), {})
  queryClient.setQueryData(warehouseKeys.withdrawalList({ page: 0 }), [])
  queryClient.setQueryData(warehouseKeys.withdrawalDetail(4), {})
  queryClient.setQueryData(warehouseKeys.kardex(8, { page: 0 }), [])
  queryClient.setQueryData(REPORTE, [])
  queryClient.setQueryData([...warehouseKeys.all, 'stock'], [])
}

function renderPage(unit: FleetUnitDetailResponse = TRACTO, { detalle }: { detalle?: FleetUnitDetailSink } = {}) {
  server.use(fleetUnitDetailOk(unit, detalle))
  const queryClient = newQueryClient()
  sembrar(queryClient)
  const entrada = fleetUnitEditPath(unit.kind, unit.id)
  const router = createMemoryRouter(
    [
      { path: `${FLEET_BASE}/:tipo/:id/editar`, element: <FleetUnitEditPage /> },
      { path: `${FLEET_BASE}/:tipo/:id`, element: <p>Ficha de la unidad</p> },
      { path: FLEET_BASE, element: <p>Lista de la flota</p> },
    ],
    { initialEntries: [entrada] },
  )
  const vista = render(
    <QueryClientProvider client={queryClient}>
      <RouterProvider router={router} />
    </QueryClientProvider>,
  )
  return { router, queryClient, container: vista.container }
}

async function abrir(unit: FleetUnitDetailResponse = TRACTO, opciones: Parameters<typeof renderPage>[1] = {}) {
  const vista = renderPage(unit, opciones)
  await screen.findByRole('button', { name: 'Guardar cambios' })
  return vista
}

const invalidada = (queryClient: QueryClient, key: readonly unknown[]) =>
  queryClient.getQueryState(key)?.isInvalidated

const texto = (name: string) => screen.getByRole('textbox', { name })
const lista = (name: string) => screen.getByRole('combobox', { name })
const consultaTexto = (name: string) => screen.queryByRole('textbox', { name })
const guardar = () => screen.getByRole('button', { name: 'Guardar cambios' })

function capturar(response?: FleetUnitDetailResponse, ms = 0): FleetUnitUpdateSink {
  const sink: FleetUnitUpdateSink = {}
  server.use(updateFleetUnitCapture(sink, response, ms))
  return sink
}

const cuerpos = (sink: FleetUnitUpdateSink) => (sink.calls ?? []).map((call) => call.body)

async function cambiarPlaca(user: ReturnType<typeof userEvent.setup>, placa: string) {
  await user.clear(texto('Placa'))
  await user.type(texto('Placa'), placa)
}

afterEach(() => {
  vi.mocked(toast.error).mockClear()
  vi.mocked(toast.success).mockClear()
})

describe('FleetUnitEditPage', () => {
  describe('apertura', () => {
    it('el título dice qué unidad se edita y la vuelta lleva a su ficha', async () => {
      await abrir(CARRETA)
      expect(screen.getByRole('heading', { level: 1, name: 'Editar Carreta ZC2345' })).toBeInTheDocument()
      expect(screen.getByRole('link', { name: 'Volver a la ficha' })).toHaveAttribute(
        'href',
        fleetUnitDetailPath('TRAILER', CARRETA.id),
      )
    })

    it('pide la unidad por el tipo y el id de la URL', async () => {
      const detalle: FleetUnitDetailSink = {}
      await abrir(ESCOLTA, { detalle })
      expect(detalle.calls).toEqual([{ kind: 'ESCORT', id: String(ESCOLTA.id) }])
    })

    it('un tracto abre con lo guardado', async () => {
      await abrir()
      expect(texto('Placa')).toHaveValue('ZT1234')
      expect(texto('Marca')).toHaveValue('Volvo')
      expect(texto('Modelo')).toHaveValue('FH')
      expect(texto('Año')).toHaveValue('2019')
      expect(texto('Descripción')).toHaveValue('brazo grúa')
      expect(screen.queryByRole('combobox', { name: 'Tipo de carreta' })).not.toBeInTheDocument()
    })

    it('una carreta abre con su tipo de carreta, la marca y la descripción; sin modelo ni año', async () => {
      await abrir(CARRETA)
      expect(lista('Tipo de carreta')).toHaveDisplayValue('Camacuna')
      expect(texto('Marca')).toHaveValue('Randon')
      expect(texto('Descripción')).toHaveValue('c/ motor 45')
      expect(texto('Descripción')).toHaveAccessibleDescription('Opcional: la configuración de la carreta')
      expect(consultaTexto('Modelo')).not.toBeInTheDocument()
      expect(consultaTexto('Año')).not.toBeInTheDocument()
    })

    it('lo que no tiene abre vacío', async () => {
      await abrir(fakeFleetUnitDetail({ brand: null, model: null, year: null, detail: null }))
      for (const nombre of ['Marca', 'Modelo', 'Año', 'Descripción']) expect(texto(nombre)).toHaveValue('')
    })

    it.each([
      [TRACTO, 'Tracto'],
      [CARRETA, 'Carreta'],
      [ESCOLTA, 'Escolta'],
    ] as const)('el tipo se muestra y no se cambia: %s', async (unidad, tipo) => {
      await abrir(unidad)
      expect(lista('Tipo de unidad')).toHaveDisplayValue(tipo)
      expect(lista('Tipo de unidad')).toBeDisabled()
      expect(lista('Tipo de unidad')).toHaveAccessibleDescription('No se cambia.')
      expect(lista('Tipo de unidad')).not.toHaveAttribute('aria-required')
    })

    it('sin cambiar la placa no hay motivo, y la placa dice su forma', async () => {
      await abrir()
      expect(consultaTexto('Motivo del cambio de placa')).not.toBeInTheDocument()
      expect(texto('Placa')).toHaveAccessibleDescription('6 letras o números, sin guion')
      expect(texto('Placa')).toHaveAttribute('aria-required', 'true')
    })

    it('una unidad de baja se edita y lo dice al lado del título', async () => {
      await abrir(fakeFleetUnitDetail({ isActive: false }))
      const fila = screen.getByRole('heading', { level: 1 }).parentElement as HTMLElement
      expect(within(fila).getByText('De baja')).toBeInTheDocument()
      expect(guardar()).toBeEnabled()
    })

    it('una activa no lleva insignia de estado', async () => {
      await abrir()
      const fila = screen.getByRole('heading', { level: 1 }).parentElement as HTMLElement
      expect(fila.children).toHaveLength(1)
    })
  })

  describe('el motivo del cambio de placa', () => {
    it('aparece solo mientras la placa normalizada difiere de la guardada', async () => {
      const user = userEvent.setup()
      await abrir()
      await cambiarPlaca(user, 'zt-1234')
      expect(consultaTexto('Motivo del cambio de placa')).not.toBeInTheDocument()

      await cambiarPlaca(user, 'zt-1235')
      expect(texto('Motivo del cambio de placa')).toHaveAccessibleDescription(
        'Cambias la placa de ZT1234 a ZT1235. Este cambio queda registrado.',
      )
      expect(texto('Motivo del cambio de placa')).toHaveAttribute('aria-required', 'true')

      await cambiarPlaca(user, 'ZT 1234')
      expect(consultaTexto('Motivo del cambio de placa')).not.toBeInTheDocument()
    })

    it.each([[''], ['  ab  ']])('con la placa cambiada, el motivo "%s" no se envía', async (motivo) => {
      const user = userEvent.setup()
      const envios = capturar()
      await abrir()
      await cambiarPlaca(user, 'ZT1235')
      if (motivo) await user.type(texto('Motivo del cambio de placa'), motivo)
      await user.click(guardar())

      await waitFor(() =>
        expect(texto('Motivo del cambio de placa')).toHaveAccessibleDescription(
          `Cambias la placa de ZT1234 a ZT1235. Este cambio queda registrado. ${MOTIVO}`,
        ),
      )
      expect(texto('Motivo del cambio de placa')).toHaveFocus()
      expect(cuerpos(envios)).toEqual([])
    })

    it('los invisibles de los bordes no cuentan para el mínimo', async () => {
      const user = userEvent.setup()
      const envios = capturar()
      await abrir()
      await cambiarPlaca(user, 'ZT1235')
      await user.click(texto('Motivo del cambio de placa'))
      await user.paste('\u3000ab\u200b')
      await user.click(guardar())
      await waitFor(() => expect(texto('Motivo del cambio de placa')).toHaveAttribute('aria-invalid', 'true'))
      expect(cuerpos(envios)).toEqual([])
    })

    it('con tres caracteres viaja recortado, junto a la placa como se escribió', async () => {
      const user = userEvent.setup()
      const envios = capturar()
      await abrir()
      await cambiarPlaca(user, 'ZT1235')
      await user.click(texto('Motivo del cambio de placa'))
      await user.paste('\u3000 abc \u200b')
      // Se envía con Enter desde la placa: al salir del campo se mostraría normalizada.
      await cambiarPlaca(user, 'zt-1235{Enter}')
      await waitFor(() =>
        expect(cuerpos(envios)).toEqual([
          { plate: 'zt-1235', plateChangeReason: 'abc', brand: 'Volvo', model: 'FH', year: 2019, detail: 'brazo grúa' },
        ]),
      )
    })

    it('el de 201 caracteres no se envía; el de 200, sí', async () => {
      const user = userEvent.setup()
      const envios = capturar()
      await abrir()
      await cambiarPlaca(user, 'ZT1235')
      await user.click(texto('Motivo del cambio de placa'))
      await user.paste('m'.repeat(201))
      await user.click(guardar())
      await waitFor(() =>
        expect(texto('Motivo del cambio de placa')).toHaveAccessibleDescription(
          'Cambias la placa de ZT1234 a ZT1235. Este cambio queda registrado. Escribe hasta 200 caracteres.',
        ),
      )
      expect(cuerpos(envios)).toEqual([])

      await user.type(texto('Motivo del cambio de placa'), '{Backspace}')
      await user.click(guardar())
      await waitFor(() => expect(cuerpos(envios).map((body) => body.plateChangeReason)).toEqual(['m'.repeat(200)]))
    })

    it('sin cambio de placa el motivo no viaja, aunque se haya escrito', async () => {
      const user = userEvent.setup()
      const envios = capturar()
      await abrir()
      await cambiarPlaca(user, 'ZT1235')
      await user.click(texto('Motivo del cambio de placa'))
      await user.paste('m'.repeat(201))
      await cambiarPlaca(user, 'ZT1234')
      await user.click(guardar())
      await waitFor(() =>
        expect(cuerpos(envios)).toEqual([
          { plate: 'ZT1234', brand: 'Volvo', model: 'FH', year: 2019, detail: 'brazo grúa' },
        ]),
      )
    })

    it('el motivo va después de la placa y antes de los demás datos', async () => {
      const user = userEvent.setup()
      await abrir()
      await cambiarPlaca(user, 'ZT1235')
      const motivo = texto('Motivo del cambio de placa')
      expect(texto('Placa').compareDocumentPosition(motivo) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy()
      expect(motivo.compareDocumentPosition(texto('Marca')) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy()
    })

    it('con la placa y el año mal, el foco va a la placa; con el motivo y el año, al motivo', async () => {
      const user = userEvent.setup()
      await abrir()
      await user.clear(texto('Año'))
      await user.type(texto('Año'), '1800')
      await cambiarPlaca(user, 'ZT12')
      await user.click(guardar())
      await waitFor(() => expect(texto('Placa')).toHaveFocus())

      await cambiarPlaca(user, 'ZT1235')
      await user.click(guardar())
      await waitFor(() => expect(texto('Motivo del cambio de placa')).toHaveFocus())
    })
  })

  describe('la unidad sin placa oficial', () => {
    it('abre con su código, la insignia y la pista asociada al campo', async () => {
      await abrir(SIN_PLACA)
      const titulo = screen.getByRole('heading', { level: 1, name: 'Editar Carreta ZQAAAA' })
      expect(within(titulo.parentElement as HTMLElement).getByText('Sin placa oficial')).toBeInTheDocument()
      expect(texto('Placa')).toHaveValue('ZQAAAA')
      expect(texto('Placa')).toHaveAccessibleDescription(PISTA_SIN_PLACA)
    })

    it('sin tocar la placa se guarda lo demás: viaja su código, sin motivo y sin pedir número', async () => {
      const user = userEvent.setup()
      const envios = capturar()
      await abrir(SIN_PLACA)
      await user.clear(texto('Marca'))
      await user.type(texto('Marca'), 'Facchini')
      await user.click(guardar())
      await waitFor(() =>
        expect(cuerpos(envios)).toEqual([
          { plate: 'ZQAAAA', trailerFamily: 'CAMACUNA', brand: 'Facchini', detail: 'c/ motor 45' },
        ]),
      )
    })

    it('su código en minúsculas o con guion sigue siendo el mismo: ni motivo ni número', async () => {
      const user = userEvent.setup()
      const envios = capturar()
      await abrir(SIN_PLACA)
      await cambiarPlaca(user, 'zq-aaaa')
      expect(consultaTexto('Motivo del cambio de placa')).not.toBeInTheDocument()
      await user.click(guardar())
      await waitFor(() => expect(cuerpos(envios).map((body) => body.plate)).toEqual(['zq-aaaa']))
    })

    it('otro código sin números no se envía', async () => {
      const user = userEvent.setup()
      const envios = capturar()
      await abrir(SIN_PLACA)
      await cambiarPlaca(user, 'ZQBBBB')
      await user.type(texto('Motivo del cambio de placa'), 'Cambio de código')
      await user.click(guardar())
      await waitFor(() =>
        expect(texto('Placa')).toHaveAccessibleDescription(`${PISTA_SIN_PLACA} La placa lleva al menos un número.`),
      )
      expect(cuerpos(envios)).toEqual([])
    })

    it('cargarle la placa pide motivo y viaja con él', async () => {
      const user = userEvent.setup()
      const envios = capturar()
      await abrir(SIN_PLACA)
      await cambiarPlaca(user, 'ZC1234')
      expect(texto('Motivo del cambio de placa')).toHaveAccessibleDescription(
        'Cambias la placa de ZQAAAA a ZC1234. Este cambio queda registrado.',
      )
      await user.type(texto('Motivo del cambio de placa'), 'Llegó la placa del trámite')
      await user.click(guardar())
      await waitFor(() =>
        expect(cuerpos(envios)).toEqual([
          {
            plate: 'ZC1234',
            plateChangeReason: 'Llegó la placa del trámite',
            trailerFamily: 'CAMACUNA',
            brand: 'Randon',
            detail: 'c/ motor 45',
          },
        ]),
      )
    })

    it('una unidad con placa oficial que pasa a seis letras también pide el número', async () => {
      const user = userEvent.setup()
      const envios = capturar()
      await abrir()
      await cambiarPlaca(user, 'ZTAAAA')
      await user.type(texto('Motivo del cambio de placa'), 'Cambio')
      await user.click(guardar())
      await waitFor(() =>
        expect(texto('Placa')).toHaveAccessibleDescription('6 letras o números, sin guion La placa lleva al menos un número.'),
      )
      expect(cuerpos(envios)).toEqual([])
    })
  })

  describe('lo que viaja', () => {
    it('a la URL del tipo y el id, sin el tipo en el cuerpo', async () => {
      const user = userEvent.setup()
      const envios = capturar()
      await abrir(ESCOLTA)
      await user.click(guardar())
      await waitFor(() =>
        expect(envios.calls).toEqual([
          {
            kind: 'ESCORT',
            id: String(ESCOLTA.id),
            body: { plate: 'ZE9876', brand: 'Toyota', model: 'Hilux', year: 2021, detail: 'baliza nueva' },
          },
        ]),
      )
    })

    it('una carreta manda su tipo, la marca y la descripción; ni modelo ni año', async () => {
      const user = userEvent.setup()
      const envios = capturar()
      await abrir(CARRETA)
      await user.selectOptions(lista('Tipo de carreta'), 'Modular')
      await user.click(guardar())
      await waitFor(() =>
        expect(cuerpos(envios)).toEqual([
          { plate: 'ZC2345', trailerFamily: 'MODULAR', brand: 'Randon', detail: 'c/ motor 45' },
        ]),
      )
    })

    it('lo que se borra no viaja: el servidor lo deja vacío', async () => {
      const user = userEvent.setup()
      const envios = capturar()
      await abrir()
      for (const nombre of ['Marca', 'Modelo', 'Año', 'Descripción']) await user.clear(texto(nombre))
      await user.type(texto('Descripción'), '   ')
      await user.click(guardar())
      await waitFor(() => expect(cuerpos(envios)).toEqual([{ plate: 'ZT1234' }]))
    })

    it('los topes del alta valen igual', async () => {
      const user = userEvent.setup()
      const envios = capturar()
      await abrir()
      await user.clear(texto('Descripción'))
      await user.click(texto('Descripción'))
      await user.paste('d'.repeat(101))
      await user.click(guardar())
      await waitFor(() =>
        expect(texto('Descripción')).toHaveAccessibleDescription(
          'Opcional: lo que distingue a la unidad Escribe hasta 100 caracteres.',
        ),
      )
      expect(cuerpos(envios)).toEqual([])
    })
  })

  describe('al guardar', () => {
    it('vuelve a la ficha, por el tipo y el id de la respuesta, y lo avisa', async () => {
      const user = userEvent.setup()
      capturar(fakeFleetUnitDetail({ ...CARRETA, brand: 'Facchini' }))
      const { router } = await abrir(CARRETA)
      await user.click(guardar())
      await waitFor(() => expect(router.state.location.pathname).toBe(fleetUnitDetailPath('TRAILER', CARRETA.id)))
      expect(toast.success).toHaveBeenCalledWith('Cambios guardados.')
      expect(toast.success).toHaveBeenCalledTimes(1)
    })

    it('sin cambio de placa invalida la lista, las fichas y los combos, siembra la ficha y no toca viajes ni almacén', async () => {
      const user = userEvent.setup()
      const guardada = fakeFleetUnitDetail({ brand: 'Scania' })
      capturar(guardada)
      const { queryClient, router } = await abrir()
      await user.click(guardar())
      await waitFor(() => expect(router.state.location.pathname).toBe(fleetUnitDetailPath('TRACTOR', TRACTO.id)))

      expect(invalidada(queryClient, fleetKeys.list({ isActive: true }))).toBe(true)
      expect(invalidada(queryClient, fleetKeys.detail('ESCORT', 3))).toBe(true)
      expect(invalidada(queryClient, sharedCatalogKeys.fleetUnits({ isActive: true }))).toBe(true)
      expect(invalidada(queryClient, operationsKeys.serviceList({ page: 0 }))).toBe(false)
      expect(invalidada(queryClient, operationsKeys.serviceDetail(9))).toBe(false)
      expect(invalidada(queryClient, warehouseKeys.withdrawalList({ page: 0 }))).toBe(false)
      expect(invalidada(queryClient, warehouseKeys.withdrawalDetail(4))).toBe(false)
      expect(invalidada(queryClient, warehouseKeys.kardex(8, { page: 0 }))).toBe(false)
      expect(invalidada(queryClient, REPORTE)).toBe(false)
      expect(queryClient.getQueryData(fleetKeys.detail('TRACTOR', TRACTO.id))).toEqual(guardada)
    })

    it('con cambio de placa también invalida los viajes, los retiros, el kardex y los reportes', async () => {
      const user = userEvent.setup()
      const guardada = fakeFleetUnitDetail({ plate: 'ZT1235' })
      capturar(guardada)
      const { queryClient, router } = await abrir()
      await cambiarPlaca(user, 'ZT1235')
      await user.type(texto('Motivo del cambio de placa'), 'Placa duplicada')
      await user.click(guardar())
      await waitFor(() => expect(router.state.location.pathname).toBe(fleetUnitDetailPath('TRACTOR', TRACTO.id)))

      expect(invalidada(queryClient, fleetKeys.list({ isActive: true }))).toBe(true)
      expect(invalidada(queryClient, fleetKeys.detail('ESCORT', 3))).toBe(true)
      expect(invalidada(queryClient, sharedCatalogKeys.fleetUnits({ isActive: true }))).toBe(true)
      expect(invalidada(queryClient, operationsKeys.serviceList({ page: 0 }))).toBe(true)
      expect(invalidada(queryClient, operationsKeys.serviceDetail(9))).toBe(true)
      expect(invalidada(queryClient, warehouseKeys.withdrawalList({ page: 0 }))).toBe(true)
      expect(invalidada(queryClient, warehouseKeys.withdrawalDetail(4))).toBe(true)
      expect(invalidada(queryClient, warehouseKeys.kardex(8, { page: 0 }))).toBe(true)
      expect(invalidada(queryClient, REPORTE)).toBe(true)
      // Ni las cuentas de viajes ni el stock muestran placas.
      expect(invalidada(queryClient, operationsKeys.serviceStats())).toBe(false)
      expect(invalidada(queryClient, [...warehouseKeys.all, 'stock'])).toBe(false)
      expect(queryClient.getQueryData(fleetKeys.detail('TRACTOR', TRACTO.id))).toEqual(guardada)
    })

    it('una edición fallida no invalida nada', async () => {
      const user = userEvent.setup()
      server.use(updateFleetUnitProblem('FLT-002', 409, 'detail del servidor'))
      const { queryClient } = await abrir()
      await user.click(guardar())
      await screen.findByText('Ya existe una unidad con esa placa. Puede estar en otro tipo o dada de baja.')

      expect(invalidada(queryClient, fleetKeys.list({ isActive: true }))).toBe(false)
      expect(invalidada(queryClient, fleetKeys.detail('ESCORT', 3))).toBe(false)
      expect(invalidada(queryClient, sharedCatalogKeys.fleetUnits({ isActive: true }))).toBe(false)
      expect(toast.success).not.toHaveBeenCalled()
    })

    it('se deshabilita mientras envía y no duplica la edición', async () => {
      const user = userEvent.setup()
      const envios = capturar(undefined, 150)
      const { router } = await abrir()
      await user.click(guardar())

      expect(await screen.findByRole('button', { name: 'Guardando…' })).toBeDisabled()
      expect(screen.getByRole('button', { name: 'Guardando…' }).closest('form')).toHaveAttribute('aria-busy', 'true')
      expect(texto('Placa')).toBeDisabled()
      expect(texto('Marca')).toBeDisabled()
      expect(screen.getByRole('button', { name: 'Cancelar' })).toBeDisabled()
      expect(screen.queryByRole('link', { name: 'Volver a la ficha' })).not.toBeInTheDocument()
      await user.click(screen.getByRole('button', { name: 'Guardando…' }))
      await waitFor(() => expect(router.state.location.pathname).toBe(fleetUnitDetailPath('TRACTOR', TRACTO.id)))
      expect(envios.calls).toHaveLength(1)
    })

    it('guardada, el formulario sigue bloqueado hasta que la página cambia y no acepta otro envío', async () => {
      const user = userEvent.setup()
      const envios = capturar()
      const onSaved = vi.fn()
      render(
        <QueryClientProvider client={newQueryClient()}>
          <FleetUnitEditForm unit={TRACTO} onSaved={onSaved} onCancel={() => {}} handleOwnError={() => false} />
        </QueryClientProvider>,
      )
      await user.click(guardar())
      await waitFor(() => expect(onSaved).toHaveBeenCalledTimes(1))

      const boton = screen.getByRole('button', { name: 'Guardando…' })
      expect(boton).toBeDisabled()
      expect(texto('Placa')).toBeDisabled()
      await user.click(boton)
      expect(envios.calls).toHaveLength(1)
      expect(onSaved).toHaveBeenCalledTimes(1)
    })

    it('el refresco al guardar no cambia la placa contra la que se compara', async () => {
      const user = userEvent.setup()
      const envios = capturar(fakeFleetUnitDetail({ plate: 'ZT1235' }))
      const onSaved = vi.fn()
      const queryClient = newQueryClient()
      sembrar(queryClient)
      const { rerender } = render(
        <QueryClientProvider client={queryClient}>
          <FleetUnitEditForm unit={TRACTO} onSaved={onSaved} onCancel={() => {}} handleOwnError={() => false} />
        </QueryClientProvider>,
      )
      await cambiarPlaca(user, 'ZT1235')
      // Otra versión de la unidad llega mientras se edita: el formulario sigue contra la que abrió.
      rerender(
        <QueryClientProvider client={queryClient}>
          <FleetUnitEditForm
            unit={fakeFleetUnitDetail({ plate: 'ZT1235' })}
            onSaved={onSaved}
            onCancel={() => {}}
            handleOwnError={() => false}
          />
        </QueryClientProvider>,
      )
      expect(texto('Motivo del cambio de placa')).toHaveAccessibleDescription(
        'Cambias la placa de ZT1234 a ZT1235. Este cambio queda registrado.',
      )
      await user.type(texto('Motivo del cambio de placa'), 'Placa duplicada')
      await user.click(guardar())
      await waitFor(() => expect(cuerpos(envios).map((body) => body.plateChangeReason)).toEqual(['Placa duplicada']))
      // El cambio de placa se mide contra la abierta: la refrescada ya trae la nueva.
      await waitFor(() => expect(onSaved).toHaveBeenCalledTimes(1))
      expect(invalidada(queryClient, operationsKeys.serviceList({ page: 0 }))).toBe(true)
    })

    it('cancelar vuelve a la ficha sin enviar', async () => {
      const user = userEvent.setup()
      const envios = capturar()
      const { router } = await abrir(CARRETA)
      await user.type(texto('Marca'), 'x')
      await user.click(screen.getByRole('button', { name: 'Cancelar' }))
      expect(router.state.location.pathname).toBe(fleetUnitDetailPath('TRAILER', CARRETA.id))
      expect(envios.calls).toEqual([])
    })
  })

  describe('errores del servidor', () => {
    it('FLT-001: avisa que la unidad no existe y vuelve a la lista, sin aviso en el formulario', async () => {
      const user = userEvent.setup()
      server.use(updateFleetUnitProblem('FLT-001', 404, 'detail del servidor'))
      const { router } = await abrir()
      await user.click(guardar())
      await waitFor(() => expect(router.state.location.pathname).toBe(FLEET_BASE))
      expect(toast.error).toHaveBeenCalledWith('Esta unidad no existe.')
      expect(toast.success).not.toHaveBeenCalled()
      // Reemplaza la edición: volver atrás no la abre de nuevo.
      expect(router.state.historyAction).toBe('REPLACE')
    })

    it('FLT-003 va en el motivo con el texto propio', async () => {
      const user = userEvent.setup()
      server.use(updateFleetUnitProblem('FLT-003', 400, 'detail del servidor'))
      await abrir()
      await cambiarPlaca(user, 'ZT1235')
      await user.type(texto('Motivo del cambio de placa'), 'abc')
      await user.click(guardar())
      await waitFor(() =>
        expect(texto('Motivo del cambio de placa')).toHaveAccessibleDescription(
          `Cambias la placa de ZT1234 a ZT1235. Este cambio queda registrado. ${MOTIVO}`,
        ),
      )
      expect(texto('Motivo del cambio de placa')).toHaveFocus()
      expect(screen.queryByText('detail del servidor')).not.toBeInTheDocument()
    })

    it('FLT-003 sin cambiar la placa aquí: otra persona la cambió, y lo dice el aviso general', async () => {
      const user = userEvent.setup()
      server.use(updateFleetUnitProblem('FLT-003', 400, 'detail del servidor'))
      await abrir()
      await user.type(texto('Marca'), ' FMX{Enter}')
      expect(await screen.findByRole('alert')).toHaveTextContent(
        'La placa de esta unidad cambió mientras la editabas. Vuelve a abrirla para ver la actual.',
      )
      await waitFor(() => expect(guardar()).toHaveFocus())
      expect(consultaTexto('Motivo del cambio de placa')).not.toBeInTheDocument()
    })

    it('un error de un campo que el tipo no muestra va al aviso general, no se pierde', async () => {
      const user = userEvent.setup()
      server.use(
        updateFleetUnitProblem('COM-001', 400, 'Datos invalidos', undefined, [
          { field: 'model', message: 'Una carreta no lleva modelo' },
          { field: 'brand', message: 'Marca rara' },
        ]),
      )
      await abrir(CARRETA)
      await user.click(guardar())
      expect(await screen.findByText('Una carreta no lleva modelo')).toBeInTheDocument()
      expect(screen.getByText('Una carreta no lleva modelo').closest('[role="alert"]')).not.toBeNull()
      expect(texto('Marca')).toHaveAccessibleDescription('Marca rara')
      await waitFor(() => expect(texto('Marca')).toHaveFocus())
    })

    it('sin placa oficial, sin tocarla: el pedido del número viene de una placa que otra persona cargó', async () => {
      const user = userEvent.setup()
      server.use(updateFleetUnitProblem('COM-001', 400, 'La placa tiene que llevar al menos un número'))
      await abrir(SIN_PLACA)
      await user.type(texto('Marca'), ' FMX{Enter}')
      expect(await screen.findByRole('alert')).toHaveTextContent(
        'La placa de esta unidad cambió mientras la editabas. Vuelve a abrirla para ver la actual.',
      )
      expect(texto('Placa')).toHaveAttribute('aria-invalid', 'false')
    })

    it('sin placa oficial, sin tocarla: otro error general dice el suyo, no el de la placa', async () => {
      const user = userEvent.setup()
      server.use(updateFleetUnitProblem('FLT-007', 409, 'detail del servidor'))
      await abrir(SIN_PLACA)
      await user.type(texto('Marca'), ' FMX{Enter}')
      expect(await screen.findByRole('alert')).toHaveTextContent('Otra persona está modificando esta unidad. Intenta de nuevo.')
    })

    it('sin placa oficial, con la placa cargada aquí: un COM-001 sin lista de campos muestra el detail del servidor', async () => {
      const user = userEvent.setup()
      server.use(updateFleetUnitProblem('COM-001', 400, 'Datos invalidos'))
      await abrir(SIN_PLACA)
      await cambiarPlaca(user, 'ZC1234')
      await user.type(texto('Motivo del cambio de placa'), 'Llegó la placa del trámite{Enter}')
      expect(await screen.findByRole('alert')).toHaveTextContent('Datos invalidos')
    })

    it('un COM-001 sin lista de campos en una unidad con placa oficial muestra el detail del servidor', async () => {
      const user = userEvent.setup()
      server.use(updateFleetUnitProblem('COM-001', 400, 'Datos invalidos'))
      await abrir()
      await user.type(texto('Marca'), ' FMX{Enter}')
      expect(await screen.findByRole('alert')).toHaveTextContent('Datos invalidos')
    })

    it('FLT-002 va en la placa con el texto propio', async () => {
      const user = userEvent.setup()
      server.use(updateFleetUnitProblem('FLT-002', 409, 'detail del servidor'))
      await abrir()
      await cambiarPlaca(user, 'ZT1235')
      await user.type(texto('Motivo del cambio de placa'), 'abc')
      await user.click(guardar())
      await waitFor(() =>
        expect(texto('Placa')).toHaveAccessibleDescription(
          '6 letras o números, sin guion Ya existe una unidad con esa placa. Puede estar en otro tipo o dada de baja.',
        ),
      )
      expect(texto('Placa')).toHaveFocus()
    })

    it('FLT-005 va en el tipo de carreta', async () => {
      const user = userEvent.setup()
      server.use(updateFleetUnitProblem('FLT-005', 400, 'detail del servidor'))
      await abrir(CARRETA)
      await user.click(guardar())
      await waitFor(() =>
        expect(lista('Tipo de carreta')).toHaveAccessibleDescription('Elige un tipo de carreta de la lista.'),
      )
      expect(lista('Tipo de carreta')).toHaveFocus()
    })

    it.each([
      ['FLT-007', 409, 'Otra persona está modificando esta unidad. Intenta de nuevo.'],
      ['COM-003', 403, 'No tienes permiso para modificar la flota.'],
    ] as const)('%s va en el aviso general con el texto propio y el foco vuelve a Guardar', async (code, status, aviso) => {
      const user = userEvent.setup()
      server.use(updateFleetUnitProblem(code, status, 'detail del servidor'))
      const { router } = await abrir()
      // Se envía con Enter desde un campo: el clic dejaría el foco en el botón de antemano.
      await user.type(texto('Marca'), '{Enter}')
      expect(await screen.findByRole('alert')).toHaveTextContent(aviso)
      await waitFor(() => expect(guardar()).toHaveFocus())
      expect(screen.queryByText('detail del servidor')).not.toBeInTheDocument()
      expect(router.state.location.pathname).toBe(fleetUnitEditPath('TRACTOR', TRACTO.id))
    })

    it('un COM-001 con lista pone el motivo antes que la marca al llevar el foco', async () => {
      const user = userEvent.setup()
      server.use(
        updateFleetUnitProblem('COM-001', 400, 'Datos invalidos', undefined, [
          { field: 'brand', message: 'Marca rara' },
          { field: 'plateChangeReason', message: 'Motivo raro' },
        ]),
      )
      await abrir()
      await cambiarPlaca(user, 'ZT1235')
      await user.type(texto('Motivo del cambio de placa'), 'abc')
      await user.click(guardar())
      await waitFor(() => expect(texto('Marca')).toHaveAccessibleDescription('Marca rara'))
      expect(texto('Motivo del cambio de placa')).toHaveAccessibleDescription(
        'Cambias la placa de ZT1234 a ZT1235. Este cambio queda registrado. Motivo raro',
      )
      await waitFor(() => expect(texto('Motivo del cambio de placa')).toHaveFocus())
    })

    it('una caída de red se avisa con el texto de la edición y el formulario queda como estaba', async () => {
      const user = userEvent.setup()
      server.use(updateFleetUnitNetworkError())
      await abrir()
      await user.type(texto('Marca'), ' FMX')
      await user.click(guardar())
      expect(await screen.findByRole('alert')).toHaveTextContent('No se pudieron guardar los cambios. Intenta de nuevo.')
      expect(texto('Marca')).toHaveValue('Volvo FMX')
      expect(toast.error).not.toHaveBeenCalled()
    })
  })

  describe('carga', () => {
    it('mientras pide la unidad muestra la carga, sin formulario', async () => {
      server.use(http.get(`${API}/fleet-units/:kind/:id`, () => delay('infinite')))
      const queryClient = newQueryClient()
      const router = createMemoryRouter([{ path: `${FLEET_BASE}/:tipo/:id/editar`, element: <FleetUnitEditPage /> }], {
        initialEntries: [fleetUnitEditPath('TRACTOR', 5)],
      })
      render(
        <QueryClientProvider client={queryClient}>
          <RouterProvider router={router} />
        </QueryClientProvider>,
      )
      expect(await screen.findByLabelText('Cargando la unidad')).toBeInTheDocument()
      expect(screen.queryByRole('button', { name: 'Guardar cambios' })).not.toBeInTheDocument()
    })

    it('una unidad que no existe lo dice y la vuelta lleva a la lista', async () => {
      const user = userEvent.setup()
      server.use(fleetUnitDetailNotFound())
      const queryClient = newQueryClient()
      const router = createMemoryRouter(
        [
          { path: `${FLEET_BASE}/:tipo/:id/editar`, element: <FleetUnitEditPage /> },
          { path: FLEET_BASE, element: <p>Lista de la flota</p> },
        ],
        { initialEntries: [fleetUnitEditPath('TRACTOR', 5)] },
      )
      render(
        <QueryClientProvider client={queryClient}>
          <RouterProvider router={router} />
        </QueryClientProvider>,
      )
      expect(await screen.findByText('Esta unidad no existe')).toBeInTheDocument()
      expect(screen.getByRole('link', { name: 'Volver a Flota' })).toHaveAttribute('href', FLEET_BASE)
      expect(screen.queryByRole('button', { name: 'Guardar cambios' })).not.toBeInTheDocument()
      await user.click(screen.getByRole('button', { name: 'Volver a Flota' }))
      expect(router.state.location.pathname).toBe(FLEET_BASE)
    })

    it.each([
      ['un 403', () => fleetUnitDetailForbidden(), false],
      ['un 500', () => fleetUnitDetailError(500), true],
    ] as const)('%s no abre el formulario; Reintentar solo si puede servir', async (_caso, respuesta, reintentar) => {
      server.use(respuesta())
      const router = createMemoryRouter([{ path: `${FLEET_BASE}/:tipo/:id/editar`, element: <FleetUnitEditPage /> }], {
        initialEntries: [fleetUnitEditPath('TRACTOR', 5)],
      })
      render(
        <QueryClientProvider client={newQueryClient()}>
          <RouterProvider router={router} />
        </QueryClientProvider>,
      )
      // La ficha reintenta una vez lo que no es un 403 ni un 404.
      expect(await screen.findByRole('alert', {}, { timeout: 4000 })).toBeInTheDocument()
      expect(screen.queryByRole('button', { name: 'Reintentar' }) !== null).toBe(reintentar)
      expect(screen.queryByRole('button', { name: 'Guardar cambios' })).not.toBeInTheDocument()
    })
  })

  describe('recarga', () => {
    /** Abierta desde la ficha: la unidad ya está en caché y se vuelve a pedir al montar. */
    function abrirDesdeLaFicha(enCache: FleetUnitDetailResponse) {
      const queryClient = newQueryClient()
      queryClient.setQueryData(fleetKeys.detail(enCache.kind, enCache.id), enCache)
      const router = createMemoryRouter([{ path: `${FLEET_BASE}/:tipo/:id/editar`, element: <FleetUnitEditPage /> }], {
        initialEntries: [fleetUnitEditPath(enCache.kind, enCache.id)],
      })
      render(
        <QueryClientProvider client={queryClient}>
          <RouterProvider router={router} />
        </QueryClientProvider>,
      )
      return queryClient
    }

    it('el formulario abre con la unidad que se vuelve a pedir, no con la que había en caché', async () => {
      server.use(fleetUnitDetailOk(fakeFleetUnitDetail({ plate: 'ZQ9876', brand: 'Scania' })))
      abrirDesdeLaFicha(TRACTO)
      expect(await screen.findByRole('heading', { level: 1, name: 'Editar Tracto ZQ9876' })).toBeInTheDocument()
      expect(await screen.findByRole('textbox', { name: 'Placa' })).toHaveValue('ZQ9876')
      expect(texto('Marca')).toHaveValue('Scania')
    })

    it('si falla esa recarga, abre con lo que había; y si falla otra después, sigue con lo escrito', async () => {
      const user = userEvent.setup()
      const detalle: FleetUnitDetailSink = {}
      server.use(fleetUnitDetailError(500, detalle))
      const queryClient = abrirDesdeLaFicha(TRACTO)
      // La ficha reintenta una vez lo que no es un 403 ni un 404.
      expect(await screen.findByRole('textbox', { name: 'Marca' }, { timeout: 4000 })).toHaveValue('Volvo')
      expect(detalle.calls).toHaveLength(2)
      await user.type(texto('Marca'), ' FMX')

      await queryClient.invalidateQueries({ queryKey: fleetKeys.details() })
      await waitFor(() => expect(detalle.calls).toHaveLength(4), { timeout: 4000 })
      await waitFor(() => expect(queryClient.getQueryState(fleetKeys.detail('TRACTOR', TRACTO.id))?.fetchStatus).toBe('idle'))
      expect(texto('Marca')).toHaveValue('Volvo FMX')
      expect(screen.queryByRole('button', { name: 'Reintentar' })).not.toBeInTheDocument()
    })
  })

  describe('diseño', () => {
    it('el tipo, la placa y el motivo antes que el resto, y los botones al final, Cancelar antes que Guardar', async () => {
      const user = userEvent.setup()
      await abrir()
      await cambiarPlaca(user, 'ZT1235')
      const antes = (a: HTMLElement, b: HTMLElement) =>
        expect(a.compareDocumentPosition(b) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy()
      antes(lista('Tipo de unidad'), texto('Placa'))
      antes(texto('Placa'), texto('Motivo del cambio de placa'))
      antes(texto('Motivo del cambio de placa'), texto('Marca'))
      antes(texto('Año'), texto('Descripción'))
      antes(texto('Descripción'), screen.getByRole('button', { name: 'Cancelar' }))
      antes(screen.getByRole('button', { name: 'Cancelar' }), guardar())
    })

    it('mide lo mismo que el alta', async () => {
      const { container } = await abrir()
      expect((container.firstElementChild as HTMLElement).className).toBe('mx-auto max-w-[860px] space-y-6 px-6 py-8')
    })
  })

  describe('accesibilidad', () => {
    it('sin violaciones al abrir un tracto', async () => {
      const { container } = await abrir()
      expect(await axe(container)).toHaveNoViolations()
    })

    it('sin violaciones con el motivo a la vista', async () => {
      const user = userEvent.setup()
      const { container } = await abrir()
      await cambiarPlaca(user, 'ZT1235')
      await screen.findByRole('textbox', { name: 'Motivo del cambio de placa' })
      expect(await axe(container)).toHaveNoViolations()
    })

    it('sin violaciones en una unidad sin placa oficial con errores', async () => {
      const user = userEvent.setup()
      const { container } = await abrir(SIN_PLACA)
      await cambiarPlaca(user, 'ZQBBBB')
      await user.click(guardar())
      await screen.findByText(MOTIVO)
      expect(texto('Placa')).toHaveAttribute('aria-invalid', 'true')
      expect(await axe(container)).toHaveNoViolations()
    })
  })
})
