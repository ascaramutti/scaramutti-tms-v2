import type { ReactElement } from 'react'
import { Pencil, Power, Truck } from 'lucide-react'
import { describe, expect, it } from 'vitest'
import { act, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { createMemoryRouter, Link, MemoryRouter, RouterProvider } from 'react-router-dom'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { delay, http, HttpResponse, type HttpHandler } from 'msw'
import { axe } from 'vitest-axe'
import { FleetUnitDetailPage } from './FleetUnitDetailPage'
import { FLEET_BASE, OPERATIONS_BASE, fleetUnitDetailPath, fleetUnitEditPath } from '../../../shared/paths'
import { AuthProvider } from '../../../shared/auth/AuthContext'
import { currentUserQueryKey } from '../../../shared/auth/queryKeys'
import { landingPathFor } from '../../../shared/auth/roleLanding'
import { tokenStorage } from '../../../shared/auth/tokenStorage'
import { server } from '../../../test/mocks/server'
import {
  CREADORA,
  MODIFICADOR,
  fakeFleetUnitDetail,
  fakeFleetUnitDetailOfKind,
  fleetUnitDetailError,
  fleetUnitDetailForbidden,
  fleetUnitDetailNotFound,
  fleetUnitDetailOk,
  fleetUnitDetailProblem,
  type FleetUnitDetailSink,
} from '../../../test/mocks/handlers/fleet'
import type { FleetUnitDetailResponse, FleetUnitKind, SessionUser, UserRole } from '../../../api'
import { BackLink } from '../../../shared/ui/BackLink'
import { Badge } from '../../../shared/ui/Badge'
import { Button } from '../../../shared/ui/Button'
import { buttonClasses } from '../../../shared/ui/buttonClasses'
import { EmptyState } from '../../../shared/ui/EmptyState'
import { Spinner } from '../../../shared/ui/Spinner'
import { cn } from '../../../shared/utils/cn'
import { DetailCard, Field } from '../../operations/components/detail/DetailCard'
import { ServiceStatusBadge } from '../../operations/components/ServiceStatusBadge'
import { FleetUnitStatusBadge } from '../components/FleetUnitStatusBadge'

const API = 'http://localhost:8080/api/v1'
const RAYA = '\u2014'

const CARRETA = fakeFleetUnitDetailOfKind('TRAILER')
const ESCOLTA = fakeFleetUnitDetailOfKind('ESCORT')
// Un orden que no sigue id, código ni estado: cualquier orden propio de la pantalla se notaría.
const VIAJES: FleetUnitDetailResponse['activeServices'] = [
  { id: 15, code: 'SRV-0015', status: 'PENDING_START' },
  { id: 11, code: 'SRV-0011', status: 'IN_PROGRESS' },
  { id: 20, code: 'SRV-0020', status: 'PENDING_START' },
]

const CARGOS = ['admin', 'general_manager', 'operations_manager', 'finance_manager'] as const

type Registro = 'completo' | 'parcial' | 'vacío'

/**
 * Lo que hace distinta a una ficha de otra: tipo, activa o de baja, con o sin placa oficial, con o sin viajes, y
 * cuánto trae de lo opcional (la línea bajo el título, el motivo y la fecha de la baja, los autores del pie).
 */
const VARIANTES = (['TRACTOR', 'TRAILER', 'ESCORT'] as const).flatMap((kind) =>
  [true, false].flatMap((isActive) =>
    [true, false].flatMap((hasOfficialPlate) =>
      [true, false].flatMap((conViajes) =>
        (['completo', 'parcial', 'vacío'] as const).map(
          (registro) => [kind, isActive, hasOfficialPlate, conViajes, registro] as const,
        ),
      ),
    ),
  ),
)

const BAJA: Record<Registro, Partial<FleetUnitDetailResponse>> = {
  completo: { deactivationReason: 'Vendida', deactivatedAt: '2026-11-21T02:00:00Z' },
  parcial: { deactivatedAt: '2026-11-21T02:00:00Z' },
  vacío: {},
}

const OPCIONALES: Record<Registro, Partial<FleetUnitDetailResponse>> = {
  completo: {},
  parcial: { model: null, year: null, detail: null, createdBy: null },
  vacío: { brand: null, model: null, year: null, detail: null, createdBy: null, updatedBy: null },
}

function variante(
  kind: FleetUnitKind,
  isActive: boolean,
  hasOfficialPlate: boolean,
  conViajes: boolean,
  registro: Registro = 'completo',
) {
  const base = fakeFleetUnitDetailOfKind(kind)
  return fakeFleetUnitDetail({
    ...base,
    ...OPCIONALES[registro],
    plate: hasOfficialPlate ? base.plate : 'ZQAAAA',
    hasOfficialPlate,
    isActive,
    ...(isActive ? {} : BAJA[registro]),
    activeServices: conViajes ? VIAJES : [],
  })
}

function dibujar(elemento: ReactElement) {
  const { container } = render(<MemoryRouter>{elemento}</MemoryRouter>, { container: document.createElement('div') })
  return container.firstElementChild as Element
}

const ENLACE_DEL_VIAJE =
  'rounded font-medium text-accent hover:text-accent-hover hover:underline focus:outline-none focus-visible:ring-2 focus-visible:ring-focus'

function filaDelTitulo(isActive: boolean, hasOfficialPlate: boolean) {
  return (
    <div className="flex flex-wrap items-center gap-3">
      <h1 className="text-2xl font-semibold text-fg">x</h1>
      {!hasOfficialPlate && (
        <Badge variant="info" bordered>
          Sin placa oficial
        </Badge>
      )}
      <FleetUnitStatusBadge isActive={isActive} />
      <Link to="/x" className={cn(buttonClasses({ variant: 'secondary' }), 'ml-auto')}>
        <Pencil className="mr-2 h-4 w-4" aria-hidden="true" />
        Editar
      </Link>
      <Button variant={isActive ? 'danger' : 'success'}>
        <Power className="mr-2 h-4 w-4" aria-hidden="true" />
        x
      </Button>
    </div>
  )
}

type Estructura = [string, string | null, Estructura[]]

/** Cada elemento con su clase entera, hasta el fondo. */
function estructura(elemento: Element): Estructura {
  return [elemento.tagName.toLowerCase(), elemento.getAttribute('class'), Array.from(elemento.children).map(estructura)]
}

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

function newQueryClient() {
  // La frescura de la aplicación: sin ella, una ficha que perdiera la suya pasaría por fresca igual.
  return new QueryClient({ defaultOptions: { queries: { retry: false, retryDelay: 0, staleTime: 30_000 } } })
}

/** El id de la URL (42) no es el de los fixtures: un id escrito fijo no pasaría. */
function renderPage({
  kind = 'TRACTOR',
  id = 42,
  role = 'admin',
  queryClient = newQueryClient(),
  entrada = fleetUnitDetailPath(kind, id),
}: { kind?: FleetUnitKind; id?: number; role?: UserRole; queryClient?: QueryClient; entrada?: string } = {}) {
  tokenStorage.setTokens('fake-access', 'fake-refresh')
  queryClient.setQueryData<SessionUser>(currentUserQueryKey, sesion(role))
  const router = createMemoryRouter(
    [
      { path: `${FLEET_BASE}/:tipo/:id`, element: <FleetUnitDetailPage /> },
      { path: FLEET_BASE, element: <p>Pantalla de la lista</p> },
      { path: `${FLEET_BASE}/:tipo/:id/editar`, element: <p>Pantalla de la edición</p> },
      { path: `${OPERATIONS_BASE}/servicios/:id`, element: <p>Ficha del viaje</p> },
      { path: '/otra', element: <Link to={fleetUnitDetailPath(kind, id)}>Volver a la ficha</Link> },
      { path: '*', element: <p>Otra pantalla</p> },
    ],
    { initialEntries: [entrada] },
  )
  const vista = render(
    <QueryClientProvider client={queryClient}>
      <AuthProvider>
        <RouterProvider router={router} />
      </AuthProvider>
    </QueryClientProvider>,
  )
  return { router, container: vista.container }
}

async function abrir(unit: FleetUnitDetailResponse, opciones: Parameters<typeof renderPage>[0] = {}) {
  const sink: FleetUnitDetailSink = {}
  server.use(fleetUnitDetailOk(unit, sink))
  const vista = renderPage({ kind: unit.kind, ...opciones })
  await screen.findByRole('heading', { level: 1 })
  return { ...vista, sink }
}

function titulo() {
  return screen.getByRole('heading', { level: 1 })
}

function cabecera() {
  return titulo().closest('header') as HTMLElement
}

function tarjeta(nombre: string) {
  return screen.getByRole('region', { name: nombre })
}

/** El par rótulo-valor: cada dato se afirma bajo su rótulo, nunca suelto. */
function valor(rotulo: string) {
  const dt = within(tarjeta('Datos de la unidad')).getByText(rotulo, { selector: 'dt' })
  return (dt.nextElementSibling as HTMLElement).textContent
}

function rotulos() {
  return within(tarjeta('Datos de la unidad'))
    .getAllByRole('term')
    .map((dt) => dt.textContent)
}

function pie() {
  return document.querySelector('footer') as HTMLElement
}

/** Cada viaje como lo ve quien mira la tarjeta: el código y el texto de su insignia. */
function viajes() {
  return within(tarjeta('Viajes en curso'))
    .getAllByRole('listitem')
    .map((fila) => [fila.firstElementChild?.textContent, fila.lastElementChild?.textContent])
}

describe('FleetUnitDetailPage', () => {
  describe('el pedido', () => {
    it.each([
      ['TRACTOR', 'TRACTOR'],
      ['TRAILER', 'TRAILER'],
      ['ESCORT', 'ESCORT'],
    ] as const)('la URL de un %s pide ese tipo con el id de la URL', async (kind, esperado) => {
      const { sink } = await abrir(fakeFleetUnitDetailOfKind(kind), { id: 42 })
      expect(sink.calls).toEqual([{ kind: esperado, id: '42' }])
    })

    it('un tracto y una carreta con el mismo id no se pisan al pasar de una ficha a la otra', async () => {
      server.use(
        http.get(`${API}/fleet-units/:kind/:id`, ({ params }) =>
          HttpResponse.json(params.kind === 'TRAILER' ? fakeFleetUnitDetail({ ...CARRETA, id: 9 }) : fakeFleetUnitDetail({ id: 9 })),
        ),
      )
      const { router } = renderPage({ kind: 'TRACTOR', id: 9 })
      expect(await screen.findByRole('heading', { level: 1, name: 'Tracto ZT1234' })).toBeInTheDocument()
      await act(() => router.navigate(fleetUnitDetailPath('TRAILER', 9)))
      expect(await screen.findByRole('heading', { level: 1, name: 'Carreta ZC2345' })).toBeInTheDocument()
    })

    it('montada con un tipo que no existe, no pide nada y sale de la URL', async () => {
      const sink: FleetUnitDetailSink = {}
      server.use(fleetUnitDetailOk(fakeFleetUnitDetail(), sink))
      const { router } = renderPage({ entrada: `${FLEET_BASE}/camiones/5` })
      await waitFor(() => expect(router.state.location.pathname).toBe(landingPathFor('admin')))
      expect(sink.calls).toEqual([])
    })

    it('al volver a la ficha la pide de nuevo', async () => {
      const user = userEvent.setup()
      const { router, sink } = await abrir(fakeFleetUnitDetail())
      await act(() => router.navigate('/otra'))
      await user.click(screen.getByRole('link', { name: 'Volver a la ficha' }))
      await waitFor(() => expect(sink.calls).toHaveLength(2))
    })
  })

  describe('la cabecera', () => {
    it('un tracto: el título con tipo y placa, Activa, y marca, modelo y año debajo, sin la descripción', async () => {
      await abrir(fakeFleetUnitDetail())
      expect(titulo()).toHaveTextContent(/^Tracto ZT1234$/)
      expect(within(cabecera()).getByText('Activa')).toBeInTheDocument()
      expect(within(cabecera()).getByText('Volvo FH · 2019')).toBeInTheDocument()
      expect(within(cabecera()).queryByText(/brazo grúa/)).not.toBeInTheDocument()
    })

    it('una escolta: marca, modelo y año debajo, sin la descripción', async () => {
      await abrir(ESCOLTA)
      expect(titulo()).toHaveTextContent(/^Escolta ZE9876$/)
      expect(within(cabecera()).getByText('Toyota Hilux · 2021')).toBeInTheDocument()
      expect(within(cabecera()).queryByText(/baliza/)).not.toBeInTheDocument()
    })

    it('una carreta: tipo de carreta y marca debajo, sin la descripción', async () => {
      await abrir(CARRETA)
      expect(titulo()).toHaveTextContent(/^Carreta ZC2345$/)
      expect(within(cabecera()).getByText('Camacuna · Randon')).toBeInTheDocument()
      expect(within(cabecera()).queryByText(/motor 45/)).not.toBeInTheDocument()
    })

    it.each(['TRACTOR', 'ESCORT'] as const)('%s con solo la descripción no tiene línea debajo del título', async (kind) => {
      await abrir(
        fakeFleetUnitDetail({ ...fakeFleetUnitDetailOfKind(kind), brand: null, model: null, year: null, detail: 'brazo grúa' }),
      )
      expect(cabecera().querySelectorAll('p')).toHaveLength(0)
    })

    it('una carreta sin marca: solo el tipo de carreta debajo', async () => {
      await abrir(fakeFleetUnitDetail({ ...CARRETA, brand: null }))
      expect(within(cabecera()).getByText(/^Camacuna$/)).toBeInTheDocument()
    })

    it('la línea bajo el título se parte en vez de cortarse', async () => {
      const marca = 'R'.repeat(50)
      await abrir(fakeFleetUnitDetail({ ...CARRETA, brand: marca }))
      // La línea con lo que lleva adentro, y la cabecera: cualquier clase o elemento agregados pueden volver a cortarla.
      expect(estructura(within(cabecera()).getByText(`Camacuna · ${marca}`))).toEqual(['p', 'mt-1 break-words text-sm text-fg-muted', []])
      expect(cabecera().className).toBe('border-b border-border pb-5')
    })

    it('sin placa oficial: la insignia y la frase que manda a Editar', async () => {
      await abrir(fakeFleetUnitDetail({ ...CARRETA, plate: 'ZQAAAA', hasOfficialPlate: false }))
      expect(titulo()).toHaveTextContent(/^Carreta ZQAAAA$/)
      // El mismo tono y el mismo borde que en la lista.
      expect(within(cabecera()).getByText('Sin placa oficial')).toHaveClass('bg-accent-soft-strong', 'border-accent-border')
      expect(
        within(cabecera()).getByText('Esta unidad no tiene placa oficial. Cuando llegue, cárgala desde Editar.'),
      ).toBeInTheDocument()
    })

    it('Sin placa oficial va antes del estado, como en la lista', async () => {
      await abrir(fakeFleetUnitDetail({ plate: 'ZQAAAA', hasOfficialPlate: false }))
      const insignias = Array.from((titulo().parentElement as HTMLElement).children)
        .slice(1, -2)
        .map((insignia) => insignia.textContent)
      expect(insignias).toEqual(['Sin placa oficial', 'Activa'])
    })

    it('con placa oficial, ni la insignia ni la frase', async () => {
      await abrir(fakeFleetUnitDetail())
      expect(screen.queryByText('Sin placa oficial')).not.toBeInTheDocument()
      expect(screen.queryByText(/no tiene placa oficial/)).not.toBeInTheDocument()
    })

    /** El campo y la placa se cruzan: la insignia tiene que seguir al campo en las dos direcciones. */
    it.each([
      ['ZQBBBB', true, false],
      ['ZD5678', false, true],
    ])('la insignia sale de hasOfficialPlate y no de la placa: %s', async (plate, hasOfficialPlate, insignia) => {
      await abrir(fakeFleetUnitDetail({ plate, hasOfficialPlate }))
      expect(within(cabecera()).queryByText('Sin placa oficial') !== null).toBe(insignia)
    })

    it('de baja: la insignia y desde cuándo, en día de Lima, con el motivo', async () => {
      await abrir(
        fakeFleetUnitDetail({
          isActive: false,
          deactivationReason: 'Vendida',
          deactivatedAt: '2026-11-21T02:00:00Z',
          deactivatedBy: MODIFICADOR,
        }),
      )
      expect(within(cabecera()).getByText('De baja', { selector: 'span' })).toBeInTheDocument()
      expect(within(cabecera()).queryByText('Activa')).not.toBeInTheDocument()
      expect(within(cabecera()).getByText('De baja desde el 20/11/2026 · Motivo: Vendida')).toBeInTheDocument()
    })

    it('un motivo largo y sin espacios se parte en vez de desbordar', async () => {
      const motivo = 'x'.repeat(200)
      await abrir(fakeFleetUnitDetail({ isActive: false, deactivationReason: motivo, deactivatedAt: '2026-11-21T02:00:00Z' }))
      expect(estructura(within(cabecera()).getByText(`De baja desde el 20/11/2026 · Motivo: ${motivo}`))).toEqual([
        'p',
        'mt-1 break-words text-sm text-fg-body',
        [],
      ])
      expect(cabecera().className).toBe('border-b border-border pb-5')
    })

    it('de baja sin motivo, la fecha sola', async () => {
      await abrir(fakeFleetUnitDetail({ isActive: false, deactivatedAt: '2026-11-21T02:00:00Z' }))
      expect(within(cabecera()).getByText('De baja desde el 20/11/2026')).toBeInTheDocument()
    })

    it('de baja por base, antes del módulo: sin motivo registrado', async () => {
      await abrir(fakeFleetUnitDetail({ isActive: false }))
      expect(within(cabecera()).getByText('De baja, sin motivo registrado')).toBeInTheDocument()
    })

    it('una activa no muestra línea de baja aunque traiga un motivo', async () => {
      await abrir(fakeFleetUnitDetail({ deactivationReason: 'Vendida', deactivatedAt: '2026-11-21T02:00:00Z' }))
      expect(screen.queryByText(/De baja/)).not.toBeInTheDocument()
      expect(screen.queryByText(/Vendida/)).not.toBeInTheDocument()
    })
  })

  describe('los datos', () => {
    it('un tracto: tipo, placa, marca, modelo, año y descripción, en ese orden', async () => {
      await abrir(fakeFleetUnitDetail())
      expect(rotulos()).toEqual(['Tipo', 'Placa', 'Marca', 'Modelo', 'Año', 'Descripción'])
      expect(valor('Tipo')).toBe('Tracto')
      expect(valor('Placa')).toBe('ZT1234')
      expect(valor('Marca')).toBe('Volvo')
      expect(valor('Modelo')).toBe('FH')
      expect(valor('Año')).toBe('2019')
      expect(valor('Descripción')).toBe('brazo grúa')
    })

    it('una escolta, igual que un tracto', async () => {
      await abrir(ESCOLTA)
      expect(rotulos()).toEqual(['Tipo', 'Placa', 'Marca', 'Modelo', 'Año', 'Descripción'])
      expect(valor('Tipo')).toBe('Escolta')
      expect(valor('Placa')).toBe('ZE9876')
      expect(valor('Marca')).toBe('Toyota')
      expect(valor('Modelo')).toBe('Hilux')
      expect(valor('Año')).toBe('2021')
      expect(valor('Descripción')).toBe('baliza nueva')
    })

    it('una carreta: tipo de carreta y marca en lugar de marca, modelo y año', async () => {
      await abrir(CARRETA)
      expect(rotulos()).toEqual(['Tipo', 'Placa', 'Tipo de carreta', 'Marca', 'Descripción'])
      expect(valor('Tipo')).toBe('Carreta')
      expect(valor('Placa')).toBe('ZC2345')
      expect(valor('Tipo de carreta')).toBe('Camacuna')
      expect(valor('Marca')).toBe('Randon')
      expect(valor('Descripción')).toBe('c/ motor 45')
    })

    it('lo que falta es una raya, como en la lista', async () => {
      await abrir(fakeFleetUnitDetail({ brand: null, model: '  ', year: null, detail: null }))
      expect(valor('Marca')).toBe(RAYA)
      expect(valor('Modelo')).toBe(RAYA)
      expect(valor('Año')).toBe(RAYA)
      expect(valor('Descripción')).toBe(RAYA)
    })

    it('en una carreta sin marca ni descripción, también', async () => {
      await abrir(fakeFleetUnitDetail({ ...CARRETA, brand: null, detail: null }))
      expect(valor('Marca')).toBe(RAYA)
      expect(valor('Descripción')).toBe(RAYA)
    })

    it('la descripción ocupa su renglón y se lee entera', async () => {
      const larga = 'x'.repeat(40) + ' brazo grúa con canastilla ' + 'y'.repeat(33)
      await abrir(fakeFleetUnitDetail({ detail: larga }))
      expect(valor('Descripción')).toBe(larga)
      const par = within(tarjeta('Datos de la unidad')).getByText('Descripción', { selector: 'dt' })
        .parentElement as HTMLElement
      expect(estructura(par)).toEqual(
        estructura(dibujar(<dl><Field label="Descripción" value="x" className="col-span-full break-words" /></dl>).children[0]),
      )
      expect((par.parentElement as HTMLElement).className).toBe('mt-4 grid grid-cols-2 gap-4 sm:grid-cols-5')
    })

    it('la descripción se ve como texto: un img escrito no crea ningún elemento', async () => {
      const escrito = '<img src=x onerror=alert(1)>'
      const { container } = await abrir(fakeFleetUnitDetail({ detail: escrito }))
      expect(valor('Descripción')).toBe(escrito)
      expect(container.querySelector('img')).toBeNull()
    })

    it.each(CARGOS.flatMap((role) => VARIANTES.map((v) => [role, ...v] as const)))(
      'los cuatro ven Editar, también en una de baja, y Dar de baja o Reactivar según el estado; fuera de ellos, no ofrece escribir: ningún botón ni enlace más (%s, %s, activa: %s, con placa oficial: %s, con viajes: %s, datos: %s)',
      async (role, kind, isActive, hasOfficialPlate, conViajes, registro) => {
        const unidad = variante(kind, isActive, hasOfficialPlate, conViajes, registro)
        await abrir(unidad, { role })
        expect(screen.getAllByRole('button').map((boton) => boton.textContent)).toEqual([
          isActive ? 'Dar de baja' : 'Reactivar',
        ])
        const viajesConEnlace =
          !conViajes || kind === 'ESCORT' || role === 'finance_manager' ? [] : VIAJES.map((viaje) => viaje.code)
        expect(screen.getAllByRole('link').map((enlace) => enlace.textContent)).toEqual([
          'Volver a Flota',
          'Editar',
          ...viajesConEnlace,
        ])
        expect(within(cabecera()).getByRole('link', { name: 'Editar' })).toHaveAttribute(
          'href',
          fleetUnitEditPath(kind, unidad.id),
        )
      },
    )

    it('Editar abre la edición de esa unidad', async () => {
      const { router } = await abrir(CARRETA)
      await userEvent.click(screen.getByRole('link', { name: 'Editar' }))
      expect(await screen.findByText('Pantalla de la edición')).toBeInTheDocument()
      expect(router.state.location.pathname).toBe(fleetUnitEditPath('TRAILER', CARRETA.id))
    })

    it('vuelve a la lista', async () => {
      await abrir(fakeFleetUnitDetail())
      expect(screen.getByRole('link', { name: /volver a flota/i })).toHaveAttribute('href', FLEET_BASE)
    })
  })

  describe('los viajes en curso', () => {
    it('código y estado de cada uno, en el orden del servidor', async () => {
      await abrir(fakeFleetUnitDetail({ activeServices: VIAJES }))
      expect(viajes()).toEqual([
        ['SRV-0015', 'Pendiente de inicio'],
        ['SRV-0011', 'En ruta'],
        ['SRV-0020', 'Pendiente de inicio'],
      ])
    })

    it.each(['admin', 'finance_manager'] as const)('el estado lleva la insignia de color de la lista de viajes: %s', async (role) => {
      await abrir(fakeFleetUnitDetail({ activeServices: VIAJES }), { role })
      const viaje = tarjeta('Viajes en curso')
      expect(within(viaje).getAllByText('Pendiente de inicio')[0]).toHaveClass('rounded-full', 'bg-accent-soft-strong')
      expect(within(viaje).getByText('En ruta')).toHaveClass('rounded-full', 'bg-progress-soft')
    })

    it.each(['admin', 'general_manager', 'operations_manager'] as const)(
      'para %s cada viaje es un enlace a su ficha',
      async (role) => {
        await abrir(fakeFleetUnitDetail({ activeServices: VIAJES }), { role })
        const enlaces = within(tarjeta('Viajes en curso')).getAllByRole('link')
        for (const enlace of enlaces) {
          expect(enlace.className).toBe(ENLACE_DEL_VIAJE)
        }
        expect(enlaces.map((enlace) => [enlace.textContent, enlace.getAttribute('href')])).toEqual([
          ['SRV-0015', `${OPERATIONS_BASE}/servicios/15`],
          ['SRV-0011', `${OPERATIONS_BASE}/servicios/11`],
          ['SRV-0020', `${OPERATIONS_BASE}/servicios/20`],
        ])
      },
    )

    it('el enlace lleva a la ficha del viaje', async () => {
      const user = userEvent.setup()
      await abrir(fakeFleetUnitDetail({ activeServices: VIAJES }))
      await user.click(screen.getByRole('link', { name: 'SRV-0015' }))
      expect(await screen.findByText('Ficha del viaje')).toBeInTheDocument()
    })

    it('para el Jefe de Finanzas, que no abre Operaciones, es texto', async () => {
      await abrir(fakeFleetUnitDetail({ activeServices: VIAJES }), { role: 'finance_manager' })
      expect(within(tarjeta('Viajes en curso')).queryAllByRole('link')).toEqual([])
    })

    it('para el Jefe de Finanzas, cada viaje dice su código y su estado', async () => {
      await abrir(fakeFleetUnitDetail({ activeServices: VIAJES }), { role: 'finance_manager' })
      expect(viajes()).toEqual([
        ['SRV-0015', 'Pendiente de inicio'],
        ['SRV-0011', 'En ruta'],
        ['SRV-0020', 'Pendiente de inicio'],
      ])
    })

    it('sin viajes, la sección no se dibuja', async () => {
      await abrir(fakeFleetUnitDetail({ activeServices: [] }))
      expect(screen.queryByRole('region', { name: 'Viajes en curso' })).not.toBeInTheDocument()
    })

    it('en una escolta no se dibuja aunque lleguen viajes', async () => {
      await abrir(fakeFleetUnitDetail({ ...ESCOLTA, activeServices: VIAJES }))
      expect(screen.queryByRole('region', { name: 'Viajes en curso' })).not.toBeInTheDocument()
      expect(screen.queryByText(/SRV-0011/)).not.toBeInTheDocument()
    })

    it('va después de los datos', async () => {
      await abrir(fakeFleetUnitDetail({ activeServices: VIAJES }))
      expect(screen.getAllByRole('region').map((seccion) => seccion.getAttribute('aria-labelledby'))).toEqual([
        'unidad-datos',
        'unidad-viajes',
      ])
    })

    it('en una carreta sí', async () => {
      await abrir(fakeFleetUnitDetail({ ...CARRETA, activeServices: VIAJES }))
      expect(tarjeta('Viajes en curso')).toBeInTheDocument()
    })
  })

  describe('el pie', () => {
    it('quién la creó y quién la modificó, cada uno con su día en Lima', async () => {
      await abrir(fakeFleetUnitDetail())
      expect(pie()).toHaveTextContent(
        /^Creada por Valeria Torres Ríos el 02\/12\/2025 · Modificada por Jorge Pérez Salas el 10\/11\/2026$/,
      )
    })

    it('cargada antes del módulo: sin registro de quién la creó', async () => {
      await abrir(fakeFleetUnitDetail({ createdBy: null }))
      expect(pie()).toHaveTextContent(/^Sin registro de quién la creó · Modificada por Jorge Pérez Salas el 10\/11\/2026$/)
    })

    it('nadie la modificó: solo quién la creó', async () => {
      await abrir(fakeFleetUnitDetail({ updatedBy: null }))
      expect(pie()).toHaveTextContent(/^Creada por Valeria Torres Ríos el 02\/12\/2025$/)
    })

    it('cada nombre va con su fecha', async () => {
      await abrir(
        fakeFleetUnitDetail({
          createdBy: MODIFICADOR,
          createdAt: '2026-11-11T04:10:00Z',
          updatedBy: CREADORA,
          updatedAt: '2025-12-03T03:30:00Z',
        }),
      )
      expect(pie()).toHaveTextContent(
        /^Creada por Jorge Pérez Salas el 10\/11\/2026 · Modificada por Valeria Torres Ríos el 02\/12\/2025$/,
      )
    })
  })

  describe('carga y errores', () => {
    it('mientras pide la unidad muestra la carga', async () => {
      server.use(
        http.get(`${API}/fleet-units/:kind/:id`, async () => {
          await delay('infinite')
          return HttpResponse.json(fakeFleetUnitDetail())
        }),
      )
      renderPage()
      expect(await screen.findByLabelText('Cargando la unidad')).toBeInTheDocument()
    })

    it('al volver, la ficha guardada sigue a la vista mientras la pide de nuevo', async () => {
      const user = userEvent.setup()
      let pedidos = 0
      server.use(
        http.get(`${API}/fleet-units/:kind/:id`, async () => {
          pedidos += 1
          if (pedidos > 1) await delay('infinite')
          return HttpResponse.json(fakeFleetUnitDetail())
        }),
      )
      const { router } = renderPage()
      await screen.findByRole('heading', { level: 1, name: 'Tracto ZT1234' })
      await act(() => router.navigate('/otra'))
      await user.click(screen.getByRole('link', { name: 'Volver a la ficha' }))
      await waitFor(() => expect(pedidos).toBe(2))
      expect(screen.getByRole('heading', { level: 1, name: 'Tracto ZT1234' })).toBeInTheDocument()
      expect(screen.queryByLabelText('Cargando la unidad')).not.toBeInTheDocument()
    })

    it('una unidad que no existe: lo dice, sin reintentar, y vuelve a la lista', async () => {
      const user = userEvent.setup()
      const sink: FleetUnitDetailSink = {}
      server.use(fleetUnitDetailNotFound(sink))
      renderPage()
      expect(await screen.findByText('Esta unidad no existe')).toBeInTheDocument()
      expect(screen.getByText('Revisa el enlace o búscala en Flota.')).toBeInTheDocument()
      expect(sink.calls).toHaveLength(1)
      await user.click(screen.getByRole('button', { name: 'Volver a Flota' }))
      expect(await screen.findByText('Pantalla de la lista')).toBeInTheDocument()
    })

    it('un 404 sin cuerpo, el de un id que no entra en un entero, también es una unidad que no existe', async () => {
      let pedidos = 0
      server.use(
        http.get(`${API}/fleet-units/:kind/:id`, () => {
          pedidos += 1
          return new HttpResponse(null, { status: 404 })
        }),
      )
      renderPage({ id: 99999999999 })
      expect(await screen.findByText('Esta unidad no existe')).toBeInTheDocument()
      expect(screen.queryByRole('button', { name: 'Reintentar' })).not.toBeInTheDocument()
      expect(pedidos).toBe(1)
    })

    it('un 403 se pide una sola vez, con el texto del servidor y sin Reintentar', async () => {
      const sink: FleetUnitDetailSink = {}
      server.use(fleetUnitDetailForbidden(sink))
      renderPage()
      expect(await screen.findByRole('alert')).toHaveTextContent('No tiene permisos para acceder a este recurso')
      expect(screen.queryByRole('button', { name: 'Reintentar' })).not.toBeInTheDocument()
      expect(sink.calls).toHaveLength(1)
    })

    it('un 403 sin detalle muestra el texto propio', async () => {
      server.use(fleetUnitDetailError(403))
      renderPage()
      expect(await screen.findByRole('alert')).toHaveTextContent('No tienes permiso para ver esta unidad.')
    })

    it('un 500 con detalle muestra el del servidor y ofrece Reintentar', async () => {
      server.use(fleetUnitDetailProblem(500, 'Detalle del servidor'))
      renderPage()
      expect(await screen.findByRole('alert')).toHaveTextContent('Detalle del servidor')
      expect(screen.getByRole('button', { name: 'Reintentar' })).toBeInTheDocument()
    })

    it('un 500 sin detalle muestra el texto propio y se pide dos veces', async () => {
      const sink: FleetUnitDetailSink = {}
      server.use(fleetUnitDetailError(500, sink))
      renderPage()
      expect(await screen.findByRole('alert')).toHaveTextContent('No se pudo cargar la unidad. Intenta de nuevo.')
      expect(sink.calls).toHaveLength(2)
    })

    it('Reintentar vuelve a pedir y muestra la unidad', async () => {
      const user = userEvent.setup()
      let pedidos = 0
      server.use(
        http.get(`${API}/fleet-units/:kind/:id`, () => {
          pedidos += 1
          if (pedidos <= 2) return HttpResponse.json({ status: 500 }, { status: 500 })
          return HttpResponse.json(fakeFleetUnitDetail())
        }),
      )
      renderPage()
      await user.click(await screen.findByRole('button', { name: 'Reintentar' }))
      expect(await screen.findByRole('heading', { level: 1, name: 'Tracto ZT1234' })).toBeInTheDocument()
      expect(pedidos).toBe(3)
    })

    it('una respuesta sin cuerpo se muestra como error y se reintenta como un 500', async () => {
      let pedidos = 0
      server.use(
        http.get(`${API}/fleet-units/:kind/:id`, () => {
          pedidos += 1
          return new HttpResponse(null, { status: 200 })
        }),
      )
      renderPage()
      expect(await screen.findByRole('alert')).toHaveTextContent('No se pudo cargar la unidad. Intenta de nuevo.')
      expect(screen.queryByRole('heading', { level: 1 })).not.toBeInTheDocument()
      expect(pedidos).toBe(2)
    })
  })

  // Cada elemento con su clase entera, hasta el fondo, en cada variante que el componente mira: cualquier clase o
  // elemento agregados, aunque sea solo en una de baja, una carreta o una sin marca, pueden contradecir la decisión.
  describe('el diseño', () => {
    const NOMBRE = '(%s, activa: %s, con placa oficial: %s, con viajes: %s, datos: %s)'
    const FICHA = 'mx-auto max-w-[860px] space-y-6 px-6 py-8'
    const vuelta = () => estructura(dibujar(<BackLink to={FLEET_BASE}>Volver a Flota</BackLink>))

    it.each(VARIANTES)(`la ficha mide lo mismo que las otras fichas ${NOMBRE}`, async (...v) => {
      const { container } = await abrir(variante(...v))
      const ficha = container.firstElementChild as HTMLElement
      expect(ficha.className).toBe(FICHA)
      expect(estructura(ficha.firstElementChild as Element)).toEqual(vuelta())
    })

    it.each(VARIANTES)(
      `las insignias van al lado del título, con el tono de la lista, y Editar al final de la fila, con la baja o la reactivación a su lado ${NOMBRE}`,
      async (kind, isActive, hasOfficialPlate, conViajes, registro) => {
        await abrir(variante(kind, isActive, hasOfficialPlate, conViajes, registro))
        expect(estructura(titulo().parentElement as HTMLElement)).toEqual(
          estructura(dibujar(filaDelTitulo(isActive, hasOfficialPlate))),
        )
      },
    )

    it.each(VARIANTES)(
      `cada línea bajo el título va en su renglón ${NOMBRE}`,
      async (kind, isActive, hasOfficialPlate, conViajes, registro) => {
        await abrir(variante(kind, isActive, hasOfficialPlate, conViajes, registro))
        const subtitulo = registro !== 'vacío' || kind === 'TRAILER'
        expect(estructura(cabecera())).toEqual(
          estructura(
            dibujar(
              <header className="border-b border-border pb-5">
                {filaDelTitulo(isActive, hasOfficialPlate)}
                {subtitulo && <p className="mt-1 break-words text-sm text-fg-muted">x</p>}
                {!isActive && <p className="mt-1 break-words text-sm text-fg-body">x</p>}
                {!hasOfficialPlate && <p className="mt-1 text-sm text-fg-body">x</p>}
              </header>,
            ),
          ),
        )
      },
    )

    it.each(VARIANTES)(
      `la vuelta arriba, después la cabecera, las tarjetas y el pie al final ${NOMBRE}`,
      async (kind, isActive, hasOfficialPlate, conViajes, registro) => {
        const { container } = await abrir(variante(kind, isActive, hasOfficialPlate, conViajes, registro))
        const ficha = container.firstElementChild as HTMLElement
        expect(Array.from(ficha.children).map((hijo) => hijo.tagName.toLowerCase())).toEqual([
          'a',
          'header',
          'section',
          ...(conViajes && kind !== 'ESCORT' ? ['section'] : []),
          'footer',
        ])
        expect(estructura(pie())).toEqual(['footer', 'text-xs text-fg-muted', [['p', null, []]]])
      },
    )

    it.each([
      [true, true],
      [true, false],
      [false, true],
      [false, false],
    ])('el pie, con o sin cada autor, lleva su clase (creada por: %s, modificada por: %s)', async (creada, modificada) => {
      await abrir(
        fakeFleetUnitDetail({ ...(creada ? {} : { createdBy: null }), ...(modificada ? {} : { updatedBy: null }) }),
      )
      expect(estructura(pie())).toEqual(['footer', 'text-xs text-fg-muted', [['p', null, []]]])
    })

    it.each(VARIANTES)(
      `desde 640 px, los datos van en una fila de cinco ${NOMBRE}`,
      async (kind, isActive, hasOfficialPlate, conViajes, registro) => {
        await abrir(variante(kind, isActive, hasOfficialPlate, conViajes, registro))
        const rotulosDelTipo =
          kind === 'TRAILER'
            ? ['Tipo', 'Placa', 'Tipo de carreta', 'Marca']
            : ['Tipo', 'Placa', 'Marca', 'Modelo', 'Año']
        // Solo la descripción ocupa más de una columna.
        expect(estructura(tarjeta('Datos de la unidad'))).toEqual(
          estructura(
            dibujar(
              <DetailCard title="Datos de la unidad" headingId="unidad-datos">
                <dl className="mt-4 grid grid-cols-2 gap-4 sm:grid-cols-5">
                  {rotulosDelTipo.map((rotulo) => (
                    <Field key={rotulo} label={rotulo} value="x" />
                  ))}
                  <Field label="Descripción" value="x" className="col-span-full break-words" />
                </dl>
              </DetailCard>,
            ),
          ),
        )
      },
    )

    const AVISO_ERROR = 'flex flex-col items-center gap-3 py-10 text-center'
    const ESTADOS: { estado: string; respuesta: () => HttpHandler; buscar: () => Promise<HTMLElement>; aviso: ReactElement }[] = [
      {
        estado: 'la carga',
        respuesta: () => http.get(`${API}/fleet-units/:kind/:id`, () => delay('infinite')),
        buscar: () => screen.findByLabelText('Cargando la unidad'),
        aviso: (
          <div className="flex justify-center py-10">
            <Spinner size={28} label="Cargando la unidad" className="text-accent" />
          </div>
        ),
      },
      {
        estado: 'no existe',
        respuesta: () => fleetUnitDetailNotFound(),
        buscar: () => screen.findByText('Esta unidad no existe'),
        aviso: (
          <EmptyState
            icon={Truck}
            title="Esta unidad no existe"
            description="Revisa el enlace o búscala en Flota."
            action={<Button variant="secondary">Volver a Flota</Button>}
          />
        ),
      },
      ...[
        ['sin permiso', () => fleetUnitDetailForbidden(), false],
        ['sin permiso ni detalle', () => fleetUnitDetailError(403), false],
        ['el error', () => fleetUnitDetailError(500), true],
        ['el error con detalle', () => fleetUnitDetailProblem(500, 'Detalle del servidor'), true],
      ].map(([estado, respuesta, reintentar]) => ({
        estado: estado as string,
        respuesta: respuesta as () => HttpHandler,
        buscar: () => screen.findByRole('alert'),
        aviso: (
          <div className={AVISO_ERROR}>
            <p className="text-sm text-fg-body">texto</p>
            {reintentar && <Button variant="secondary">Reintentar</Button>}
          </div>
        ),
      })),
    ]

    it.each(ESTADOS)('centrado en la misma ficha ($estado)', async ({ respuesta, buscar, aviso }) => {
      server.use(respuesta())
      const { container } = renderPage()
      await buscar()
      const ficha = container.firstElementChild as HTMLElement
      expect(ficha.className).toBe(FICHA)
      expect(Array.from(ficha.children).map(estructura)).toEqual([vuelta(), estructura(dibujar(aviso))])
    })

    it.each(
      CARGOS.flatMap((role) =>
        (['TRACTOR', 'TRAILER'] as const).flatMap((kind) =>
          [VIAJES, [VIAJES[1]]].map((viajes) => [role, kind, viajes.length, viajes] as const),
        ),
      ),
    )('un viaje por renglón, con el código y su insignia en la misma línea (%s, %s, viajes: %s)', async (role, kind, _cantidad, viajes) => {
      await abrir(fakeFleetUnitDetail({ ...fakeFleetUnitDetailOfKind(kind), activeServices: viajes }), { role })
      expect(estructura(tarjeta('Viajes en curso'))).toEqual(
        estructura(
          dibujar(
            <DetailCard title="Viajes en curso" headingId="unidad-viajes">
              <ul className="mt-2 divide-y divide-border">
                {viajes.map((viaje) => (
                  <li key={viaje.id} className="flex items-center gap-3 py-2 text-sm">
                    {role === 'finance_manager' ? (
                      <span className="font-medium text-fg">x</span>
                    ) : (
                      <a className={ENLACE_DEL_VIAJE}>x</a>
                    )}
                    <ServiceStatusBadge status={viaje.status} />
                  </li>
                ))}
              </ul>
            </DetailCard>,
          ),
        ),
      )
    })
  })

  describe('accesibilidad', () => {
    it('sin violaciones: activa, con viajes', async () => {
      const { container } = await abrir(fakeFleetUnitDetail({ activeServices: VIAJES }))
      expect(await axe(container)).toHaveNoViolations()
    })

    it('sin violaciones: con viajes en texto, como los ve el Jefe de Finanzas', async () => {
      const { container } = await abrir(fakeFleetUnitDetail({ activeServices: VIAJES }), { role: 'finance_manager' })
      expect(await axe(container)).toHaveNoViolations()
    })

    it('sin violaciones: de baja y sin placa oficial', async () => {
      const { container } = await abrir(
        fakeFleetUnitDetail({
          ...CARRETA,
          plate: 'ZQAAAA',
          hasOfficialPlate: false,
          isActive: false,
          deactivationReason: 'Vendida',
          deactivatedAt: '2026-11-21T02:00:00Z',
        }),
      )
      expect(await axe(container)).toHaveNoViolations()
    })

    it('sin violaciones: no existe', async () => {
      server.use(fleetUnitDetailNotFound())
      const { container } = renderPage()
      await screen.findByText('Esta unidad no existe')
      expect(await axe(container)).toHaveNoViolations()
    })

    it('sin violaciones: error', async () => {
      server.use(fleetUnitDetailError(500))
      const { container } = renderPage()
      await screen.findByRole('alert')
      expect(await axe(container)).toHaveNoViolations()
    })
  })
})
