import { afterEach, describe, expect, it, vi } from 'vitest'
import { fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { createMemoryRouter, RouterProvider } from 'react-router-dom'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { toast } from 'sonner'
import { axe } from 'vitest-axe'
import { FleetUnitCreatePage } from './FleetUnitCreatePage'
import { FleetUnitCreateForm } from '../components/FleetUnitCreateForm'
import { FLEET_BASE, fleetUnitCreatePath, fleetUnitDetailPath } from '../../../shared/paths'
import { sharedCatalogKeys } from '../../../shared/catalogs/queryKeys'
import { server } from '../../../test/mocks/server'
import {
  createFleetUnitCapture,
  createFleetUnitNetworkError,
  createFleetUnitProblem,
  fakeFleetUnitDetail,
  type FleetUnitCreateSink,
} from '../../../test/mocks/handlers/fleet'
import { operationsKeys } from '../../operations/queryKeys'
import { warehouseKeys } from '../../warehouse/queryKeys'
import { fleetKeys } from '../queryKeys'
import { currentYearInLima } from '../schemas/fleetUnit.schema'

vi.mock('sonner', () => ({
  toast: { success: vi.fn(), error: vi.fn() },
}))

const NUEVA = fleetUnitCreatePath()
const TOPE_DEL_ANO = currentYearInLima() + 1

function renderPage() {
  const queryClient = new QueryClient({
    defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
  })
  // Cachés sembradas: las que el alta tiene que invalidar y algunas ajenas que no.
  queryClient.setQueryData(fleetKeys.list({ isActive: true }), [])
  queryClient.setQueryData(fleetKeys.list({ kind: 'TRAILER', q: 'cama' }), [])
  queryClient.setQueryData(fleetKeys.detail('TRACTOR', 5), fakeFleetUnitDetail())
  queryClient.setQueryData(sharedCatalogKeys.fleetUnits({ isActive: true }), [])
  queryClient.setQueryData(sharedCatalogKeys.fleetUnits({ kind: 'TRAILER', isActive: true }), [])
  queryClient.setQueryData(operationsKeys.serviceList({ page: 0 }), [])
  queryClient.setQueryData(operationsKeys.serviceDetail(9), {})
  queryClient.setQueryData([...warehouseKeys.all, 'stock'], [])
  const router = createMemoryRouter(
    [
      { path: NUEVA, element: <FleetUnitCreatePage /> },
      { path: `${FLEET_BASE}/:tipo/:id`, element: <p>Ficha de la unidad</p> },
      { path: FLEET_BASE, element: <p>Lista de la flota</p> },
    ],
    { initialEntries: [NUEVA] },
  )
  const vista = render(
    <QueryClientProvider client={queryClient}>
      <RouterProvider router={router} />
    </QueryClientProvider>,
  )
  return { router, queryClient, container: vista.container }
}

const invalidada = (queryClient: QueryClient, key: readonly unknown[]) =>
  queryClient.getQueryState(key)?.isInvalidated

const texto = (name: string) => screen.getByRole('textbox', { name })
const lista = (name: string) => screen.getByRole('combobox', { name })
const consultaTexto = (name: string) => screen.queryByRole('textbox', { name })
const consultaLista = (name: string) => screen.queryByRole('combobox', { name })
const crear = () => screen.getByRole('button', { name: 'Crear unidad' })

function capturar(): FleetUnitCreateSink {
  const sink: FleetUnitCreateSink = {}
  server.use(createFleetUnitCapture(sink))
  return sink
}

async function elegirTipo(user: ReturnType<typeof userEvent.setup>, tipo: 'Tracto' | 'Carreta' | 'Escolta') {
  await user.selectOptions(lista('Tipo de unidad'), tipo)
}

afterEach(() => {
  vi.useRealTimers()
  vi.mocked(toast.error).mockClear()
  vi.mocked(toast.success).mockClear()
})

describe('FleetUnitCreatePage', () => {
  describe('apertura', () => {
    it('el título es "Nueva unidad" y ofrece volver a la lista', () => {
      renderPage()
      expect(screen.getByRole('heading', { level: 1, name: 'Nueva unidad' })).toBeInTheDocument()
      expect(screen.getByRole('link', { name: 'Volver a Flota' })).toHaveAttribute('href', FLEET_BASE)
    })

    it('abre como tracto, vacío, con marca, modelo, año y descripción', () => {
      renderPage()
      expect(lista('Tipo de unidad')).toHaveDisplayValue('Tracto')
      expect(within(lista('Tipo de unidad')).getAllByRole('option').map((opcion) => opcion.textContent)).toEqual([
        'Tracto',
        'Carreta',
        'Escolta',
      ])
      for (const nombre of ['Placa', 'Marca', 'Modelo', 'Año', 'Descripción']) expect(texto(nombre)).toHaveValue('')
      expect(consultaLista('Tipo de carreta')).not.toBeInTheDocument()
    })

    it('con "Carreta", el tipo de carreta y la marca; sin modelo ni año', async () => {
      const user = userEvent.setup()
      renderPage()
      await elegirTipo(user, 'Carreta')

      expect(within(lista('Tipo de carreta')).getAllByRole('option').map((opcion) => opcion.textContent)).toEqual([
        'Elige el tipo de carreta',
        'Plataforma',
        'Plataforma extensible',
        'Plataforma containera',
        'Camabaja',
        'Camacuna',
        'Modular',
      ])
      expect(lista('Tipo de carreta')).toHaveDisplayValue('Elige el tipo de carreta')
      expect(texto('Marca')).toBeInTheDocument()
      expect(texto('Descripción')).toBeInTheDocument()
      expect(consultaTexto('Modelo')).not.toBeInTheDocument()
      expect(consultaTexto('Año')).not.toBeInTheDocument()
    })

    it('la escolta lleva los mismos campos que el tracto', async () => {
      const user = userEvent.setup()
      renderPage()
      await elegirTipo(user, 'Escolta')
      for (const nombre of ['Placa', 'Marca', 'Modelo', 'Año', 'Descripción']) expect(texto(nombre)).toBeInTheDocument()
      expect(consultaLista('Tipo de carreta')).not.toBeInTheDocument()
    })

    it.each([
      ['Tracto', 'Opcional: lo que distingue a la unidad'],
      ['Carreta', 'Opcional: la configuración de la carreta'],
      ['Escolta', 'Opcional: lo que distingue a la unidad'],
    ] as const)('la pista de la descripción cambia con el tipo: %s', async (tipo, pista) => {
      const user = userEvent.setup()
      renderPage()
      await elegirTipo(user, tipo)
      expect(texto('Descripción')).toHaveAccessibleDescription(pista)
    })

    it('la placa dice su forma debajo', () => {
      renderPage()
      expect(texto('Placa')).toHaveAccessibleDescription('6 letras o números, sin guion')
    })

    it('los obligatorios lo anuncian, y solo ellos', async () => {
      const user = userEvent.setup()
      renderPage()
      expect(lista('Tipo de unidad')).toHaveAttribute('aria-required', 'true')
      expect(texto('Placa')).toHaveAttribute('aria-required', 'true')
      for (const nombre of ['Marca', 'Modelo', 'Año', 'Descripción']) {
        expect(texto(nombre)).not.toHaveAttribute('aria-required')
      }
      await elegirTipo(user, 'Carreta')
      expect(lista('Tipo de carreta')).toHaveAttribute('aria-required', 'true')
      expect(texto('Marca')).not.toHaveAttribute('aria-required')
    })
  })

  describe('la placa', () => {
    it.each([
      ['abc-123', 'ABC123'],
      [' ab c-1 23 ', 'ABC123'],
      ['ab\u00a0c123', 'ABC123'],
      ['abc12', 'ABC12'],
    ])('al salir del campo, "%s" se muestra "%s"', async (escrita, mostrada) => {
      const user = userEvent.setup()
      renderPage()
      await user.type(texto('Placa'), escrita)
      await user.tab()
      expect(texto('Placa')).toHaveValue(mostrada)
    })

    it('"abc-123" enviada sin salir del campo viaja tal cual', async () => {
      const user = userEvent.setup()
      const envios = capturar()
      const { router } = renderPage()
      await user.type(texto('Placa'), 'abc-123{Enter}')

      await waitFor(() => expect(router.state.location.pathname).toBe(fleetUnitDetailPath('TRACTOR', 77)))
      expect(envios.bodies).toEqual([{ kind: 'TRACTOR', plate: 'abc-123' }])
    })

    it.each([
      ['', 'Indica la placa.'],
      ['  -  ', 'Indica la placa.'],
      ['AB12', 'La placa tiene 6 letras o números.'],
      ['ABC1234', 'La placa tiene 6 letras o números.'],
      ['ABC.12', 'La placa tiene 6 letras o números.'],
      ['ÁBC123', 'La placa tiene 6 letras o números.'],
      ['ABCDEF', 'La placa lleva al menos un número.'],
      ['abc-def', 'La placa lleva al menos un número.'],
    ])('"%s" no se envía: %s', async (escrita, aviso) => {
      const user = userEvent.setup()
      const envios = capturar()
      renderPage()
      if (escrita) await user.type(texto('Placa'), escrita)
      await user.click(crear())

      await waitFor(() => expect(texto('Placa')).toHaveAccessibleDescription(`6 letras o números, sin guion ${aviso}`))
      expect(envios.bodies).toEqual([])
    })

    it('una placa de seis números entra', async () => {
      const user = userEvent.setup()
      const envios = capturar()
      renderPage()
      await user.type(texto('Placa'), '123456')
      await user.click(crear())
      await waitFor(() => expect(envios.bodies).toEqual([{ kind: 'TRACTOR', plate: '123456' }]))
    })
  })

  describe('validaciones', () => {
    it('una carreta sin tipo de carreta no se envía', async () => {
      const user = userEvent.setup()
      const envios = capturar()
      renderPage()
      await elegirTipo(user, 'Carreta')
      await user.type(texto('Placa'), 'ZC2345')
      await user.click(crear())

      await waitFor(() => expect(lista('Tipo de carreta')).toHaveAccessibleDescription('Elige el tipo de carreta.'))
      expect(lista('Tipo de carreta')).toHaveFocus()
      expect(envios.bodies).toEqual([])
    })

    it.each([
      ['1949'],
      [String(TOPE_DEL_ANO + 1)],
      ['20a1'],
      ['19500'],
      ['-2019'],
      ['2019.5'],
    ])('el año %s no se envía', async (ano) => {
      const user = userEvent.setup()
      const envios = capturar()
      renderPage()
      await user.type(texto('Placa'), 'ZT1234')
      await user.type(texto('Año'), ano)
      await user.click(crear())

      await waitFor(() =>
        expect(texto('Año')).toHaveAccessibleDescription(`Escribe un año entre 1950 y ${TOPE_DEL_ANO}.`),
      )
      expect(envios.bodies).toEqual([])
    })

    /** 02:30 UTC del 1 de enero de 2027: en Lima sigue siendo 2026 y en Tokio (la zona de la suite) ya es 2027. */
    it('el tope del año es el siguiente al de Lima, no al del navegador', async () => {
      vi.useFakeTimers({ toFake: ['Date'] })
      vi.setSystemTime(new Date('2027-01-01T02:30:00Z'))
      const user = userEvent.setup()
      const envios = capturar()
      renderPage()
      await user.type(texto('Placa'), 'ZT1234')
      await user.type(texto('Año'), '2028')
      await user.click(crear())
      await waitFor(() => expect(texto('Año')).toHaveAccessibleDescription('Escribe un año entre 1950 y 2027.'))
      expect(envios.bodies).toEqual([])

      await user.clear(texto('Año'))
      await user.type(texto('Año'), '2027')
      await user.click(crear())
      await waitFor(() => expect(envios.bodies).toEqual([{ kind: 'TRACTOR', plate: 'ZT1234', year: 2027 }]))
    })

    it.each([['1950'], [String(TOPE_DEL_ANO)]])('el año %s entra y viaja como número', async (ano) => {
      const user = userEvent.setup()
      const envios = capturar()
      renderPage()
      await user.type(texto('Placa'), 'ZT1234')
      await user.type(texto('Año'), ano)
      await user.click(crear())
      await waitFor(() => expect(envios.bodies).toEqual([{ kind: 'TRACTOR', plate: 'ZT1234', year: Number(ano) }]))
    })

    it('la descripción de 101 caracteres no se envía; la de 100, sí', async () => {
      const user = userEvent.setup()
      const envios = capturar()
      renderPage()
      await user.type(texto('Placa'), 'ZT1234')
      await user.click(texto('Descripción'))
      await user.paste('d'.repeat(101))
      await user.click(crear())

      await waitFor(() => expect(texto('Descripción')).toHaveAccessibleDescription(
        'Opcional: lo que distingue a la unidad Escribe hasta 100 caracteres.',
      ))
      expect(envios.bodies).toEqual([])

      await user.type(texto('Descripción'), '{Backspace}')
      await user.click(crear())
      await waitFor(() => expect(envios.bodies).toEqual([{ kind: 'TRACTOR', plate: 'ZT1234', detail: 'd'.repeat(100) }]))
    })

    it.each([['Marca'], ['Modelo']])('%s de 51 caracteres no se envía', async (nombre) => {
      const user = userEvent.setup()
      const envios = capturar()
      renderPage()
      await user.type(texto('Placa'), 'ZT1234')
      await user.click(texto(nombre))
      await user.paste('m'.repeat(51))
      await user.click(crear())

      await waitFor(() => expect(texto(nombre)).toHaveAccessibleDescription('Escribe hasta 50 caracteres.'))
      expect(envios.bodies).toEqual([])
    })

    it('la marca de una carreta también tiene su tope', async () => {
      const user = userEvent.setup()
      const envios = capturar()
      renderPage()
      await elegirTipo(user, 'Carreta')
      await user.type(texto('Placa'), 'ZC2345')
      await user.selectOptions(lista('Tipo de carreta'), 'Camacuna')
      await user.click(texto('Marca'))
      await user.paste('m'.repeat(51))
      await user.click(crear())

      await waitFor(() => expect(texto('Marca')).toHaveAccessibleDescription('Escribe hasta 50 caracteres.'))
      expect(envios.bodies).toEqual([])
    })

    it('los topes se miden sin los espacios de los bordes', async () => {
      const user = userEvent.setup()
      const envios = capturar()
      renderPage()
      await user.type(texto('Placa'), 'ZT1234')
      await user.click(texto('Marca'))
      await user.paste(`  ${'m'.repeat(50)}  `)
      await user.click(crear())
      await waitFor(() => expect(envios.bodies).toEqual([{ kind: 'TRACTOR', plate: 'ZT1234', brand: 'm'.repeat(50) }]))
    })

    it('el foco va al primer error, en el orden del formulario', async () => {
      const user = userEvent.setup()
      renderPage()
      await user.type(texto('Año'), '1900')
      await user.click(crear())
      await waitFor(() => expect(texto('Placa')).toHaveFocus())
    })

    it.each([
      ['Marca', 'm'.repeat(51)],
      ['Descripción', 'd'.repeat(101)],
    ])('en una carreta sin tipo y con %s inválida, el foco va al tipo de carreta, que va antes', async (nombre, largo) => {
      const user = userEvent.setup()
      const envios = capturar()
      renderPage()
      await elegirTipo(user, 'Carreta')
      await user.type(texto('Placa'), 'ZC2345')
      await user.click(texto(nombre))
      await user.paste(largo)
      await user.click(crear())

      await waitFor(() => expect(lista('Tipo de carreta')).toHaveFocus())
      expect(texto(nombre)).toHaveAttribute('aria-invalid', 'true')
      expect(envios.bodies).toEqual([])
    })

    it.each([['Cancelar'], ['Crear unidad']])(
      'presionar %s no le quita el foco al campo: su aviso no corre el botón antes del clic',
      async (boton) => {
        const user = userEvent.setup()
        renderPage()
        await user.click(texto('Placa'))
        await user.pointer({ keys: '[MouseLeft>]', target: screen.getByRole('button', { name: boton }) })

        expect(texto('Placa')).toHaveFocus()
        expect(screen.queryByText('Indica la placa.')).not.toBeInTheDocument()
        // En mousedown y no en pointerdown: cancelar este último no evita el foco en el navegador.
        expect(fireEvent.mouseDown(screen.getByRole('button', { name: boton }))).toBe(false)
        await user.pointer({ keys: '[/MouseLeft]', target: screen.getByRole('button', { name: boton }) })
      },
    )

    it('salir de la placa sin escribir avisa solo en la placa; mientras escribe, no avisa', async () => {
      const user = userEvent.setup()
      renderPage()
      await user.type(texto('Placa'), 'ZT')
      expect(texto('Placa')).toHaveAttribute('aria-invalid', 'false')
      expect(screen.queryByText('La placa tiene 6 letras o números.')).not.toBeInTheDocument()
      await user.clear(texto('Placa'))
      await user.tab()

      expect(await screen.findByText('Indica la placa.')).toBeInTheDocument()
      expect(texto('Placa')).toHaveAttribute('aria-invalid', 'true')
      expect(texto('Marca')).toHaveAttribute('aria-invalid', 'false')
    })

    it('salir de un campo inválido muestra su error, y se corrige en vivo', async () => {
      const user = userEvent.setup()
      renderPage()
      await user.type(texto('Placa'), 'ABCDEF')
      await user.tab()
      expect(await screen.findByText('La placa lleva al menos un número.')).toBeInTheDocument()
      await user.clear(texto('Placa'))
      await user.type(texto('Placa'), 'ABCDE1')
      await waitFor(() => expect(screen.queryByText('La placa lleva al menos un número.')).not.toBeInTheDocument())
    })
  })

  describe('lo que viaja', () => {
    it('un tracto completo: sus campos, la descripción en detail y nada más', async () => {
      const user = userEvent.setup()
      const envios = capturar()
      renderPage()
      await user.type(texto('Placa'), 'ZT1234')
      await user.type(texto('Marca'), '  Volvo ')
      await user.type(texto('Modelo'), 'FH')
      await user.type(texto('Año'), '2019')
      await user.type(texto('Descripción'), ' brazo grúa ')
      await user.click(crear())

      await waitFor(() =>
        expect(envios.bodies).toEqual([
          { kind: 'TRACTOR', plate: 'ZT1234', brand: 'Volvo', model: 'FH', year: 2019, detail: 'brazo grúa' },
        ]),
      )
    })

    it('una carreta manda su tipo, la marca y la descripción; ni modelo ni año', async () => {
      const user = userEvent.setup()
      const envios = capturar()
      renderPage()
      await elegirTipo(user, 'Carreta')
      await user.type(texto('Placa'), 'ZC2345')
      await user.selectOptions(lista('Tipo de carreta'), 'Plataforma extensible')
      await user.type(texto('Marca'), 'Randon')
      await user.type(texto('Descripción'), 'c/ motor 45')
      await user.click(crear())

      await waitFor(() =>
        expect(envios.bodies).toEqual([
          {
            kind: 'TRAILER',
            plate: 'ZC2345',
            trailerFamily: 'PLATAFORMA_EXTENSIBLE',
            brand: 'Randon',
            detail: 'c/ motor 45',
          },
        ]),
      )
    })

    it('una escolta manda su descripción en detail', async () => {
      const user = userEvent.setup()
      const envios = capturar()
      renderPage()
      await elegirTipo(user, 'Escolta')
      await user.type(texto('Placa'), 'ZE9876')
      await user.type(texto('Descripción'), 'baliza nueva')
      await user.click(crear())
      await waitFor(() => expect(envios.bodies).toEqual([{ kind: 'ESCORT', plate: 'ZE9876', detail: 'baliza nueva' }]))
    })

    it('los opcionales vacíos o de solo espacios no viajan', async () => {
      const user = userEvent.setup()
      const envios = capturar()
      renderPage()
      await user.type(texto('Placa'), 'ZT1234')
      await user.type(texto('Marca'), '   ')
      await user.type(texto('Modelo'), '  ')
      await user.type(texto('Año'), ' ')
      await user.type(texto('Descripción'), '    ')
      await user.click(crear())
      await waitFor(() => expect(envios.bodies).toEqual([{ kind: 'TRACTOR', plate: 'ZT1234' }]))
    })

    it('de tracto a carreta: modelo y año se borran y no viajan; marca y descripción se quedan', async () => {
      const user = userEvent.setup()
      const envios = capturar()
      renderPage()
      await user.type(texto('Placa'), 'ZC2345')
      await user.type(texto('Marca'), 'Randon')
      await user.type(texto('Modelo'), 'FH')
      await user.type(texto('Año'), '2019')
      await user.type(texto('Descripción'), 'c/ motor 45')
      await elegirTipo(user, 'Carreta')
      expect(texto('Marca')).toHaveValue('Randon')
      expect(texto('Descripción')).toHaveValue('c/ motor 45')
      await user.selectOptions(lista('Tipo de carreta'), 'Camacuna')
      await user.click(crear())

      await waitFor(() =>
        expect(envios.bodies).toEqual([
          { kind: 'TRAILER', plate: 'ZC2345', trailerFamily: 'CAMACUNA', brand: 'Randon', detail: 'c/ motor 45' },
        ]),
      )
    })

    it('de tracto a carreta y de vuelta, modelo y año vuelven vacíos', async () => {
      const user = userEvent.setup()
      renderPage()
      await user.type(texto('Modelo'), 'FH')
      await user.type(texto('Año'), '2019')
      await elegirTipo(user, 'Carreta')
      await elegirTipo(user, 'Tracto')
      expect(texto('Modelo')).toHaveValue('')
      expect(texto('Año')).toHaveValue('')
    })

    it('de tracto a escolta, modelo y año se quedan', async () => {
      const user = userEvent.setup()
      const envios = capturar()
      renderPage()
      await user.type(texto('Placa'), 'ZE9876')
      await user.type(texto('Modelo'), 'Hilux')
      await user.type(texto('Año'), '2021')
      await elegirTipo(user, 'Escolta')
      await user.click(crear())
      await waitFor(() =>
        expect(envios.bodies).toEqual([{ kind: 'ESCORT', plate: 'ZE9876', model: 'Hilux', year: 2021 }]),
      )
    })

    it('de carreta a tracto, el tipo de carreta se borra y no viaja', async () => {
      const user = userEvent.setup()
      const envios = capturar()
      renderPage()
      await elegirTipo(user, 'Carreta')
      await user.type(texto('Placa'), 'ZT1234')
      await user.selectOptions(lista('Tipo de carreta'), 'Modular')
      await elegirTipo(user, 'Tracto')
      await elegirTipo(user, 'Carreta')
      expect(lista('Tipo de carreta')).toHaveDisplayValue('Elige el tipo de carreta')
      await elegirTipo(user, 'Tracto')
      await user.click(crear())
      await waitFor(() => expect(envios.bodies).toEqual([{ kind: 'TRACTOR', plate: 'ZT1234' }]))
    })

    it('un año marcado que el cambio de tipo borró vuelve sin marca', async () => {
      const user = userEvent.setup()
      renderPage()
      await user.type(texto('Año'), '1800')
      await user.click(crear())
      await waitFor(() => expect(texto('Año')).toHaveAttribute('aria-invalid', 'true'))
      await elegirTipo(user, 'Carreta')
      await elegirTipo(user, 'Tracto')
      expect(texto('Año')).toHaveValue('')
      expect(texto('Año')).toHaveAttribute('aria-invalid', 'false')
      expect(screen.queryByText(`Escribe un año entre 1950 y ${TOPE_DEL_ANO}.`)).not.toBeInTheDocument()
    })

    it('un tipo de carreta marcado que el cambio de tipo borró vuelve sin marca', async () => {
      const user = userEvent.setup()
      renderPage()
      await elegirTipo(user, 'Carreta')
      await user.click(crear())
      await waitFor(() => expect(lista('Tipo de carreta')).toHaveAttribute('aria-invalid', 'true'))
      await elegirTipo(user, 'Tracto')
      await elegirTipo(user, 'Carreta')
      expect(lista('Tipo de carreta')).toHaveAttribute('aria-invalid', 'false')
      expect(screen.queryByText('Elige el tipo de carreta.')).not.toBeInTheDocument()
    })

    it('un año inválido que el cambio de tipo ocultó no frena el alta de la carreta', async () => {
      const user = userEvent.setup()
      const envios = capturar()
      renderPage()
      await user.type(texto('Placa'), 'ZC2345')
      await user.type(texto('Año'), '1800')
      await user.click(crear())
      await screen.findByText(`Escribe un año entre 1950 y ${TOPE_DEL_ANO}.`)
      await elegirTipo(user, 'Carreta')
      await user.selectOptions(lista('Tipo de carreta'), 'Camabaja')
      await user.click(crear())
      await waitFor(() =>
        expect(envios.bodies).toEqual([{ kind: 'TRAILER', plate: 'ZC2345', trailerFamily: 'CAMABAJA' }]),
      )
    })
  })

  describe('al guardar', () => {
    it('lleva a la ficha de la creada, por su tipo y su id, y lo avisa', async () => {
      const user = userEvent.setup()
      // El tipo y el id salen de la respuesta: el mismo id existe en los tres tipos.
      server.use(createFleetUnitCapture({}, fakeFleetUnitDetail({ kind: 'TRAILER', id: 41, trailerFamily: 'MODULAR' })))
      const { router } = renderPage()
      await elegirTipo(user, 'Carreta')
      await user.type(texto('Placa'), 'ZC2345')
      await user.selectOptions(lista('Tipo de carreta'), 'Modular')
      await user.click(crear())

      await waitFor(() => expect(router.state.location.pathname).toBe(fleetUnitDetailPath('TRAILER', 41)))
      expect(toast.success).toHaveBeenCalledWith('Unidad creada.')
      expect(toast.success).toHaveBeenCalledTimes(1)
    })

    it('invalida la lista, las fichas y los combos de unidades, siembra la ficha y no toca nada más', async () => {
      const user = userEvent.setup()
      const creada = fakeFleetUnitDetail({ kind: 'ESCORT', id: 77, plate: 'ZE5555' })
      server.use(createFleetUnitCapture({}, creada))
      const { queryClient, router } = renderPage()
      await user.type(texto('Placa'), 'ZE5555')
      await user.click(crear())
      await waitFor(() => expect(router.state.location.pathname).toBe(fleetUnitDetailPath('ESCORT', 77)))

      expect(invalidada(queryClient, fleetKeys.list({ isActive: true }))).toBe(true)
      expect(invalidada(queryClient, fleetKeys.list({ kind: 'TRAILER', q: 'cama' }))).toBe(true)
      expect(invalidada(queryClient, fleetKeys.detail('TRACTOR', 5))).toBe(true)
      expect(invalidada(queryClient, sharedCatalogKeys.fleetUnits({ isActive: true }))).toBe(true)
      expect(invalidada(queryClient, sharedCatalogKeys.fleetUnits({ kind: 'TRAILER', isActive: true }))).toBe(true)
      // Una unidad nueva no está en ningún viaje ni retiro.
      expect(invalidada(queryClient, operationsKeys.serviceList({ page: 0 }))).toBe(false)
      expect(invalidada(queryClient, operationsKeys.serviceDetail(9))).toBe(false)
      expect(invalidada(queryClient, [...warehouseKeys.all, 'stock'])).toBe(false)
      expect(queryClient.getQueryData(fleetKeys.detail('ESCORT', 77))).toEqual(creada)
      expect(invalidada(queryClient, fleetKeys.detail('ESCORT', 77))).toBe(false)
    })

    it('un alta fallida no invalida nada', async () => {
      const user = userEvent.setup()
      server.use(createFleetUnitProblem('FLT-002', 409, 'Ya existe una unidad con esa placa'))
      const { queryClient } = renderPage()
      await user.type(texto('Placa'), 'ZT1234')
      await user.click(crear())
      await screen.findByText('Ya existe una unidad con esa placa. Puede estar en otro tipo o dada de baja.')

      expect(invalidada(queryClient, fleetKeys.list({ isActive: true }))).toBe(false)
      expect(invalidada(queryClient, fleetKeys.detail('TRACTOR', 5))).toBe(false)
      expect(invalidada(queryClient, sharedCatalogKeys.fleetUnits({ isActive: true }))).toBe(false)
      expect(toast.success).not.toHaveBeenCalled()
    })

    it('crear se deshabilita mientras envía y no duplica el alta', async () => {
      const user = userEvent.setup()
      const envios: FleetUnitCreateSink = {}
      server.use(createFleetUnitCapture(envios, undefined, 150))
      const { router } = renderPage()
      await user.type(texto('Placa'), 'ZT1234')
      await user.click(crear())

      expect(await screen.findByRole('button', { name: 'Guardando…' })).toBeDisabled()
      expect(screen.getByRole('button', { name: 'Guardando…' }).closest('form')).toHaveAttribute('aria-busy', 'true')
      expect(texto('Placa')).toBeDisabled()
      expect(texto('Marca')).toBeDisabled()
      expect(texto('Descripción')).toBeDisabled()
      expect(lista('Tipo de unidad')).toBeDisabled()
      expect(screen.getByRole('button', { name: 'Cancelar' })).toBeDisabled()
      expect(screen.queryByRole('link', { name: 'Volver a Flota' })).not.toBeInTheDocument()
      await user.click(screen.getByRole('button', { name: 'Guardando…' }))
      await waitFor(() => expect(router.state.location.pathname).toBe(fleetUnitDetailPath('TRACTOR', 77)))
      expect(envios.bodies).toHaveLength(1)
    })

    it('creada, el formulario sigue bloqueado hasta que la página cambia y no acepta otro envío', async () => {
      const user = userEvent.setup()
      const envios = capturar()
      const onCreated = vi.fn()
      const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } })
      render(
        <QueryClientProvider client={queryClient}>
          <FleetUnitCreateForm onCreated={onCreated} onCancel={() => {}} />
        </QueryClientProvider>,
      )
      await user.type(texto('Placa'), 'ZT1234')
      await user.click(crear())
      await waitFor(() => expect(onCreated).toHaveBeenCalledTimes(1))

      const boton = screen.getByRole('button', { name: 'Guardando…' })
      expect(boton).toBeDisabled()
      expect(texto('Placa')).toBeDisabled()
      expect(screen.getByRole('button', { name: 'Cancelar' })).toBeDisabled()
      await user.click(boton)
      expect(envios.bodies).toHaveLength(1)
      expect(onCreated).toHaveBeenCalledTimes(1)
    })

    it('cancelar vuelve a la lista sin enviar', async () => {
      const user = userEvent.setup()
      const envios = capturar()
      const { router } = renderPage()
      await user.type(texto('Placa'), 'ZT1234')
      await user.click(screen.getByRole('button', { name: 'Cancelar' }))

      expect(router.state.location.pathname).toBe(FLEET_BASE)
      expect(envios.bodies).toEqual([])
    })
  })

  describe('errores del servidor', () => {
    it('FLT-002 va en la placa con el texto propio', async () => {
      const user = userEvent.setup()
      server.use(createFleetUnitProblem('FLT-002', 409, 'detail del servidor'))
      renderPage()
      await user.type(texto('Placa'), 'ZT1234')
      await user.click(crear())

      await waitFor(() =>
        expect(texto('Placa')).toHaveAccessibleDescription(
          '6 letras o números, sin guion Ya existe una unidad con esa placa. Puede estar en otro tipo o dada de baja.',
        ),
      )
      expect(texto('Placa')).toHaveFocus()
      expect(screen.queryByText('detail del servidor')).not.toBeInTheDocument()
      // El único aviso es el del campo: no hay aviso general.
      expect(screen.getAllByRole('alert').map((aviso) => aviso.id)).toEqual(['flota-plate-error'])
    })

    it('FLT-005 va en el tipo de carreta con el texto propio', async () => {
      const user = userEvent.setup()
      server.use(createFleetUnitProblem('FLT-005', 400, 'detail del servidor'))
      renderPage()
      await elegirTipo(user, 'Carreta')
      await user.type(texto('Placa'), 'ZC2345')
      await user.selectOptions(lista('Tipo de carreta'), 'Camacuna')
      await user.click(crear())

      await waitFor(() =>
        expect(lista('Tipo de carreta')).toHaveAccessibleDescription('Elige un tipo de carreta de la lista.'),
      )
      expect(lista('Tipo de carreta')).toHaveFocus()
      expect(texto('Placa')).toHaveAttribute('aria-invalid', 'false')
    })

    it.each([
      ['FLT-007', 409, 'Otra persona está modificando esta unidad. Intenta de nuevo.'],
      ['COM-003', 403, 'No tienes permiso para modificar la flota.'],
    ] as const)('%s va en el aviso general con el texto propio y el foco vuelve a Crear', async (code, status, aviso) => {
      const user = userEvent.setup()
      server.use(createFleetUnitProblem(code, status, 'detail del servidor'))
      renderPage()
      // Se envía con Enter desde un campo: el clic dejaría el foco en el botón de antemano.
      await user.type(texto('Placa'), 'ZT1234{Enter}')

      expect(await screen.findByRole('alert')).toHaveTextContent(aviso)
      await waitFor(() => expect(crear()).toHaveFocus())
      expect(texto('Placa')).toHaveAttribute('aria-invalid', 'false')
      expect(texto('Placa')).toHaveValue('ZT1234')
      expect(screen.queryByText('detail del servidor')).not.toBeInTheDocument()
    })

    it('un COM-001 sin lista de campos muestra el detail del servidor en el aviso general', async () => {
      const user = userEvent.setup()
      server.use(createFleetUnitProblem('COM-001', 400, 'La placa tiene que llevar al menos un número'))
      renderPage()
      await user.type(texto('Placa'), 'ZT1234')
      await user.click(crear())

      expect(await screen.findByRole('alert')).toHaveTextContent('La placa tiene que llevar al menos un número')
      expect(texto('Placa')).toHaveAttribute('aria-invalid', 'false')
    })

    it('un COM-001 con lista pone cada mensaje en su campo y el foco va al primero del formulario', async () => {
      const user = userEvent.setup()
      server.use(
        createFleetUnitProblem('COM-001', 400, 'Datos invalidos', undefined, [
          { field: 'detail', message: 'Descripción rara' },
          { field: 'year', message: 'Año raro' },
          { field: 'brand', message: 'Marca rara' },
        ]),
      )
      renderPage()
      await user.type(texto('Placa'), 'ZT1234')
      await user.click(crear())

      await waitFor(() => expect(texto('Año')).toHaveAccessibleDescription('Año raro'))
      expect(texto('Marca')).toHaveAccessibleDescription('Marca rara')
      expect(texto('Descripción')).toHaveAccessibleDescription('Opcional: lo que distingue a la unidad Descripción rara')
      await waitFor(() => expect(texto('Marca')).toHaveFocus())
      expect(screen.queryByText('Datos invalidos')).not.toBeInTheDocument()
    })

    it('un 400 que solo nombra campos ajenos al formulario se avisa con el detail', async () => {
      const user = userEvent.setup()
      server.use(
        createFleetUnitProblem('COM-001', 400, 'Datos invalidos', undefined, [{ field: 'hasOfficialPlate', message: 'Raro' }]),
      )
      renderPage()
      await user.type(texto('Placa'), 'ZT1234')
      await user.click(crear())
      expect(await screen.findByRole('alert')).toHaveTextContent('Datos invalidos')
      expect(screen.queryByText('Raro')).not.toBeInTheDocument()
    })

    it('una caída de red se avisa con el texto genérico y el formulario queda como estaba', async () => {
      const user = userEvent.setup()
      server.use(createFleetUnitNetworkError())
      renderPage()
      await user.type(texto('Placa'), 'ZT1234')
      await user.type(texto('Marca'), 'Volvo')
      await user.click(crear())

      expect(await screen.findByRole('alert')).toHaveTextContent('No se pudo crear la unidad. Intenta de nuevo.')
      expect(texto('Placa')).toHaveValue('ZT1234')
      expect(texto('Marca')).toHaveValue('Volvo')
      expect(toast.error).not.toHaveBeenCalled()
    })

    it('el aviso general se va al volver a enviar', async () => {
      const user = userEvent.setup()
      server.use(createFleetUnitProblem('FLT-007', 409, 'detail del servidor'))
      renderPage()
      await user.type(texto('Placa'), 'ZT1234')
      await user.click(crear())
      await screen.findByRole('alert')

      // El segundo envío falla en un campo: la página no se va, y el aviso viejo tiene que irse igual.
      server.use(createFleetUnitProblem('FLT-002', 409, 'detail del servidor'))
      await user.click(crear())
      await waitFor(() => expect(texto('Placa')).toHaveAttribute('aria-invalid', 'true'))
      expect(screen.queryByText('Otra persona está modificando esta unidad. Intenta de nuevo.')).not.toBeInTheDocument()
    })

    it('tras un error del servidor, un envío que no pasa la validación enfoca su propio error', async () => {
      const user = userEvent.setup()
      server.use(createFleetUnitProblem('FLT-002', 409, 'detail del servidor'))
      renderPage()
      await user.type(texto('Placa'), 'ZT1234')
      await user.click(crear())
      await waitFor(() => expect(texto('Placa')).toHaveFocus())

      await user.click(texto('Modelo'))
      await user.paste('m'.repeat(51))
      await user.click(crear())
      await waitFor(() => expect(texto('Modelo')).toHaveAttribute('aria-invalid', 'true'))
      await waitFor(() => expect(texto('Modelo')).toHaveFocus())
    })

    it('tras un error en la placa, corregirla lo quita', async () => {
      const user = userEvent.setup()
      server.use(createFleetUnitProblem('FLT-002', 409, 'detail del servidor'))
      renderPage()
      await user.type(texto('Placa'), 'ZT1234')
      await user.click(crear())
      await waitFor(() => expect(texto('Placa')).toHaveAttribute('aria-invalid', 'true'))
      await user.type(texto('Placa'), '{Backspace}5')
      await waitFor(() => expect(texto('Placa')).toHaveAttribute('aria-invalid', 'false'))
    })
  })

  describe('diseño', () => {
    it('marca, modelo y año van en una fila de tres desde el ancho chico', () => {
      renderPage()
      const fila = texto('Marca').closest('.grid') as HTMLElement
      expect(fila.className).toContain('grid-cols-1')
      expect(fila.className).toContain('sm:grid-cols-3')
      expect(fila).toContainElement(texto('Modelo'))
      expect(fila).toContainElement(texto('Año'))
      expect(fila).not.toContainElement(texto('Placa'))
      expect(fila).not.toContainElement(texto('Descripción'))
    })

    it('en una carreta, el tipo de carreta y la marca van en una fila de dos', async () => {
      const user = userEvent.setup()
      renderPage()
      await elegirTipo(user, 'Carreta')
      const fila = lista('Tipo de carreta').closest('.grid') as HTMLElement
      expect(fila.className).toContain('grid-cols-1')
      expect(fila.className).toContain('sm:grid-cols-2')
      expect(fila).toContainElement(texto('Marca'))
      expect(fila).not.toContainElement(texto('Descripción'))
    })

    it('los campos van del tipo a la descripción y los botones al final, Cancelar antes que Crear', async () => {
      const user = userEvent.setup()
      renderPage()
      const antes = (a: HTMLElement, b: HTMLElement) =>
        expect(a.compareDocumentPosition(b) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy()
      antes(lista('Tipo de unidad'), texto('Placa'))
      antes(texto('Placa'), texto('Marca'))
      antes(texto('Marca'), texto('Modelo'))
      antes(texto('Modelo'), texto('Año'))
      antes(texto('Año'), texto('Descripción'))
      antes(texto('Descripción'), screen.getByRole('button', { name: 'Cancelar' }))
      antes(screen.getByRole('button', { name: 'Cancelar' }), crear())
      expect((crear().parentElement as HTMLElement).className).toContain('justify-end')
      await elegirTipo(user, 'Carreta')
      antes(texto('Placa'), lista('Tipo de carreta'))
      antes(lista('Tipo de carreta'), texto('Marca'))
      antes(texto('Marca'), texto('Descripción'))
    })
  })

  describe('accesibilidad', () => {
    it('sin violaciones en el alta de un tracto', async () => {
      const { container } = renderPage()
      expect(await axe(container)).toHaveNoViolations()
    })

    it('sin violaciones en el alta de una carreta', async () => {
      const user = userEvent.setup()
      const { container } = renderPage()
      await elegirTipo(user, 'Carreta')
      expect(await axe(container)).toHaveNoViolations()
    })

    it('sin violaciones con errores en los campos', async () => {
      const user = userEvent.setup()
      const { container } = renderPage()
      await elegirTipo(user, 'Carreta')
      await user.click(crear())
      await screen.findByText('Elige el tipo de carreta.')
      expect(texto('Placa')).toHaveAttribute('aria-invalid', 'true')
      expect(await axe(container)).toHaveNoViolations()
    })

    it('sin violaciones con el aviso general', async () => {
      const user = userEvent.setup()
      server.use(createFleetUnitProblem('FLT-007', 409, 'detail del servidor'))
      const { container } = renderPage()
      await user.type(texto('Placa'), 'ZT1234')
      await user.click(crear())
      await screen.findByRole('alert')
      expect(await axe(container)).toHaveNoViolations()
    })
  })
})
