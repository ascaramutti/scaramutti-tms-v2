import { afterEach, describe, expect, it, vi } from 'vitest'
import { act, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { createMemoryRouter, Link, RouterProvider } from 'react-router-dom'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { delay, http, HttpResponse } from 'msw'
import { axe } from 'vitest-axe'
import { FleetListPage, SEARCH_DEBOUNCE_MS } from './FleetListPage'
import { FLEET_BASE, fleetUnitCreatePath, fleetUnitDetailPath } from '../../../shared/paths'
import { server } from '../../../test/mocks/server'
import { fakeFleetUnit, fleetUnitsByFilter } from '../../../test/mocks/handlers/shared-catalogs'
import type { ProductsCaptureSink } from '../../../test/mocks/handlers/warehouse'
import type { FleetUnitResponse } from '../../../api'

const API = 'http://localhost:8080/api/v1'
const RAYA = '\u2014'
const DESPUES_DEL_REBOTE = SEARCH_DEBOUNCE_MS + 150
// Los filtros se eligen por la etiqueta visible: por valor, una etiqueta cruzada con otro valor pasaría.
const TIPO = { TRACTOR: 'Tractos', TRAILER: 'Carretas', ESCORT: 'Escoltas' } as const
const ESTADO = { active: 'Activas', inactive: 'De baja', all: 'Todas' } as const

const TRACTO = fakeFleetUnit({
  kind: 'TRACTOR',
  id: 5,
  plate: 'ZT1234',
  brand: 'Volvo',
  model: 'FH',
  year: 2019,
  detail: 'brazo grúa',
  trailerFamily: null,
  isActive: true,
})
const CAMACUNA = fakeFleetUnit({
  kind: 'TRAILER',
  id: 9,
  plate: 'ZC2345',
  brand: 'Randon',
  model: null,
  year: null,
  detail: 'c/ motor 45',
  trailerFamily: 'CAMACUNA',
  isActive: true,
})
const MODULAR = fakeFleetUnit({
  kind: 'TRAILER',
  id: 11,
  plate: 'ZQAAAA',
  hasOfficialPlate: false,
  brand: null,
  model: null,
  year: null,
  detail: null,
  trailerFamily: 'MODULAR',
  isActive: true,
})
const ESCOLTA = fakeFleetUnit({
  kind: 'ESCORT',
  id: 3,
  plate: 'ZE9876',
  brand: 'Toyota',
  model: 'Hilux',
  year: 2021,
  detail: null,
  trailerFamily: null,
  isActive: false,
})

function newQueryClient() {
  // La frescura de la aplicación: sin ella, una lista que perdiera la suya pasaría por fresca igual.
  return new QueryClient({ defaultOptions: { queries: { retry: false, retryDelay: 0, staleTime: 30_000 } } })
}

function renderPage(queryClient = newQueryClient()) {
  const router = createMemoryRouter(
    [
      { path: FLEET_BASE, element: <FleetListPage /> },
      { path: '/otra', element: <Link to={FLEET_BASE}>Volver</Link> },
      { path: `${FLEET_BASE}/:tipo/:id`, element: <p>Ficha de la unidad</p> },
      { path: fleetUnitCreatePath(), element: <p>Alta de una unidad</p> },
    ],
    { initialEntries: [FLEET_BASE] },
  )
  const vista = render(
    <QueryClientProvider client={queryClient}>
      <RouterProvider router={router} />
    </QueryClientProvider>,
  )
  return { ...vista, router }
}

/** Atiende la lista con un filtro como el del backend y devuelve los pedidos que vio. */
function flota(units: FleetUnitResponse[]) {
  const sink: ProductsCaptureSink = {}
  server.use(fleetUnitsByFilter(units, sink))
  return sink
}

function fleetProblem(status: number, body: Record<string, unknown>) {
  let pedidos = 0
  server.use(
    http.get(`${API}/fleet-units`, () => {
      pedidos += 1
      return HttpResponse.json(body, { status, headers: { 'Content-Type': 'application/problem+json' } })
    }),
  )
  return () => pedidos
}

function campo() {
  return screen.getByLabelText(/^buscar$/i)
}

function selectTipo() {
  return screen.getByLabelText(/^tipo$/i)
}

function selectEstado() {
  return screen.getByLabelText(/^estado$/i)
}

function regionViva(container: HTMLElement) {
  return container.querySelector('p[aria-live="polite"]') as HTMLElement
}

function filas(): HTMLTableRowElement[] {
  return Array.from(document.querySelectorAll('tbody tr'))
}

function celdas(fila: HTMLTableRowElement): string[] {
  return Array.from(fila.querySelectorAll('td')).map((celda) => celda.textContent ?? '')
}

function filaDe(placa: string): HTMLTableRowElement {
  const fila = filas().find((candidata) => candidata.querySelectorAll('td')[1]?.textContent?.startsWith(placa))
  if (!fila) throw new Error(`sin fila para ${placa}`)
  return fila
}

async function esperarFilas(n: number) {
  await waitFor(() => expect(filas()).toHaveLength(n))
}

async function esperarElRebote() {
  await act(async () => {
    await new Promise((resolve) => setTimeout(resolve, DESPUES_DEL_REBOTE))
  })
}

function conQ(sink: ProductsCaptureSink) {
  return (sink.calls ?? []).filter((pedido) => pedido.has('q'))
}

afterEach(() => {
  vi.restoreAllMocks()
})

describe('FleetListPage', () => {
  describe('lo que muestra', () => {
    it('muestra el título y la tabla con su nombre', async () => {
      flota([TRACTO])
      renderPage()
      expect(screen.getByRole('heading', { level: 1, name: /^flota$/i })).toBeInTheDocument()
      await esperarFilas(1)
      expect(screen.getByRole('table', { name: 'Unidades de la flota' })).toBeInTheDocument()
    })

    it('mientras pide la lista muestra la carga', async () => {
      server.use(
        http.get(`${API}/fleet-units`, async () => {
          await delay('infinite')
          return HttpResponse.json([])
        }),
      )
      renderPage()
      expect(await screen.findByLabelText('Cargando la flota')).toBeInTheDocument()
    })

    it('las columnas son Tipo, Placa, Descripción y Estado, en ese orden', async () => {
      flota([TRACTO])
      renderPage()
      await esperarFilas(1)
      expect(screen.getAllByRole('columnheader').map((columna) => columna.textContent)).toEqual([
        'Tipo',
        'Placa',
        'Descripción',
        'Estado',
      ])
    })

    it('cada fila muestra tipo, placa, descripción y estado', async () => {
      const user = userEvent.setup()
      flota([TRACTO, CAMACUNA, ESCOLTA])
      renderPage()
      await esperarFilas(2)
      await user.selectOptions(selectEstado(), 'Todas')
      await esperarFilas(3)
      expect(filas().map(celdas)).toEqual([
        ['Tracto', 'ZT1234', 'Volvo FH · 2019 · brazo grúa', 'Activa'],
        ['Carreta', 'ZC2345', 'Camacuna · c/ motor 45 · Randon', 'Activa'],
        ['Escolta', 'ZE9876', 'Toyota Hilux · 2021', 'De baja'],
      ])
    })

    it('las filas salen en el orden del servidor', async () => {
      // Un orden que no sigue placa, id, tipo ni estado: cualquier orden propio de la pantalla se notaría.
      const user = userEvent.setup()
      flota([TRACTO, CAMACUNA, ESCOLTA, fakeFleetUnit({ ...MODULAR, hasOfficialPlate: true })])
      renderPage()
      await esperarFilas(3)
      await user.selectOptions(selectEstado(), 'Todas')
      await esperarFilas(4)
      expect(filas().map((fila) => celdas(fila)[1])).toEqual(['ZT1234', 'ZC2345', 'ZE9876', 'ZQAAAA'])
    })

    it('en un tracto la columna junta marca, modelo, año y descripción', async () => {
      flota([TRACTO])
      renderPage()
      await esperarFilas(1)
      expect(celdas(filaDe('ZT1234'))[2]).toBe('Volvo FH · 2019 · brazo grúa')
    })

    it('en una carreta la columna junta tipo de carreta, descripción y marca', async () => {
      flota([CAMACUNA])
      renderPage()
      await esperarFilas(1)
      expect(celdas(filaDe('ZC2345'))[2]).toBe('Camacuna · c/ motor 45 · Randon')
    })

    it('sin nada que mostrar, la descripción es una raya', async () => {
      flota([fakeFleetUnit({ ...TRACTO, plate: 'ZT4321', brand: null, model: null, year: null, detail: null })])
      renderPage()
      await esperarFilas(1)
      expect(celdas(filaDe('ZT4321'))[2]).toBe(RAYA)
    })

    it('la placa se muestra tal como llega, sin guion', async () => {
      flota([TRACTO])
      renderPage()
      await esperarFilas(1)
      expect(within(filaDe('ZT1234')).getByText('ZT1234')).toBeInTheDocument()
      expect(screen.queryByText(/ZT-1234/)).not.toBeInTheDocument()
    })

    it('una unidad sin placa oficial muestra la insignia junto a la placa', async () => {
      flota([MODULAR])
      renderPage()
      await esperarFilas(1)
      const placa = filaDe('ZQAAAA').querySelectorAll('td')[1]
      expect(within(placa).getByText('ZQAAAA')).toBeInTheDocument()
      expect(within(placa).getByText('Sin placa oficial')).toBeInTheDocument()
    })

    it('una unidad con placa oficial no lleva insignia', async () => {
      flota([TRACTO])
      renderPage()
      await esperarFilas(1)
      expect(screen.queryByText('Sin placa oficial')).not.toBeInTheDocument()
    })

    /** El campo y la placa se cruzan: la insignia tiene que seguir al campo en las dos direcciones. */
    it('la insignia sale de hasOfficialPlate y no de la placa', async () => {
      flota([
        fakeFleetUnit({ ...TRACTO, id: 21, plate: 'ZQBBBB', hasOfficialPlate: true }),
        fakeFleetUnit({ ...TRACTO, id: 22, plate: 'ZD5678', hasOfficialPlate: false }),
      ])
      renderPage()
      await esperarFilas(2)
      expect(within(filaDe('ZQBBBB')).queryByText('Sin placa oficial')).not.toBeInTheDocument()
      expect(within(filaDe('ZD5678')).getByText('Sin placa oficial')).toBeInTheDocument()
    })

    it('la descripción se ve como texto: un img escrito no crea ningún elemento', async () => {
      const escrito = '<img src=x onerror=alert(1)>'
      flota([fakeFleetUnit({ ...TRACTO, brand: null, model: null, year: null, detail: escrito })])
      const { container } = renderPage()
      await esperarFilas(1)
      expect(screen.getByText(escrito)).toBeInTheDocument()
      expect(container.querySelector('img')).toBeNull()
    })

    it('un tracto y una carreta con el mismo id no repiten clave', async () => {
      const errores = vi.spyOn(console, 'error').mockImplementation(() => {})
      flota([TRACTO, fakeFleetUnit({ ...CAMACUNA, id: TRACTO.id })])
      renderPage()
      await esperarFilas(2)
      expect(errores.mock.calls.flat().join(' ')).not.toMatch(/same key/i)
    })

    it('sin unidades en el filtro dice que no hay con este filtro', async () => {
      flota([])
      renderPage()
      expect(await screen.findByText('No hay unidades con este filtro')).toBeInTheDocument()
      expect(screen.queryByText(/revisa la escritura/i)).not.toBeInTheDocument()
    })

    it('sin coincidencias en una búsqueda lo dice con su texto y su consejo', async () => {
      const user = userEvent.setup()
      server.use(
        http.get(`${API}/fleet-units`, ({ request }) =>
          HttpResponse.json(new URL(request.url).searchParams.has('q') ? [] : [TRACTO]),
        ),
      )
      renderPage()
      await esperarFilas(1)
      await user.type(campo(), 'zzzz')
      expect(await screen.findByText('No encontramos unidades con esa búsqueda')).toBeInTheDocument()
      expect(screen.getByText('Revisa la escritura, prueba con menos palabras o cambia el filtro.')).toBeInTheDocument()
      expect(screen.queryByText('No hay unidades con este filtro')).not.toBeInTheDocument()
    })

    it('con 1 o 2 caracteres escritos, un vacío es del filtro y no de una búsqueda', async () => {
      const user = userEvent.setup()
      flota([])
      renderPage()
      await screen.findByText('No hay unidades con este filtro')
      await user.type(campo(), 'ca')
      await esperarElRebote()
      expect(screen.getByText('No hay unidades con este filtro')).toBeInTheDocument()
      expect(screen.queryByText('No encontramos unidades con esa búsqueda')).not.toBeInTheDocument()
      expect(screen.queryByText(/revisa la escritura/i)).not.toBeInTheDocument()
    })

    it('ofrece crear una unidad y nada más: un solo enlace, al alta, y ningún botón aparte de las filas', async () => {
      flota([TRACTO, CAMACUNA])
      renderPage()
      await esperarFilas(2)
      expect(screen.getAllByRole('link')).toEqual([screen.getByRole('link', { name: 'Nueva unidad' })])
      expect(screen.getByRole('link', { name: 'Nueva unidad' })).toHaveAttribute('href', fleetUnitCreatePath())
      expect(screen.queryAllByRole('button')).toEqual(filas())
    })

    it('"Nueva unidad" lleva al alta', async () => {
      const user = userEvent.setup()
      flota([TRACTO])
      const { router } = renderPage()
      await esperarFilas(1)
      await user.click(screen.getByRole('link', { name: 'Nueva unidad' }))
      expect(router.state.location.pathname).toBe(fleetUnitCreatePath())
    })
  })

  describe('la ficha desde la lista', () => {
    it('el clic en una fila abre la ficha de esa unidad, por su tipo y su id', async () => {
      const user = userEvent.setup()
      // El mismo id en dos tipos: abrir por el id solo llevaría a la otra.
      flota([TRACTO, fakeFleetUnit({ ...CAMACUNA, id: TRACTO.id })])
      const { router } = renderPage()
      await esperarFilas(2)
      await user.click(filaDe('ZC2345'))
      expect(router.state.location.pathname).toBe(fleetUnitDetailPath('TRAILER', TRACTO.id))
    })

    it('Enter sobre una fila también la abre', async () => {
      const user = userEvent.setup()
      flota([ESCOLTA])
      const { router } = renderPage()
      await user.selectOptions(selectEstado(), ESTADO.all)
      await esperarFilas(1)
      filaDe('ZE9876').focus()
      await user.keyboard('{Enter}')
      expect(router.state.location.pathname).toBe(fleetUnitDetailPath('ESCORT', ESCOLTA.id))
    })

    it('el nombre de cada fila dice lo que dicen sus celdas', async () => {
      const user = userEvent.setup()
      const sinNada = fakeFleetUnit({ ...TRACTO, id: 8, plate: 'ZT4321', brand: null, model: null, year: null, detail: null })
      flota([TRACTO, MODULAR, ESCOLTA, sinNada])
      renderPage()
      await esperarFilas(3)
      await user.selectOptions(selectEstado(), ESTADO.all)
      await esperarFilas(4)
      expect(filas().map((fila) => fila.getAttribute('aria-label'))).toEqual([
        'Ver la ficha de Tracto ZT1234, Volvo FH · 2019 · brazo grúa, activa',
        'Ver la ficha de Carreta ZQAAAA, sin placa oficial, Modular, activa',
        'Ver la ficha de Escolta ZE9876, Toyota Hilux · 2021, de baja',
        'Ver la ficha de Tracto ZT4321, sin descripción, activa',
      ])
    })
  })

  describe('la búsqueda', () => {
    it('al abrir pide las activas de los tres tipos, sin búsqueda', async () => {
      const sink = flota([TRACTO])
      renderPage()
      await esperarFilas(1)
      expect(sink.calls).toHaveLength(1)
      expect(sink.params?.get('isActive')).toBe('true')
      expect(sink.params?.has('kind')).toBe(false)
      expect(sink.params?.has('q')).toBe(false)
    })

    it.each(['c', 'ca'])('con %j no pide y muestra la pista', async (texto) => {
      const user = userEvent.setup()
      const sink = flota([TRACTO])
      renderPage()
      await esperarFilas(1)
      await user.type(campo(), texto)
      await esperarElRebote()
      expect(conQ(sink)).toEqual([])
      expect(screen.getByText('Ingresa al menos 3 caracteres para buscar.')).toBeInTheDocument()
      // La lista del filtro sigue a la vista mientras tanto.
      expect(filas()).toHaveLength(1)
    })

    it.each([' ca ', '  c'])('los espacios de los bordes no cuentan para el mínimo: %j', async (texto) => {
      const user = userEvent.setup()
      const sink = flota([TRACTO])
      renderPage()
      await esperarFilas(1)
      await user.type(campo(), texto)
      await esperarElRebote()
      expect(conQ(sink)).toEqual([])
      expect(screen.getByText('Ingresa al menos 3 caracteres para buscar.')).toBeInTheDocument()
    })

    it.each(['  ', '   '])('solo espacios es sin búsqueda: %j', async (texto) => {
      const user = userEvent.setup()
      const sink = flota([TRACTO])
      renderPage()
      await esperarFilas(1)
      await user.type(campo(), texto)
      await esperarElRebote()
      expect(conQ(sink)).toEqual([])
      expect(screen.queryByText('Ingresa al menos 3 caracteres para buscar.')).not.toBeInTheDocument()
      expect(filas()).toHaveLength(1)
    })

    it('desde 3 caracteres pide con q', async () => {
      const user = userEvent.setup()
      const sink = flota([TRACTO])
      renderPage()
      await esperarFilas(1)
      await user.type(campo(), 'cam')
      await waitFor(() => expect(conQ(sink).map((pedido) => pedido.get('q'))).toEqual(['cam']))
    })

    it('q viaja tal como se escribió, con los espacios de los bordes', async () => {
      const user = userEvent.setup()
      const sink = flota([TRACTO])
      renderPage()
      await esperarFilas(1)
      await user.type(campo(), ' camacuna ')
      await waitFor(() => expect(conQ(sink).map((pedido) => pedido.get('q'))).toEqual([' camacuna ']))
    })

    it('camacuna motor viaja en q con su espacio, en un solo pedido', async () => {
      const user = userEvent.setup({ delay: SEARCH_DEBOUNCE_MS / 2 })
      const sink = flota([CAMACUNA])
      renderPage()
      await esperarFilas(1)
      await user.type(campo(), 'camacuna motor')
      await esperarElRebote()
      expect(conQ(sink).map((pedido) => pedido.get('q'))).toEqual(['camacuna motor'])
    })

    it('camacuna con motor viaja tal cual: la pantalla no quita con', async () => {
      const user = userEvent.setup()
      const sink = flota([CAMACUNA])
      renderPage()
      await esperarFilas(1)
      await user.type(campo(), 'camacuna con motor')
      await waitFor(() => expect(conQ(sink).at(-1)?.get('q')).toBe('camacuna con motor'))
    })

    it('muestra todo lo que responde el servidor, sin filtrar por su cuenta', async () => {
      const user = userEvent.setup()
      // El handler ignora q: el tracto no dice "camacuna" y tiene que verse igual.
      const sink = flota([TRACTO, CAMACUNA])
      renderPage()
      await esperarFilas(2)
      await user.type(campo(), 'camacuna motor')
      await waitFor(() => expect(conQ(sink)).toHaveLength(1))
      await esperarFilas(2)
      expect(filas().map((fila) => celdas(fila)[1])).toEqual(['ZT1234', 'ZC2345'])
    })

    it('vaciar el campo vuelve a la lista del filtro', async () => {
      const user = userEvent.setup()
      const sink = flota([TRACTO])
      renderPage()
      await esperarFilas(1)
      await user.type(campo(), 'volvo')
      await waitFor(() => expect(conQ(sink)).toHaveLength(1))
      await user.clear(campo())
      await esperarElRebote()
      expect(campo()).toHaveValue('')
      await waitFor(() => expect(sink.params?.has('q')).toBe(false))
      expect(filas()).toHaveLength(1)
      expect(screen.queryByText('No encontramos unidades con esa búsqueda')).not.toBeInTheDocument()
    })

    it('cambiar un filtro vuelve a pedir con la misma búsqueda', async () => {
      const user = userEvent.setup()
      const sink = flota([CAMACUNA])
      renderPage()
      await esperarFilas(1)
      await user.type(campo(), 'camacuna')
      await waitFor(() => expect(conQ(sink)).toHaveLength(1))
      await user.selectOptions(selectTipo(), 'Carretas')
      await waitFor(() => expect(sink.params?.get('kind')).toBe('TRAILER'))
      expect(sink.params?.get('q')).toBe('camacuna')
    })

    it('tipo, estado y búsqueda viajan juntos en el mismo pedido', async () => {
      const user = userEvent.setup()
      const tractoDeBaja = fakeFleetUnit({ ...TRACTO, id: 7, plate: 'ZT1236', isActive: false })
      const sink = flota([TRACTO, tractoDeBaja, ESCOLTA])
      renderPage()
      await esperarFilas(1)
      await user.selectOptions(selectTipo(), 'Tractos')
      await user.selectOptions(selectEstado(), 'De baja')
      await user.type(campo(), 'volvo')
      await waitFor(() =>
        expect(Object.fromEntries(sink.params ?? new URLSearchParams())).toEqual({
          kind: 'TRACTOR',
          isActive: 'false',
          q: 'volvo',
        }),
      )
      await esperarFilas(1)
      expect(celdas(filas()[0])[1]).toBe('ZT1236')
    })

    it('cambiar un filtro con 1 o 2 caracteres escritos no pide con q', async () => {
      const user = userEvent.setup()
      const sink = flota([TRACTO])
      renderPage()
      await esperarFilas(1)
      await user.type(campo(), 'ca')
      await user.selectOptions(selectEstado(), 'Todas')
      await waitFor(() => expect(sink.calls).toHaveLength(2))
      await esperarElRebote()
      expect(conQ(sink)).toEqual([])
    })

    it('topea la búsqueda en 200 caracteres', () => {
      flota([])
      renderPage()
      expect(campo()).toHaveAttribute('maxlength', '200')
    })
  })

  describe('los filtros', () => {
    it('el tipo abre en Todos y ofrece Todos, Tractos, Carretas y Escoltas', async () => {
      flota([TRACTO])
      renderPage()
      expect(selectTipo()).toHaveValue('all')
      expect((selectTipo() as HTMLSelectElement).selectedOptions[0].textContent).toBe('Todos')
      expect(within(selectTipo()).getAllByRole('option').map((option) => option.textContent)).toEqual([
        'Todos',
        'Tractos',
        'Carretas',
        'Escoltas',
      ])
      await esperarFilas(1)
    })

    it('el estado abre en Activas y ofrece Activas, De baja y Todas', async () => {
      flota([TRACTO])
      renderPage()
      expect(selectEstado()).toHaveValue('active')
      expect((selectEstado() as HTMLSelectElement).selectedOptions[0].textContent).toBe('Activas')
      expect(within(selectEstado()).getAllByRole('option').map((option) => option.textContent)).toEqual([
        'Activas',
        'De baja',
        'Todas',
      ])
      await esperarFilas(1)
    })

    it.each([
      ['TRACTOR', 'ZT1234'],
      ['TRAILER', 'ZC2345'],
      ['ESCORT', 'ZE9876'],
    ] as const)('el tipo %s manda su kind y muestra solo ese tipo', async (kind, placa) => {
      const user = userEvent.setup()
      const sink = flota([TRACTO, CAMACUNA, fakeFleetUnit({ ...ESCOLTA, isActive: true })])
      renderPage()
      await esperarFilas(3)
      await user.selectOptions(selectTipo(), TIPO[kind])
      await waitFor(() => expect(sink.params?.get('kind')).toBe(kind))
      await esperarFilas(1)
      expect(celdas(filas()[0])[1]).toBe(placa)
    })

    it('volver a Todos no manda kind', async () => {
      const user = userEvent.setup()
      const sink = flota([TRACTO])
      renderPage()
      await esperarFilas(1)
      await user.selectOptions(selectTipo(), 'Tractos')
      await waitFor(() => expect(sink.params?.get('kind')).toBe('TRACTOR'))
      await user.selectOptions(selectTipo(), 'Todos')
      // Vuelve a una entrada ya pedida: la frescura en 0 la pide de nuevo.
      await waitFor(() => expect(sink.calls).toHaveLength(3))
      expect(sink.params?.has('kind')).toBe(false)
    })

    it('De baja pide isActive=false y Todas no manda el parámetro', async () => {
      const user = userEvent.setup()
      const sink = flota([TRACTO, ESCOLTA])
      renderPage()
      await esperarFilas(1)
      await user.selectOptions(selectEstado(), 'De baja')
      await esperarFilas(1)
      expect(celdas(filas()[0])[1]).toBe('ZE9876')
      await user.selectOptions(selectEstado(), 'Todas')
      await esperarFilas(2)
      expect(sink.calls?.map((pedido) => pedido.get('isActive'))).toEqual(['true', 'false', null])
    })

    it('al volver a la pantalla la pide de nuevo', async () => {
      const user = userEvent.setup()
      const sink = flota([TRACTO])
      const { router } = renderPage()
      await esperarFilas(1)
      await act(() => router.navigate('/otra'))
      await user.click(screen.getByRole('link', { name: 'Volver' }))
      await waitFor(() => expect(sink.calls).toHaveLength(2))
    })

    it('al cambiar de filtro conserva las filas anteriores hasta la respuesta', async () => {
      const user = userEvent.setup()
      server.use(
        http.get(`${API}/fleet-units`, async ({ request }) => {
          if (new URL(request.url).searchParams.get('isActive') === 'false') await delay('infinite')
          return HttpResponse.json([TRACTO])
        }),
      )
      renderPage()
      await esperarFilas(1)
      await user.selectOptions(selectEstado(), 'De baja')
      await waitFor(() => expect(screen.getByRole('table').closest('[aria-busy]')).toHaveAttribute('aria-busy', 'true'))
      expect(screen.getByText('ZT1234')).toBeInTheDocument()
    })

    it('desde un vacío, cambiar de filtro muestra la carga y no el vacío', async () => {
      const user = userEvent.setup()
      server.use(
        http.get(`${API}/fleet-units`, async ({ request }) => {
          if (new URL(request.url).searchParams.get('isActive') === 'false') await delay('infinite')
          return HttpResponse.json([])
        }),
      )
      renderPage()
      await screen.findByText('No hay unidades con este filtro')
      await user.selectOptions(selectEstado(), 'De baja')
      expect(await screen.findByLabelText('Cargando la flota')).toBeInTheDocument()
      expect(screen.queryByText('No hay unidades con este filtro')).not.toBeInTheDocument()
    })

    it('un vacío que es la respuesta del filtro se queda a la vista mientras se vuelve a pedir', async () => {
      const user = userEvent.setup()
      let pedidos = 0
      server.use(
        http.get(`${API}/fleet-units`, async () => {
          pedidos += 1
          if (pedidos > 1) await delay('infinite')
          return HttpResponse.json([])
        }),
      )
      const { router } = renderPage()
      await screen.findByText('No hay unidades con este filtro')
      await act(() => router.navigate('/otra'))
      await user.click(screen.getByRole('link', { name: 'Volver' }))
      await waitFor(() => expect(pedidos).toBe(2))
      expect(screen.getByText('No hay unidades con este filtro')).toBeInTheDocument()
      expect(screen.queryByLabelText('Cargando la flota')).not.toBeInTheDocument()
    })
  })

  describe('los errores', () => {
    it('un error con detalle muestra el del servidor y Reintentar', async () => {
      fleetProblem(500, { status: 500, detail: 'El servidor no responde' })
      renderPage()
      const alerta = await screen.findByRole('alert')
      expect(within(alerta).getByText('El servidor no responde')).toBeInTheDocument()
      expect(within(alerta).getByRole('button', { name: 'Reintentar' })).toBeInTheDocument()
    })

    it('un 500 sin detalle muestra el texto propio y se pide dos veces', async () => {
      const pedidos = fleetProblem(500, { status: 500 })
      renderPage()
      expect(await screen.findByText('No se pudo cargar la flota. Intenta de nuevo.')).toBeInTheDocument()
      expect(pedidos()).toBe(2)
    })

    it('un 403 se pide una sola vez, con su texto y sin Reintentar', async () => {
      const pedidos = fleetProblem(403, { status: 403, code: 'COM-003' })
      renderPage()
      expect(await screen.findByText('No tienes permiso para ver la flota.')).toBeInTheDocument()
      expect(screen.queryByRole('button', { name: 'Reintentar' })).not.toBeInTheDocument()
      expect(pedidos()).toBe(1)
    })

    it('Reintentar vuelve a pedir y muestra las filas', async () => {
      const user = userEvent.setup()
      let pedidos = 0
      server.use(
        http.get(`${API}/fleet-units`, () => {
          pedidos += 1
          if (pedidos <= 2) return HttpResponse.json({ status: 500 }, { status: 500 })
          return HttpResponse.json([TRACTO])
        }),
      )
      renderPage()
      await user.click(await screen.findByRole('button', { name: 'Reintentar' }))
      await esperarFilas(1)
      expect(pedidos).toBe(3)
    })

    it('una respuesta sin cuerpo se muestra como error', async () => {
      server.use(http.get(`${API}/fleet-units`, () => new HttpResponse(null, { status: 200 })))
      renderPage()
      expect(await screen.findByRole('alert')).toBeInTheDocument()
      expect(screen.queryByText('No hay unidades con este filtro')).not.toBeInTheDocument()
    })

    it('un error no se muestra como vacío', async () => {
      fleetProblem(500, { status: 500 })
      renderPage()
      await screen.findByRole('alert')
      expect(screen.queryByText('No hay unidades con este filtro')).not.toBeInTheDocument()
      expect(screen.queryByText('No encontramos unidades con esa búsqueda')).not.toBeInTheDocument()
    })

    it('si falla al volver a pedir la misma lista, las filas quedan con el aviso', async () => {
      const user = userEvent.setup()
      flota([TRACTO])
      const { router } = renderPage()
      await esperarFilas(1)
      await act(() => router.navigate('/otra'))
      fleetProblem(500, { status: 500, detail: 'El servidor no responde' })
      await user.click(screen.getByRole('link', { name: 'Volver' }))
      expect(await screen.findByRole('alert')).toHaveTextContent('El servidor no responde')
      expect(screen.getByText('ZT1234')).toBeInTheDocument()
      expect(screen.getByRole('button', { name: 'Reintentar' })).toBeInTheDocument()
    })

    it('si falla otro filtro, no queda la lista anterior', async () => {
      const user = userEvent.setup()
      server.use(
        http.get(`${API}/fleet-units`, ({ request }) => {
          if (new URL(request.url).searchParams.get('isActive') === 'false') {
            return HttpResponse.json({ status: 500 }, { status: 500 })
          }
          return HttpResponse.json([TRACTO])
        }),
      )
      renderPage()
      await esperarFilas(1)
      await user.selectOptions(selectEstado(), 'De baja')
      expect(await screen.findByRole('alert')).toBeInTheDocument()
      expect(screen.queryByText('ZT1234')).not.toBeInTheDocument()
    })
  })

  describe('accesibilidad', () => {
    it('el campo y los dos filtros tienen su etiqueta', () => {
      flota([])
      renderPage()
      expect(campo()).toHaveAttribute('type', 'search')
      expect(selectTipo().tagName).toBe('SELECT')
      expect(selectEstado().tagName).toBe('SELECT')
    })

    it('la pista se asocia al campo solo mientras aplica', async () => {
      const user = userEvent.setup()
      flota([TRACTO])
      renderPage()
      await esperarFilas(1)
      expect(campo()).toHaveAccessibleDescription('Placa, descripción, tipo de carreta, marca o modelo')
      await user.type(campo(), 'ca')
      expect(campo()).toHaveAccessibleDescription('Ingresa al menos 3 caracteres para buscar.')
      await user.type(campo(), 'm')
      expect(campo()).toHaveAccessibleDescription('Placa, descripción, tipo de carreta, marca o modelo')
      expect(screen.queryByText('Ingresa al menos 3 caracteres para buscar.')).not.toBeInTheDocument()
    })

    it.each([
      ['active', [TRACTO], '1 unidad activa'],
      ['active', [TRACTO, CAMACUNA], '2 unidades activas'],
      ['active', [], 'Sin unidades activas'],
      ['inactive', [ESCOLTA], '1 unidad de baja'],
      ['inactive', [], 'Sin unidades de baja'],
      ['all', [TRACTO, ESCOLTA], '2 unidades'],
      ['all', [], 'Sin resultados'],
    ] as const)('con el estado %s, el conteo dice el texto exacto', async (estado, unidades, esperado) => {
      const user = userEvent.setup()
      flota([...unidades])
      const { container } = renderPage()
      if (estado !== 'active') await user.selectOptions(selectEstado(), ESTADO[estado])
      await waitFor(() => expect(regionViva(container).textContent).toBe(esperado))
    })

    it.each([
      ['TRACTOR', 'active', [TRACTO], '1 tracto activo'],
      ['TRACTOR', 'active', [TRACTO, fakeFleetUnit({ ...TRACTO, id: 6, plate: 'ZT1235' })], '2 tractos activos'],
      ['TRACTOR', 'active', [], 'Sin tractos activos'],
      ['TRAILER', 'active', [CAMACUNA], '1 carreta activa'],
      ['ESCORT', 'inactive', [ESCOLTA], '1 escolta de baja'],
      ['ESCORT', 'active', [fakeFleetUnit({ ...ESCOLTA, isActive: true })], '1 escolta activa'],
      [
        'ESCORT',
        'active',
        [fakeFleetUnit({ ...ESCOLTA, isActive: true }), fakeFleetUnit({ ...ESCOLTA, id: 4, plate: 'ZE9877', isActive: true })],
        '2 escoltas activas',
      ],
      ['TRAILER', 'all', [], 'Sin carretas'],
    ] as const)('con el tipo %s y el estado %s, el conteo nombra el tipo', async (kind, estado, unidades, esperado) => {
      const user = userEvent.setup()
      flota([...unidades])
      const { container } = renderPage()
      await user.selectOptions(selectTipo(), TIPO[kind])
      if (estado !== 'active') await user.selectOptions(selectEstado(), ESTADO[estado])
      await waitFor(() => expect(regionViva(container).textContent).toBe(esperado))
    })

    it('cambiar de tipo con el mismo conteo cambia el anuncio', async () => {
      const user = userEvent.setup()
      flota([TRACTO, CAMACUNA])
      const { container } = renderPage()
      await user.selectOptions(selectTipo(), 'Tractos')
      await waitFor(() => expect(regionViva(container).textContent).toBe('1 tracto activo'))
      await user.selectOptions(selectTipo(), 'Carretas')
      await waitFor(() => expect(regionViva(container).textContent).toBe('1 carreta activa'))
    })

    it('la región viva está montada desde que abre y es siempre el mismo nodo', async () => {
      flota([TRACTO])
      const { container } = renderPage()
      const region = regionViva(container)
      expect(region).toBeInTheDocument()
      expect(region.textContent).toBe('')
      await waitFor(() => expect(region.textContent).toBe('1 unidad activa'))
      expect(regionViva(container)).toBe(region)
    })

    it('la región calla mientras las filas son las del filtro anterior', async () => {
      const user = userEvent.setup()
      server.use(
        http.get(`${API}/fleet-units`, async ({ request }) => {
          if (new URL(request.url).searchParams.get('isActive') === 'false') await delay('infinite')
          return HttpResponse.json([TRACTO])
        }),
      )
      const { container } = renderPage()
      await waitFor(() => expect(regionViva(container).textContent).toBe('1 unidad activa'))
      await user.selectOptions(selectEstado(), 'De baja')
      await waitFor(() => expect(regionViva(container).textContent).toBe(''))
      expect(screen.getByText('ZT1234')).toBeInTheDocument()
    })

    it('la región calla con un error', async () => {
      fleetProblem(500, { status: 500 })
      const { container } = renderPage()
      await screen.findByRole('alert')
      expect(regionViva(container).textContent).toBe('')
    })

    it('con filas, la insignia y una de baja, sin violaciones', async () => {
      const user = userEvent.setup()
      flota([TRACTO, MODULAR, ESCOLTA])
      const { container } = renderPage()
      await esperarFilas(2)
      await user.selectOptions(selectEstado(), 'Todas')
      await esperarFilas(3)
      expect(await axe(container)).toHaveNoViolations()
    })

    it('con el vacío del filtro, sin violaciones', async () => {
      flota([])
      const { container } = renderPage()
      await screen.findByText('No hay unidades con este filtro')
      expect(await axe(container)).toHaveNoViolations()
    })

    it('con el vacío de una búsqueda, sin violaciones', async () => {
      const user = userEvent.setup()
      flota([])
      const { container } = renderPage()
      await user.type(campo(), 'zzzz')
      await screen.findByText('No encontramos unidades con esa búsqueda')
      expect(await axe(container)).toHaveNoViolations()
    })

    it('con la pista del mínimo, sin violaciones', async () => {
      const user = userEvent.setup()
      flota([TRACTO])
      const { container } = renderPage()
      await esperarFilas(1)
      await user.type(campo(), 'zz')
      expect(screen.getByText('Ingresa al menos 3 caracteres para buscar.')).toBeInTheDocument()
      expect(await axe(container)).toHaveNoViolations()
    })

    it('con el error, sin violaciones', async () => {
      fleetProblem(500, { status: 500 })
      const { container } = renderPage()
      await screen.findByRole('alert')
      expect(await axe(container)).toHaveNoViolations()
    })
  })

  describe('el diseño', () => {
    it('la pantalla tiene el ancho de las demás listas', async () => {
      flota([TRACTO])
      const { container } = renderPage()
      await esperarFilas(1)
      expect(container.firstElementChild).toHaveClass('mx-auto', 'max-w-[1024px]')
    })

    it('la descripción larga se corta a la vista y queda entera en la celda', async () => {
      const larga = 'brazo grúa '.repeat(9) + 'final'
      flota([fakeFleetUnit({ ...TRACTO, brand: null, model: null, year: null, detail: larga })])
      renderPage()
      await esperarFilas(1)
      const celda = filaDe('ZT1234').querySelectorAll('td')[2]
      expect(celda).toHaveClass('w-full', 'max-w-0')
      expect(celda.firstElementChild).toHaveClass('block', 'truncate')
      expect(celda.textContent).toBe(larga)
      expect(celda).not.toHaveAttribute('aria-hidden')
    })

    it('tipo, placa y estado no se parten', async () => {
      flota([TRACTO])
      renderPage()
      await esperarFilas(1)
      const [tipo, placa, , estado] = Array.from(filaDe('ZT1234').querySelectorAll('td'))
      for (const celda of [tipo, placa, estado]) expect(celda).toHaveClass('whitespace-nowrap')
    })

    it('Activa va en el tono de éxito y De baja no', async () => {
      const user = userEvent.setup()
      flota([TRACTO, ESCOLTA])
      renderPage()
      await esperarFilas(1)
      await user.selectOptions(selectEstado(), 'Todas')
      await esperarFilas(2)
      expect(within(filaDe('ZT1234')).getByText('Activa')).toHaveClass('bg-success-soft')
      expect(within(filaDe('ZE9876')).getByText('De baja')).toHaveClass('bg-surface-muted')
      expect(within(filaDe('ZE9876')).getByText('De baja')).not.toHaveClass('bg-success-soft')
    })

    it('Sin placa oficial va en el tono informativo con borde', async () => {
      flota([MODULAR])
      renderPage()
      await esperarFilas(1)
      expect(screen.getByText('Sin placa oficial')).toHaveClass('bg-accent-soft-strong', 'border-accent-border')
    })

    it('Buscar, Tipo y Estado van en una fila, con la pista abajo y el conteo a la derecha', async () => {
      flota([TRACTO])
      const { container } = renderPage()
      await esperarFilas(1)
      const grilla = campo().closest('.grid') as HTMLElement
      expect(grilla).toHaveClass('sm:grid-cols-[1fr_12rem_12rem]')
      // El texto escrito empieza después de la lupa.
      expect(campo()).toHaveClass('pl-9')
      expect(campo().parentElement?.querySelector('svg.lucide-search')).not.toBeNull()
      expect(regionViva(container)).toHaveClass('sm:col-span-2', 'sm:text-right')
      const orden = [campo(), selectTipo(), selectEstado(), screen.getByText(/^Placa, descripción/), regionViva(container)]
      for (let i = 1; i < orden.length; i += 1) {
        expect(orden[i - 1].compareDocumentPosition(orden[i]) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy()
      }
    })

    it('va en una sola página, sin pie de paginación', async () => {
      flota([TRACTO, CAMACUNA])
      renderPage()
      await esperarFilas(2)
      expect(screen.queryByText(/mostrando/i)).not.toBeInTheDocument()
    })
  })
})
