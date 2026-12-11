import { afterEach, describe, expect, it, vi } from 'vitest'
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { createMemoryRouter, RouterProvider } from 'react-router-dom'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { toast } from 'sonner'
import { axe } from 'vitest-axe'
import type { FleetUnitDetailResponse, SessionUser, UserRole } from '../../../api'
import { FleetUnitDetailPage } from './FleetUnitDetailPage'
import { FLEET_BASE, fleetUnitDetailPath } from '../../../shared/paths'
import { AuthProvider } from '../../../shared/auth/AuthContext'
import { currentUserQueryKey } from '../../../shared/auth/queryKeys'
import { tokenStorage } from '../../../shared/auth/tokenStorage'
import { sharedCatalogKeys } from '../../../shared/catalogs/queryKeys'
import { buttonClasses } from '../../../shared/ui/buttonClasses'
import { server } from '../../../test/mocks/server'
import {
  MODIFICADOR,
  changeFleetUnitStatusCapture,
  changeFleetUnitStatusNetworkError,
  changeFleetUnitStatusProblem,
  fakeFleetUnitDetail,
  fakeFleetUnitDetailOfKind,
  fleetUnitDetailOk,
  type FleetUnitStatusAction,
  type FleetUnitStatusSink,
} from '../../../test/mocks/handlers/fleet'
import { operationsKeys } from '../../operations/queryKeys'
import { warehouseKeys } from '../../warehouse/queryKeys'
import { fleetKeys } from '../queryKeys'

vi.mock('sonner', () => ({
  toast: { success: vi.fn(), error: vi.fn() },
}))

const TRACTO = fakeFleetUnitDetail()
const CARRETA = fakeFleetUnitDetailOfKind('TRAILER')
const ESCOLTA = fakeFleetUnitDetailOfKind('ESCORT')
const DE_BAJA = fakeFleetUnitDetail({
  isActive: false,
  deactivationReason: 'Vendida',
  deactivatedAt: '2026-11-21T02:00:00Z',
  deactivatedBy: MODIFICADOR,
})
// Un orden que no sigue id, código ni estado: cualquier orden propio del diálogo se notaría.
const VIAJES: FleetUnitDetailResponse['activeServices'] = [
  { id: 15, code: 'SRV-0015', status: 'PENDING_START' },
  { id: 11, code: 'SRV-0011', status: 'IN_PROGRESS' },
  { id: 20, code: 'SRV-0020', status: 'PENDING_START' },
]
const MOTIVO_CORTO = 'Escribe el motivo de la baja (al menos 3 caracteres).'
const REPORTE = warehouseKeys.report({ cut: 'BY_UNIT', dateFrom: '2026-11-01', dateTo: '2026-11-30' })

function sesion(role: UserRole): SessionUser {
  return {
    id: 1,
    username: `user-${role}`,
    fullName: `Usuario ${role}`,
    position: 'Cargo de prueba',
    role,
    isActive: true,
    workerId: 29119,
  }
}

/** Cachés sembradas: las que el cambio de estado tiene que invalidar y otras que no. */
function sembrar(queryClient: QueryClient) {
  queryClient.setQueryData(fleetKeys.list({ isActive: true }), [])
  queryClient.setQueryData(fleetKeys.detail('ESCORT', 77), ESCOLTA)
  queryClient.setQueryData(sharedCatalogKeys.fleetUnits({ isActive: true }), [])
  queryClient.setQueryData(operationsKeys.serviceList({ page: 0 }), [])
  queryClient.setQueryData(operationsKeys.serviceDetail(9), {})
  queryClient.setQueryData(operationsKeys.serviceStats(), {})
  queryClient.setQueryData(warehouseKeys.withdrawalList({ page: 0 }), [])
  queryClient.setQueryData(warehouseKeys.withdrawalDetail(4), {})
  queryClient.setQueryData(warehouseKeys.kardex(8, { page: 0 }), [])
  queryClient.setQueryData(REPORTE, [])
}

const invalidada = (queryClient: QueryClient, key: readonly unknown[]) => queryClient.getQueryState(key)?.isInvalidated

async function abrirFicha(unit: FleetUnitDetailResponse = TRACTO, role: UserRole = 'admin') {
  server.use(fleetUnitDetailOk(unit))
  tokenStorage.setTokens('fake-access', 'fake-refresh')
  const queryClient = new QueryClient({
    defaultOptions: { queries: { retry: false, staleTime: 30_000 }, mutations: { retry: false } },
  })
  queryClient.setQueryData<SessionUser>(currentUserQueryKey, sesion(role))
  sembrar(queryClient)
  const router = createMemoryRouter(
    [
      { path: `${FLEET_BASE}/:tipo/:id`, element: <FleetUnitDetailPage /> },
      { path: FLEET_BASE, element: <p>Pantalla de la lista</p> },
    ],
    { initialEntries: ['/otra', fleetUnitDetailPath(unit.kind, unit.id)], initialIndex: 1 },
  )
  render(
    <QueryClientProvider client={queryClient}>
      <AuthProvider>
        <RouterProvider router={router} />
      </AuthProvider>
    </QueryClientProvider>,
  )
  await screen.findByRole('heading', { level: 1 })
  return { router, queryClient }
}

async function abrirDialogo(unit: FleetUnitDetailResponse = TRACTO, role: UserRole = 'admin') {
  const user = userEvent.setup()
  const vista = await abrirFicha(unit, role)
  await user.click(screen.getByRole('button', { name: unit.isActive ? 'Dar de baja' : 'Reactivar' }))
  return { ...vista, user, dialogo: screen.getByRole('dialog') }
}

function capturar(action: FleetUnitStatusAction, response?: FleetUnitDetailResponse, ms = 0) {
  const sink: FleetUnitStatusSink = {}
  server.use(changeFleetUnitStatusCapture(action, sink, response, ms))
  return sink
}

const motivo = () => screen.getByRole('textbox', { name: 'Motivo de la baja' })
const confirmar = (name = 'Dar de baja') => within(screen.getByRole('dialog')).getByRole('button', { name })
const aviso = () => screen.queryByRole('alert')

afterEach(() => {
  vi.mocked(toast.error).mockClear()
  vi.mocked(toast.success).mockClear()
})

describe('FleetUnitDetailPage · dar de baja y reactivar', () => {
  describe('el botón de la ficha', () => {
    it('una activa ofrece Dar de baja, en peligro, después de Editar', async () => {
      await abrirFicha(TRACTO)
      const boton = screen.getByRole('button', { name: 'Dar de baja' })
      expect(boton).toHaveClass(...buttonClasses({ variant: 'danger' }).split(' '))
      expect(boton.previousElementSibling).toHaveTextContent('Editar')
      expect(screen.queryByRole('button', { name: 'Reactivar' })).not.toBeInTheDocument()
    })

    it('una de baja ofrece Reactivar, en éxito', async () => {
      await abrirFicha(DE_BAJA)
      expect(screen.getByRole('button', { name: 'Reactivar' })).toHaveClass(
        ...buttonClasses({ variant: 'success' }).split(' '),
      )
      expect(screen.queryByRole('button', { name: 'Dar de baja' })).not.toBeInTheDocument()
    })

    it.each([
      ['Cancelar', TRACTO, 'Dar de baja', 'Dar de baja'],
      ['confirmar la baja', TRACTO, 'Dar de baja', 'Reactivar'],
      ['confirmar la reactivación', DE_BAJA, 'Reactivar', 'Dar de baja'],
    ] as const)('al cerrar con %s, el foco vuelve al botón de la ficha', async (caso, unit, boton, despues) => {
      capturar(unit.isActive ? 'deactivate' : 'reactivate')
      const { user } = await abrirDialogo(unit)
      if (caso === 'Cancelar') {
        await user.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Cancelar' }))
      } else {
        if (unit.isActive) await user.type(motivo(), 'Vendida')
        await user.click(confirmar(boton))
      }
      await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument())
      expect(screen.getByRole('button', { name: despues })).toHaveFocus()
    })
  })

  describe('dar de baja', () => {
    it.each([
      [
        TRACTO,
        '¿Das de baja el tracto ZT1234?',
        'Deja de ofrecerse para viajes y retiros nuevos. Los viajes y retiros que ya lo tienen lo siguen mostrando.',
      ],
      [
        CARRETA,
        '¿Das de baja la carreta ZC2345?',
        'Deja de ofrecerse para viajes y retiros nuevos. Los viajes y retiros que ya la tienen la siguen mostrando.',
      ],
      [
        ESCOLTA,
        '¿Das de baja la escolta ZE9876?',
        'Deja de ofrecerse para retiros nuevos. Los retiros que ya la tienen la siguen mostrando.',
      ],
    ] as const)('el título pregunta por la unidad, el texto dice lo que deja (una escolta, solo retiros) y confirmar va en peligro (%#)', async (unit, titulo, texto) => {
      const { dialogo } = await abrirDialogo(unit)
      expect(screen.getByRole('dialog', { name: titulo })).toBeInTheDocument()
      expect(within(dialogo).getByText(texto)).toBeInTheDocument()
      expect(confirmar()).toHaveClass(...buttonClasses({ variant: 'danger' }).split(' '))
    })

    it('el foco va al motivo, que es obligatorio', async () => {
      await abrirDialogo()
      expect(motivo()).toHaveFocus()
      expect(motivo()).toBeRequired()
    })

    it.each([
      ['vacío', ''],
      ['de dos caracteres', 'ab'],
      ['de dos con espacios e invisibles en los bordes', '\u00a0 ab \u200b\t'],
    ])('un motivo %s no llama al servidor y pide el motivo en su campo', async (_caso, texto) => {
      const sink = capturar('deactivate')
      const { user } = await abrirDialogo()
      if (texto) await user.type(motivo(), texto)
      await user.click(confirmar())
      expect(await within(screen.getByRole('dialog')).findByText(MOTIVO_CORTO)).toBeInTheDocument()
      expect(motivo()).toHaveAttribute('aria-invalid', 'true')
      expect(motivo()).toHaveFocus()
      expect(sink.calls).toEqual([])
    })

    it('uno de 201 sin contar los bordes no llama al servidor', async () => {
      const sink = capturar('deactivate')
      const { user } = await abrirDialogo()
      await user.click(motivo())
      await user.paste(` ${'v'.repeat(201)} `)
      await user.click(confirmar())
      expect(await screen.findByText('Escribe hasta 200 caracteres.')).toBeInTheDocument()
      expect(sink.calls).toEqual([])
    })

    it.each([
      ['de 3, con espacios e invisibles en los bordes, viaja recortado', '\u00a0 Abc \u200b', 'Abc'],
      ['de 200 viaja entero', 'v'.repeat(200), 'v'.repeat(200)],
      ['con saltos de línea adentro, los conserva', 'Vendida\na otra empresa', 'Vendida\na otra empresa'],
      ['con el carácter nulo adentro, viaja sin él', 'Ven\u0000dida', 'Vendida'],
    ])('un motivo %s', async (_caso, texto, enviado) => {
      const sink = capturar('deactivate')
      const { user } = await abrirDialogo(CARRETA)
      await user.click(motivo())
      await user.paste(texto)
      await user.click(confirmar())
      await waitFor(() => expect(sink.calls).toHaveLength(1))
      expect(sink.calls?.[0]).toEqual({
        action: 'deactivate',
        kind: 'TRAILER',
        id: String(CARRETA.id),
        body: JSON.stringify({ reason: enviado }),
        contentType: 'application/json',
      })
    })

    it('al terminar avisa, cierra y la ficha muestra la baja que devolvió el servidor', async () => {
      capturar('deactivate')
      const { user } = await abrirDialogo()
      await user.type(motivo(), 'Vendida a otra empresa')
      await user.click(confirmar())
      await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument())
      expect(toast.success).toHaveBeenCalledWith('Unidad dada de baja.')
      expect(toast.success).toHaveBeenCalledTimes(1)
      const cabecera = screen.getByRole('heading', { level: 1 }).closest('header') as HTMLElement
      expect(within(cabecera).getByText('De baja')).toBeInTheDocument()
      expect(within(cabecera).getByText(/Motivo: Vendida a otra empresa$/)).toBeInTheDocument()
      expect(within(cabecera).getByRole('button', { name: 'Reactivar' })).toBeInTheDocument()
    })

    it('si otra persona ya la dio de baja, cierra igual y la ficha muestra su baja', async () => {
      capturar('deactivate', { ...DE_BAJA, deactivationReason: 'Siniestrada' })
      const { user } = await abrirDialogo()
      await user.type(motivo(), 'Vendida')
      await user.click(confirmar())
      await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument())
      expect(screen.getByText(/Motivo: Siniestrada$/)).toBeInTheDocument()
      expect(screen.getByRole('button', { name: 'Reactivar' })).toBeInTheDocument()
    })

    it('mientras envía, el motivo y los dos botones quedan deshabilitados y Escape no cierra', async () => {
      capturar('deactivate', undefined, 300)
      const { user } = await abrirDialogo()
      await user.type(motivo(), 'Vendida')
      await user.click(confirmar())
      const enviando = await within(screen.getByRole('dialog')).findByRole('button', { name: /Dando de baja/ })
      expect(enviando).toBeDisabled()
      expect(within(screen.getByRole('dialog')).getByRole('button', { name: 'Cancelar' })).toBeDisabled()
      expect(motivo()).toBeDisabled()
      await user.keyboard('{Escape}')
      expect(screen.getByRole('dialog')).toBeInTheDocument()
      await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument())
    })

    it('Cancelar cierra sin llamar al servidor, y al volver a abrir el motivo está vacío', async () => {
      const sink = capturar('deactivate')
      const { user } = await abrirDialogo()
      await user.type(motivo(), 'Vendida')
      await user.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Cancelar' }))
      expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
      await user.click(screen.getByRole('button', { name: 'Dar de baja' }))
      expect(motivo()).toHaveValue('')
      expect(sink.calls).toEqual([])
    })
  })

  describe('el aviso de los viajes en curso', () => {
    it('con viajes, dice cuántos y lista cada uno con su código y su estado, en el orden del servidor', async () => {
      await abrirDialogo(fakeFleetUnitDetail({ activeServices: VIAJES }))
      const avisoDeViajes = aviso() as HTMLElement
      expect(within(avisoDeViajes).getByText('Está en 3 viajes en curso')).toBeInTheDocument()
      expect(within(avisoDeViajes).getAllByRole('listitem').map((viaje) => viaje.textContent)).toEqual([
        'SRV-0015 · Pendiente de inicio',
        'SRV-0011 · En ruta',
        'SRV-0020 · Pendiente de inicio',
      ])
      expect(
        within(avisoDeViajes).getByText('Quedarán marcados "Requiere reasignación" en Operaciones.'),
      ).toBeInTheDocument()
    })

    it('con un viaje, en singular', async () => {
      await abrirDialogo(fakeFleetUnitDetail({ ...CARRETA, activeServices: [VIAJES[1]] }))
      const avisoDeViajes = aviso() as HTMLElement
      expect(within(avisoDeViajes).getByText('Está en 1 viaje en curso')).toBeInTheDocument()
      expect(within(avisoDeViajes).getByText('Quedará marcado "Requiere reasignación" en Operaciones.')).toBeInTheDocument()
    })

    it('va antes del motivo', async () => {
      await abrirDialogo(fakeFleetUnitDetail({ activeServices: VIAJES }))
      expect(
        (aviso() as HTMLElement).compareDocumentPosition(motivo()) & Node.DOCUMENT_POSITION_FOLLOWING,
      ).toBeTruthy()
    })

    it('sin viajes, no hay aviso', async () => {
      await abrirDialogo(fakeFleetUnitDetail({ activeServices: [] }))
      expect(aviso()).not.toBeInTheDocument()
    })

    it('en una escolta nunca, aunque lleguen viajes', async () => {
      await abrirDialogo(fakeFleetUnitDetail({ ...ESCOLTA, activeServices: VIAJES }))
      expect(aviso()).not.toBeInTheDocument()
    })

    it('al reactivar tampoco', async () => {
      await abrirDialogo(fakeFleetUnitDetail({ ...DE_BAJA, activeServices: VIAJES }))
      expect(aviso()).not.toBeInTheDocument()
    })
  })

  describe('reactivar', () => {
    it.each([
      [DE_BAJA, '¿Reactivas el tracto ZT1234?', 'Vuelve a ofrecerse para viajes y retiros.'],
      [fakeFleetUnitDetail({ ...CARRETA, isActive: false }), '¿Reactivas la carreta ZC2345?', 'Vuelve a ofrecerse para viajes y retiros.'],
      [fakeFleetUnitDetail({ ...ESCOLTA, isActive: false }), '¿Reactivas la escolta ZE9876?', 'Vuelve a ofrecerse para retiros.'],
    ] as const)('pregunta por la unidad, dice dónde vuelve a ofrecerse, no pide motivo y confirmar va en éxito (%#)', async (unit, titulo, texto) => {
      const { dialogo } = await abrirDialogo(unit)
      expect(screen.getByRole('dialog', { name: titulo })).toBeInTheDocument()
      expect(within(dialogo).getByText(texto)).toBeInTheDocument()
      expect(confirmar('Reactivar')).toHaveClass(...buttonClasses({ variant: 'success' }).split(' '))
      expect(within(dialogo).queryByRole('textbox')).not.toBeInTheDocument()
    })

    it('llama a la reactivación de esa unidad sin cuerpo', async () => {
      const unit = fakeFleetUnitDetail({ ...CARRETA, isActive: false })
      const sink = capturar('reactivate')
      const { user } = await abrirDialogo(unit)
      await user.click(confirmar('Reactivar'))
      await waitFor(() => expect(sink.calls).toHaveLength(1))
      expect(sink.calls?.[0]).toEqual({
        action: 'reactivate',
        kind: 'TRAILER',
        id: String(unit.id),
        body: '',
        contentType: null,
      })
    })

    it('al terminar avisa, cierra y la ficha vuelve a estar activa', async () => {
      capturar('reactivate')
      const { user } = await abrirDialogo(DE_BAJA)
      await user.click(confirmar('Reactivar'))
      await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument())
      expect(toast.success).toHaveBeenCalledWith('Unidad reactivada.')
      expect(screen.getByText('Activa')).toBeInTheDocument()
      expect(screen.getByRole('button', { name: 'Dar de baja' })).toBeInTheDocument()
    })

    it('mientras envía, los dos botones quedan deshabilitados', async () => {
      capturar('reactivate', undefined, 300)
      const { user } = await abrirDialogo(DE_BAJA)
      await user.click(confirmar('Reactivar'))
      expect(await within(screen.getByRole('dialog')).findByRole('button', { name: /Reactivando/ })).toBeDisabled()
      expect(within(screen.getByRole('dialog')).getByRole('button', { name: 'Cancelar' })).toBeDisabled()
      await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument())
    })
  })

  describe('el refresco', () => {
    it.each([
      ['la baja', TRACTO, 'deactivate'],
      ['la reactivación', DE_BAJA, 'reactivate'],
    ] as const)(
      '%s invalida la lista, las fichas, los combos y los viajes con sus indicadores, y nada de almacén',
      async (_caso, unit, action) => {
        capturar(action)
        const { user, queryClient } = await abrirDialogo(unit)
        if (action === 'deactivate') await user.type(motivo(), 'Vendida')
        await user.click(confirmar(action === 'deactivate' ? 'Dar de baja' : 'Reactivar'))
        await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument())

        expect(invalidada(queryClient, fleetKeys.list({ isActive: true }))).toBe(true)
        expect(invalidada(queryClient, fleetKeys.detail('ESCORT', 77))).toBe(true)
        expect(invalidada(queryClient, sharedCatalogKeys.fleetUnits({ isActive: true }))).toBe(true)
        expect(invalidada(queryClient, operationsKeys.serviceList({ page: 0 }))).toBe(true)
        expect(invalidada(queryClient, operationsKeys.serviceDetail(9))).toBe(true)
        expect(invalidada(queryClient, operationsKeys.serviceStats())).toBe(true)
        expect(invalidada(queryClient, warehouseKeys.withdrawalList({ page: 0 }))).toBe(false)
        expect(invalidada(queryClient, warehouseKeys.withdrawalDetail(4))).toBe(false)
        expect(invalidada(queryClient, warehouseKeys.kardex(8, { page: 0 }))).toBe(false)
        expect(invalidada(queryClient, REPORTE)).toBe(false)
        expect(queryClient.getQueryData<FleetUnitDetailResponse>(fleetKeys.detail(unit.kind, unit.id))?.isActive).toBe(
          action === 'reactivate',
        )
      },
    )

    it('un cambio fallido no invalida nada', async () => {
      server.use(changeFleetUnitStatusProblem('deactivate', 'FLT-007', 409, 'detail del servidor'))
      const { user, queryClient } = await abrirDialogo()
      await user.type(motivo(), 'Vendida')
      await user.click(confirmar())
      await within(screen.getByRole('dialog')).findByText('Otra persona está modificando esta unidad. Intenta de nuevo.')
      expect(invalidada(queryClient, fleetKeys.list({ isActive: true }))).toBe(false)
      expect(invalidada(queryClient, sharedCatalogKeys.fleetUnits({ isActive: true }))).toBe(false)
      expect(invalidada(queryClient, operationsKeys.serviceList({ page: 0 }))).toBe(false)
      expect(invalidada(queryClient, operationsKeys.serviceStats())).toBe(false)
    })
  })

  describe('errores', () => {
    it('el motivo rechazado por el servidor va en su campo, con el foco', async () => {
      const sink: FleetUnitStatusSink = {}
      // Con demora: el campo está deshabilitado mientras envía, y el foco tiene que llegar cuando vuelve a habilitarse.
      server.use(changeFleetUnitStatusProblem('deactivate', 'FLT-004', 400, 'detail del servidor', sink, 200))
      const { user } = await abrirDialogo()
      await user.type(motivo(), 'Vendida')
      await user.click(confirmar())
      expect(await within(screen.getByRole('dialog')).findByText(MOTIVO_CORTO)).toBeInTheDocument()
      expect(sink.calls).toHaveLength(1)
      expect(motivo()).toHaveAttribute('aria-invalid', 'true')
      await waitFor(() => expect(motivo()).toHaveFocus())
      expect(within(screen.getByRole('dialog')).queryByText('detail del servidor')).not.toBeInTheDocument()
    })

    it.each([
      ['deactivate', 'FLT-007', 409, 'Otra persona está modificando esta unidad. Intenta de nuevo.'],
      ['deactivate', 'COM-003', 403, 'No tienes permiso para modificar la flota.'],
      ['deactivate', 'COM-999', 500, 'detail del servidor'],
      ['reactivate', 'FLT-007', 409, 'Otra persona está modificando esta unidad. Intenta de nuevo.'],
      ['reactivate', 'COM-003', 403, 'No tienes permiso para modificar la flota.'],
      ['reactivate', 'COM-999', 500, 'detail del servidor'],
    ] as const)(
      '%s con %s: el aviso en el diálogo, el foco en confirmar y la ficha sin tocar',
      async (action, code, status, texto) => {
        server.use(changeFleetUnitStatusProblem(action, code, status, 'detail del servidor'))
        const unit = action === 'deactivate' ? TRACTO : DE_BAJA
        const { user } = await abrirDialogo(unit)
        if (action === 'deactivate') await user.type(motivo(), 'Vendida')
        const etiqueta = action === 'deactivate' ? 'Dar de baja' : 'Reactivar'
        await user.click(confirmar(etiqueta))
        const dialogo = screen.getByRole('dialog')
        expect(await within(dialogo).findByRole('alert')).toHaveTextContent(texto)
        await waitFor(() => expect(confirmar(etiqueta)).toHaveFocus())
        expect(toast.success).not.toHaveBeenCalled()
        const cabecera = screen.getByRole('heading', { level: 1 }).closest('header') as HTMLElement
        expect(within(cabecera).getByText(unit.isActive ? 'Activa' : 'De baja')).toBeInTheDocument()
      },
    )

    it('un error sin detalle muestra el texto propio', async () => {
      server.use(changeFleetUnitStatusProblem('reactivate', 'COM-999', 500, ''))
      const { user } = await abrirDialogo(DE_BAJA)
      await user.click(confirmar('Reactivar'))
      expect(await within(screen.getByRole('dialog')).findByRole('alert')).toHaveTextContent(
        'No se pudo cambiar el estado de la unidad. Intenta de nuevo.',
      )
    })

    it('sin red, lo dice', async () => {
      server.use(changeFleetUnitStatusNetworkError('deactivate'))
      const { user } = await abrirDialogo()
      await user.type(motivo(), 'Vendida')
      await user.click(confirmar())
      expect(await within(screen.getByRole('dialog')).findByRole('alert')).toHaveTextContent(
        'No pudimos conectar. Intenta de nuevo.',
      )
    })

    it('reintentar borra el aviso y vuelve a llamar', async () => {
      server.use(changeFleetUnitStatusProblem('deactivate', 'FLT-007', 409, 'detail del servidor'))
      const { user } = await abrirDialogo()
      await user.type(motivo(), 'Vendida')
      await user.click(confirmar())
      await within(screen.getByRole('dialog')).findByRole('alert')
      const sink = capturar('deactivate', undefined, 300)
      await user.click(confirmar())
      await waitFor(() => expect(within(screen.getByRole('dialog')).queryByRole('alert')).not.toBeInTheDocument())
      await waitFor(() => expect(sink.calls).toHaveLength(1))
      await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument())
    })

    it.each([
      ['deactivate', TRACTO],
      ['reactivate', DE_BAJA],
    ] as const)('%s de una unidad que ya no existe: avisa y vuelve a la lista', async (action, unit) => {
      server.use(changeFleetUnitStatusProblem(action, 'FLT-001', 404, 'Unidad no encontrada'))
      const { user, router } = await abrirDialogo(unit)
      if (action === 'deactivate') await user.type(motivo(), 'Vendida')
      await user.click(confirmar(action === 'deactivate' ? 'Dar de baja' : 'Reactivar'))
      expect(await screen.findByText('Pantalla de la lista')).toBeInTheDocument()
      expect(toast.error).toHaveBeenCalledWith('Esta unidad no existe.')
      expect(toast.success).not.toHaveBeenCalled()
      expect(router.state.historyAction).toBe('REPLACE')
    })
  })

  describe('accesibilidad', () => {
    it('sin violaciones: dar de baja con viajes', async () => {
      await abrirDialogo(fakeFleetUnitDetail({ activeServices: VIAJES }))
      expect(await axe(screen.getByRole('dialog'))).toHaveNoViolations()
    })

    it('sin violaciones: dar de baja sin viajes', async () => {
      await abrirDialogo()
      expect(await axe(screen.getByRole('dialog'))).toHaveNoViolations()
    })

    it('sin violaciones: reactivar', async () => {
      await abrirDialogo(DE_BAJA)
      expect(await axe(screen.getByRole('dialog'))).toHaveNoViolations()
    })

    it('sin violaciones: con error, en el motivo y en el aviso', async () => {
      server.use(changeFleetUnitStatusProblem('deactivate', 'FLT-007', 409, 'detail del servidor'))
      const { user } = await abrirDialogo(fakeFleetUnitDetail({ activeServices: VIAJES }))
      await user.click(confirmar())
      await screen.findByText(MOTIVO_CORTO)
      await user.type(motivo(), 'Vendida')
      await user.click(confirmar())
      await within(screen.getByRole('dialog')).findByText('Otra persona está modificando esta unidad. Intenta de nuevo.')
      expect(await axe(screen.getByRole('dialog'))).toHaveNoViolations()
    })
  })
})
