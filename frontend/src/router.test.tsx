import {
  CLIENTS_BASE,
  FLEET_BASE,
  LOGIN_PATH,
  OPERATIONS_BASE,
  QUOTATIONS_BASE,
  USERS_BASE,
  WAREHOUSE_BASE,
  WORKERS_BASE,
  userAccountCreatePath,
  userAccountDetailPath,
  workerDetailPath,
  workerEditPath,
  fleetUnitCreatePath,
  fleetUnitDetailPath,
  fleetUnitEditPath,
} from './shared/paths'
import { describe, expect, it, beforeEach } from 'vitest'
import { render, screen, waitFor } from '@testing-library/react'
import { RouterProvider, createMemoryRouter } from 'react-router-dom'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { http, HttpResponse } from 'msw'
import userEvent from '@testing-library/user-event'
import { fakeClient } from './test/mocks/handlers/clients'
import { fakeWorker, workersSearchPage } from './test/mocks/handlers/shared-catalogs'
import { fakeWorkerDetail, getWorkerCapture, getWorkerOk } from './test/mocks/handlers/workers'
import { fakeDriverProfile, ROLES } from './test/mocks/handlers/workers'
import { fakeUserAccount, fakeUserAccountDetail, getUserAccountCapture, getUserAccountOk } from './test/mocks/handlers/users'
import { routes } from './router'
import { AuthProvider } from './shared/auth/AuthContext'
import { ThemeProvider } from './shared/ui/theme/ThemeContext'
import { tokenStorage } from './shared/auth/tokenStorage'
import { server } from './test/mocks/server'
import { fakeUser } from './test/mocks/handlers/auth'
import {
  fakeFleetUnitDetail,
  fakeFleetUnitDetailOfKind,
  fleetUnitDetailByKind,
  fleetUnitDetailOk,
  type FleetUnitDetailSink,
  createFleetUnitCapture,
  type FleetUnitCreateSink,
} from './test/mocks/handlers/fleet'
import { landingPathFor } from './shared/auth/roleLanding'
import type { SessionUser, UserRole } from './api'

const API = 'http://localhost:8080/api/v1'

/**
 * Monta la tabla de rutas REAL. El resto de la suite declara rutas propias en
 * cada archivo de test (una `<Route>` con el path escrito ahí), así que
 * ninguna verifica la del router: con una lista de roles equivocada o un typo
 * en el path, la suite entera queda verde y el usuario se lo come en producción.
 */
function renderRouteAs(role: UserRole | null, path: string) {
  if (role) {
    server.use(http.get(`${API}/auth/me`, () => HttpResponse.json(buildUser(role))))
    tokenStorage.setTokens('fake-access', 'fake-refresh')
  } else {
    server.use(http.get(`${API}/auth/me`, () => new HttpResponse(null, { status: 401 })))
  }
  const router = createMemoryRouter(routes, { initialEntries: [path] })
  return render(
    <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
      <ThemeProvider>
        <AuthProvider>
          <RouterProvider router={router} />
        </AuthProvider>
      </ThemeProvider>
    </QueryClientProvider>,
  )
}

/** Igual que el anterior, pero devuelve el router para leer a dónde terminó. */
function goTo(role: UserRole | null, path: string) {
  if (role) {
    server.use(http.get(`${API}/auth/me`, () => HttpResponse.json(buildUser(role))))
    tokenStorage.setTokens('fake-access', 'fake-refresh')
  } else {
    server.use(http.get(`${API}/auth/me`, () => new HttpResponse(null, { status: 401 })))
  }
  const router = createMemoryRouter(routes, { initialEntries: [path] })
  render(
    <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
      <ThemeProvider>
        <AuthProvider>
          <RouterProvider router={router} />
        </AuthProvider>
      </ThemeProvider>
    </QueryClientProvider>,
  )
  return router
}

function buildUser(role: UserRole): SessionUser {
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

describe('router — módulo Operaciones', () => {
  beforeEach(() => {
    tokenStorage.clear()
  })

  it('el despachador entra y ve la pantalla del módulo', async () => {
    renderRouteAs('dispatcher', OPERATIONS_BASE)
    expect(await screen.findByRole('heading', { level: 1, name: 'Servicios' })).toBeInTheDocument()
  })

  it('un rol de almacén queda afuera y se le ofrece su módulo', async () => {
    renderRouteAs('warehouse_keeper', OPERATIONS_BASE)
    expect(await screen.findByRole('heading', { name: /sin acceso a operaciones/i })).toBeInTheDocument()
    expect(screen.getByRole('link', { name: /ir a almacén/i })).toHaveAttribute(
      'href',
      WAREHOUSE_BASE,
    )
  })

  it('el alta de un servicio se abre para quien puede registrar', async () => {
    renderRouteAs('sales', `${OPERATIONS_BASE}/servicios/nuevo`)
    expect(
      await screen.findByRole('heading', { level: 1, name: 'Registrar servicio' }),
    ).toBeInTheDocument()
  })

  it('un rol de almacén no entra al detalle de un viaje', async () => {
    // El caso POSITIVO de abajo fija que el detalle use la lista del módulo y no
    // una más chica; este fija que no use una más GRANDE. Sin él, ensanchar
    // `allowedRoles` no rompe nada, y es la única de las tres rutas del módulo
    // que va a ganar acciones de escritura en las próximas entregas.
    renderRouteAs('warehouse_keeper', `${OPERATIONS_BASE}/servicios/77`)
    expect(
      await screen.findByRole('heading', { name: /sin acceso a operaciones/i }),
    ).toBeInTheDocument()
  })

  it('el despachador entra al DETALLE de un viaje, que es su trabajo diario', async () => {
    // La contracara del caso de abajo, y el que más importa medir: el detalle usa
    // la lista del módulo entero, no la del alta. Sin este caso, cambiarla por una
    // más chica deja al despacho afuera de la única pantalla que mira todo el día
    // y la suite entera sigue verde.
    renderRouteAs('dispatcher', `${OPERATIONS_BASE}/servicios/77`)
    expect(await screen.findByRole('heading', { level: 1, name: 'SRV-0077' })).toBeInTheDocument()
  })

  it('el alta le gana a la ruta con parámetro, aunque esté escrita después', async () => {
    // "nuevo" también encaja en `/servicios/:id`. Gana la estática porque
    // react-router rankea por especificidad y no por orden de declaración; si eso
    // cambiara, el alta caería en el detalle, `Number('nuevo')` sería NaN y el
    // usuario vería "No se encontró el servicio" al querer registrar.
    renderRouteAs('sales', `${OPERATIONS_BASE}/servicios/nuevo`)
    expect(
      await screen.findByRole('heading', { level: 1, name: 'Registrar servicio' }),
    ).toBeInTheDocument()
    expect(screen.queryByText('No se encontró el servicio')).not.toBeInTheDocument()
  })

  it('el despachador entra al módulo pero no al alta', async () => {
    // Su rol tiene el módulo entero menos esta pantalla: el alta obliga a mandar el
    // precio, que el servidor no le deja ver. La ruta usa una lista propia y este
    // caso es lo que impide que alguien la reemplace por la del módulo.
    renderRouteAs('dispatcher', `${OPERATIONS_BASE}/servicios/nuevo`)
    expect(
      await screen.findByRole('heading', { name: /no puedes registrar un servicio/i }),
    ).toBeInTheDocument()
    // Lo que se le niega es la acción, no el módulo: Operaciones es su lugar de
    // trabajo y el botón de salida tiene que devolverlo ahí sin contradecirse.
    expect(screen.queryByText(/no tiene permisos para este módulo/i)).not.toBeInTheDocument()
    expect(screen.getByRole('link', { name: /ir a operaciones/i })).toBeInTheDocument()
  })

  it('ventas entra a la edición de un viaje', async () => {
    // La mitad POSITIVA, que es la que ancla el elemento: sin ella, vaciar los roles o
    // apuntar la ruta a la pantalla de detalle sobrevive, porque el caso del despacho
    // seguiría viendo el mismo mensaje de permiso.
    renderRouteAs('sales', `${OPERATIONS_BASE}/servicios/77/editar`)
    expect(await screen.findByRole('heading', { level: 1, name: /Editar SRV-/ })).toBeInTheDocument()
  })

  it('el despachador tampoco entra a la edición', async () => {
    // Mismo motivo que el alta y misma lista: el cuerpo de la edición obliga a mandar el
    // precio que a ese rol se le oculta, así que el servidor le contestaría 403. Sin este
    // caso, cambiar la lista de la ruta por la del módulo sobrevive y el despacho llega
    // por enlace directo a un formulario que no puede guardar.
    renderRouteAs('dispatcher', `${OPERATIONS_BASE}/servicios/77/editar`)
    expect(
      await screen.findByRole('heading', { name: /no puedes editar un servicio/i }),
    ).toBeInTheDocument()
    expect(screen.queryByText(/no tiene permisos para este módulo/i)).not.toBeInTheDocument()
  })

  it('la ruta del módulo es exactamente donde aterriza el despachador', async () => {
    // El aterrizaje, el menú y la tabla de rutas comparten una sola constante.
    // Si alguna se desviara, este caso cae antes que el usuario.
    renderRouteAs('dispatcher', QUOTATIONS_BASE)
    expect(await screen.findByRole('heading', { name: /sin acceso a cotizaciones/i })).toBeInTheDocument()
    expect(screen.getByRole('link', { name: /ir a operaciones/i })).toHaveAttribute(
      'href',
      OPERATIONS_BASE,
    )
  })
})

describe('router — ruta que no existe', () => {
  // Ojo con elegir el caso: un solo segmento después de la base del módulo comercial NO
  // llega acá, lo captura el detalle por id (lo toma como código). Al catch-all
  // solo llegan las rutas de dos o más segmentos que no matchean nada.
  const RUTA_INEXISTENTE = `${WAREHOUSE_BASE}/esto-no-existe`

  beforeEach(() => {
    tokenStorage.clear()
  })

  it('sin sesión va al login, y NO se guarda la ruta rota como destino', async () => {
    const router = goTo(null, RUTA_INEXISTENTE)
    await screen.findByRole('heading', { name: /iniciar sesión/i })
    expect(router.state.location.pathname).toBe(LOGIN_PATH)
    // Guardarla haría que, después de entrar, se intente volver a una ruta que
    // no existe y el rebote se repita.
    expect(router.state.location.state).toBeNull()
    // Y con `replace` tampoco queda en el historial: el botón Atrás no la repite.
    expect(router.state.historyAction).toBe('REPLACE')
  })

  it.each([
    ['dispatcher', OPERATIONS_BASE],
    ['finance_manager', WAREHOUSE_BASE],
    ['admin', QUOTATIONS_BASE],
  ] as const)('con sesión, %s cae en su propia pantalla', async (role, destino) => {
    // Antes iba al módulo comercial fijo: un typo le mostraba "Sin acceso a
    // Cotizaciones" a los tres roles que no trabajan en el módulo comercial.
    const router = goTo(role, RUTA_INEXISTENTE)
    await waitFor(() => expect(router.state.location.pathname).toBe(destino))
    // El destino solo no alcanza: si el redirect mandara a alguien con sesión
    // al login, la pantalla de login lo rebotaría a su módulo y el destino
    // final saldría igual. Se afirma que NO pasó por ahí.
    expect(screen.queryByRole('heading', { name: /iniciar sesión/i })).not.toBeInTheDocument()
    // Con `replace`, la ruta rota no queda en el historial: sin esto, el botón
    // Atrás repite el rebote.
    expect(router.state.historyAction).toBe('REPLACE')
  })
})

describe('router - URL viejas y la raíz del dominio', () => {
  // Desde que la SPA se sirve en la raíz, las URL del prefijo viejo no tienen
  // redirección: una de un solo segmento cae en el detalle de cotización con ese
  // texto de id. Lo que sigue verifica que ese desvío corre ANTES de la guarda de
  // rol, que es lo que hace que un almacenero no vea "Sin acceso a Cotizaciones".
  // Las dos rutas con id, siempre juntas: el envoltorio y la guarda están puestos
  // dos veces, y una sola de las dos mal ordenada no la vería nadie.
  it.each([
    ['warehouse_keeper', `${QUOTATIONS_BASE}/almacen`, WAREHOUSE_BASE],
    ['warehouse_keeper', `${QUOTATIONS_BASE}/almacen/editar`, WAREHOUSE_BASE],
    ['dispatcher', `${QUOTATIONS_BASE}/operaciones`, OPERATIONS_BASE],
    ['dispatcher', `${QUOTATIONS_BASE}/operaciones/editar`, OPERATIONS_BASE],
    ['admin', `${QUOTATIONS_BASE}/almacen`, QUOTATIONS_BASE],
    ['admin', `${QUOTATIONS_BASE}/almacen/editar`, QUOTATIONS_BASE],
  ] as const)(
    '%s parado en la URL vieja %s termina en %s',
    async (role, vieja, destino) => {
      const router = goTo(role, vieja)
      await waitFor(() => expect(router.state.location.pathname).toBe(destino))
      expect(screen.queryByText(/sin acceso/i)).not.toBeInTheDocument()
    },
  )

  it('sin sesión, una URL vieja lleva al login y guarda el destino', async () => {
    const vieja = `${QUOTATIONS_BASE}/almacen`
    const router = goTo(null, vieja)
    await waitFor(() => expect(router.state.location.pathname).toBe(LOGIN_PATH))
    // Acá corta la guarda del layout, no el desvío por id: por eso el destino sí
    // queda guardado, y después del login el desvío vuelve a correr.
    expect((router.state.location.state as { from?: string } | null)?.from).toBe(vieja)
  })

  it.each([
    ['almacen', ''],
    ['abc', ''],
    ['0', ''],
    ['-3', ''],
    ['1e2', ''],
    ['almacen', '/editar'],
    ['abc', '/editar'],
    ['0', '/editar'],
    ['-3', '/editar'],
    ['1e2', '/editar'],
  ])('el id %s%s no es un entero positivo y desvía al aterrizaje por rol', async (id, cola) => {
    // '1e2' entra a propósito: `Number()` lo acepta como 100, así que validar con
    // Number dejaría pasar un id que la aplicación nunca escribió.
    const router = goTo('admin', `${QUOTATIONS_BASE}/${id}${cola}`)
    await waitFor(() => expect(router.state.location.pathname).toBe(QUOTATIONS_BASE))
  })

  it.each(['', '/editar'])(
    'un id que sí es un entero positivo llega a la página (%s)',
    async (cola) => {
      const router = goTo('admin', `${QUOTATIONS_BASE}/12${cola}`)
      await waitFor(() =>
        expect(router.state.location.pathname).toBe(`${QUOTATIONS_BASE}/12${cola}`),
      )
    },
  )

  // La guarda de rol tiene que seguir adentro del envoltorio: con un id válido,
  // quien no abre cotizaciones ve "Sin acceso", no la pantalla.
  it.each(['', '/editar'])(
    'con un id válido, warehouse_keeper ve "Sin acceso" en %s',
    async (cola) => {
      goTo('warehouse_keeper', `${QUOTATIONS_BASE}/12${cola}`)
      expect(
        await screen.findByRole('heading', { name: /sin acceso a cotizaciones/i }),
      ).toBeInTheDocument()
    },
  )

  // La raíz es una ruta de la aplicación desde la mudanza, no un 302 de nginx.
  it('la raíz sin sesión lleva al login', async () => {
    const router = goTo(null, '/')
    await waitFor(() => expect(router.state.location.pathname).toBe(LOGIN_PATH))
  })

  it('la raíz con sesión aterriza según el rol', async () => {
    const router = goTo('warehouse_keeper', '/')
    await waitFor(() => expect(router.state.location.pathname).toBe(WAREHOUSE_BASE))
  })
  describe('padrón de trabajadores', () => {
    it.each(['admin', 'general_manager', 'operations_manager', 'finance_manager'] as const)(
      '%s abre la búsqueda de trabajadores',
      async (role) => {
        renderRouteAs(role, WORKERS_BASE)
        expect(
          await screen.findByRole('heading', { level: 1, name: /^trabajadores$/i }),
        ).toBeInTheDocument()
      },
    )

    /** El nombre del módulo en el mensaje distingue esta guarda de la de otro módulo. */
    it.each(['sales', 'dispatcher', 'warehouse_keeper'] as const)(
      '%s recibe Sin acceso al escribir la URL de trabajadores',
      async (role) => {
        renderRouteAs(role, WORKERS_BASE)
        expect(await screen.findByText(/sin acceso a trabajadores/i)).toBeInTheDocument()
        expect(screen.queryByLabelText(/buscar trabajador/i)).not.toBeInTheDocument()
      },
    )

    it('sin sesión la URL de trabajadores lleva al login', async () => {
      const router = goTo(null, WORKERS_BASE)
      await waitFor(() => expect(router.state.location.pathname).toBe(LOGIN_PATH))
    })

    it.each(['admin', 'general_manager', 'operations_manager', 'finance_manager'] as const)(
      '%s abre la ficha de un trabajador',
      async (role) => {
        server.use(getWorkerOk(fakeWorkerDetail({ id: 7 })))
        renderRouteAs(role, workerDetailPath(7))
        expect(await screen.findByRole('heading', { level: 1, name: 'Ana Torres Ruiz' })).toBeInTheDocument()
      },
    )

    /** Sin llamada al backend: la guarda corta antes de pedir la ficha. */
    it.each(['sales', 'dispatcher', 'warehouse_keeper'] as const)(
      '%s recibe Sin acceso en la ficha, sin pedirla',
      async (role) => {
        const sink: { ids?: number[] } = {}
        server.use(getWorkerCapture(sink))
        renderRouteAs(role, workerDetailPath(7))
        expect(await screen.findByText(/sin acceso a trabajadores/i)).toBeInTheDocument()
        expect(sink.ids).toEqual([])
      },
    )

    /** Con el almacenero: si la guarda de rol fuera primero, vería "Sin acceso" y no su aterrizaje. */
    it.each(['0', '-3', '1e2', 'abc'])(
      'el id %s de la ficha desvía al aterrizaje antes de evaluar permisos',
      async (id) => {
        const sink: { ids?: number[] } = {}
        server.use(getWorkerCapture(sink))
        const router = goTo('warehouse_keeper', `${WORKERS_BASE}/${id}`)
        await waitFor(() => expect(router.state.location.pathname).toBe(WAREHOUSE_BASE))
        expect(screen.queryByText(/sin acceso/i)).not.toBeInTheDocument()
        expect(sink.ids).toEqual([])
      },
    )

    it('sin sesión la ficha lleva al login', async () => {
      const router = goTo(null, workerDetailPath(7))
      await waitFor(() => expect(router.state.location.pathname).toBe(LOGIN_PATH))
    })

    /** La fila y el endpoint difieren a propósito: la ficha tiene que salir del endpoint. */
    it('desde la búsqueda, la fila lleva a la ficha con los datos del endpoint', async () => {
      const user = userEvent.setup()
      server.use(
        workersSearchPage([fakeWorker({ id: 7, fullName: 'Ana Torres Ruiz', position: 'Despachadora' })]),
        getWorkerOk(fakeWorkerDetail({ id: 7 })),
      )
      const router = goTo('admin', WORKERS_BASE)

      await user.type(await screen.findByLabelText(/buscar trabajador/i), 'ana')
      await user.click(await screen.findByRole('button', { name: /^ver la ficha de ana torres ruiz/i }))

      await waitFor(() => expect(router.state.location.pathname).toBe(workerDetailPath(7)))
      expect(await screen.findByRole('heading', { level: 1, name: 'Ana Torres Ruiz' })).toBeInTheDocument()
      expect(screen.queryByText('Despachadora')).not.toBeInTheDocument()
    })

    it.each(['admin', 'general_manager', 'operations_manager', 'finance_manager'] as const)(
      '%s abre el alta',
      async (role) => {
        renderRouteAs(role, `${WORKERS_BASE}/nuevo`)
        expect(await screen.findByRole('heading', { level: 1, name: 'Nuevo trabajador' })).toBeInTheDocument()
      },
    )

    /** La guarda corta antes de pedir los catálogos del formulario. */
    it.each(['sales', 'dispatcher', 'warehouse_keeper'] as const)(
      '%s recibe Sin acceso en el alta, sin pedir catálogos',
      async (role) => {
        const pedidos: string[] = []
        server.use(
          http.get(`${API}/roles`, () => {
            pedidos.push('roles')
            return HttpResponse.json(ROLES)
          }),
          http.get(`${API}/document-types`, () => {
            pedidos.push('document-types')
            return HttpResponse.json([])
          }),
        )
        renderRouteAs(role, `${WORKERS_BASE}/nuevo`)
        expect(await screen.findByText(/sin acceso a trabajadores/i)).toBeInTheDocument()
        expect(pedidos).toEqual([])
      },
    )

    it('sin sesión el alta lleva al login', async () => {
      const router = goTo(null, `${WORKERS_BASE}/nuevo`)
      await waitFor(() => expect(router.state.location.pathname).toBe(LOGIN_PATH))
    })

    /** "nuevo" es la ruta literal, no un id que caiga en la ficha. */
    it('"nuevo" no se toma como el id de una ficha', async () => {
      const sink: { ids?: number[] } = {}
      server.use(getWorkerCapture(sink))
      renderRouteAs('admin', `${WORKERS_BASE}/nuevo`)
      await screen.findByRole('heading', { level: 1, name: 'Nuevo trabajador' })
      expect(sink.ids).toEqual([])
    })

    it('desde la búsqueda, "Nuevo trabajador" abre el alta', async () => {
      const user = userEvent.setup()
      const router = goTo('finance_manager', WORKERS_BASE)
      await user.click(await screen.findByRole('link', { name: 'Nuevo trabajador' }))
      await waitFor(() => expect(router.state.location.pathname).toBe(`${WORKERS_BASE}/nuevo`))
      expect(await screen.findByRole('heading', { level: 1, name: 'Nuevo trabajador' })).toBeInTheDocument()
    })

    it('un alta termina en la ficha real del creado', async () => {
      const user = userEvent.setup()
      const creado = fakeWorkerDetail({
        id: 57,
        hasUser: false,
        role: { name: 'driver', description: 'Conductor', level: 1, canLogin: false, driverProfile: 'REQUIRED' },
        driver: fakeDriverProfile(),
      })
      server.use(
        http.post(`${API}/workers`, () => HttpResponse.json(creado, { status: 201 })),
        getWorkerOk(creado),
      )
      const router = goTo('admin', `${WORKERS_BASE}/nuevo`)
      await user.type(await screen.findByLabelText('Nombres'), 'Ana')
      await user.type(screen.getByLabelText('Apellido paterno'), 'Torres')
      await user.type(screen.getByLabelText('Apellido materno (opcional)'), 'Ruiz')
      await user.type(screen.getByLabelText('Número de documento'), '45678912')
      await user.selectOptions(screen.getByLabelText('Cargo'), 'Conductor')
      await user.type(screen.getByLabelText('N.° de licencia'), 'Q12345678')
      await user.click(screen.getByRole('button', { name: 'Guardar' }))

      await waitFor(() => expect(router.state.location.pathname).toBe(workerDetailPath(57)))
      expect(await screen.findByRole('heading', { level: 1, name: 'Ana Torres Ruiz' })).toBeInTheDocument()
      expect(screen.getByRole('heading', { level: 2, name: 'Licencia de conducir' })).toBeInTheDocument()
    })

    const OPERADOR = { name: 'operator', description: 'Operador', level: 1, canLogin: false, driverProfile: 'NONE' } as const

    it.each(['admin', 'general_manager', 'operations_manager', 'finance_manager'] as const)(
      '%s abre la edición',
      async (role) => {
        server.use(getWorkerOk(fakeWorkerDetail({ id: 7, role: OPERADOR })))
        renderRouteAs(role, workerEditPath(7))
        expect(await screen.findByRole('heading', { level: 1, name: 'Editar trabajador' })).toBeInTheDocument()
      },
    )

    it.each(['sales', 'dispatcher', 'warehouse_keeper'] as const)(
      '%s recibe Sin acceso en la edición, sin pedir al trabajador',
      async (role) => {
        const sink: { ids?: number[] } = {}
        server.use(getWorkerCapture(sink))
        renderRouteAs(role, workerEditPath(7))
        expect(await screen.findByText(/sin acceso a trabajadores/i)).toBeInTheDocument()
        expect(sink.ids).toEqual([])
      },
    )

    it('sin sesión la edición lleva al login', async () => {
      const router = goTo(null, workerEditPath(7))
      await waitFor(() => expect(router.state.location.pathname).toBe(LOGIN_PATH))
    })

    /** Como en clientes: solo un rol sin acceso distingue "desvió antes" de "mostró sin acceso". */
    it.each(['0', '-3', '1e2', 'abc'])(
      'el id %s de la edición desvía al aterrizaje del rol antes de evaluar permisos',
      async (id) => {
        const router = goTo('warehouse_keeper', `${WORKERS_BASE}/${id}/editar`)
        await waitFor(() => expect(router.state.location.pathname).toBe(WAREHOUSE_BASE))
        expect(screen.queryByText(/sin acceso/i)).not.toBeInTheDocument()
      },
    )

    it('desde la ficha, "Editar" abre la edición del mismo trabajador', async () => {
      const user = userEvent.setup()
      server.use(getWorkerOk(fakeWorkerDetail({ id: 7, role: OPERADOR })))
      const router = goTo('general_manager', workerDetailPath(7))
      await user.click(await screen.findByRole('link', { name: 'Editar' }))
      await waitFor(() => expect(router.state.location.pathname).toBe(workerEditPath(7)))
      expect(await screen.findByRole('heading', { level: 1, name: 'Editar trabajador' })).toBeInTheDocument()
    })

    it('en el alta, Trabajadores queda marcado en el menú', async () => {
      renderRouteAs('admin', `${WORKERS_BASE}/nuevo`)
      await screen.findByRole('heading', { level: 1, name: 'Nuevo trabajador' })
      expect(screen.getByRole('link', { name: /^trabajadores$/i })).toHaveAttribute('aria-current', 'page')
    })

    it('en la ficha, Trabajadores queda marcado en el menú', async () => {
      server.use(getWorkerOk(fakeWorkerDetail({ id: 7 })))
      renderRouteAs('admin', workerDetailPath(7))

      await screen.findByRole('heading', { level: 1, name: 'Ana Torres Ruiz' })
      expect(screen.getByRole('link', { name: /^trabajadores$/i })).toHaveAttribute('aria-current', 'page')
      expect(screen.getByRole('link', { name: /^clientes$/i })).not.toHaveAttribute('aria-current')
    })
  })

  describe('Usuarios', () => {
    it.each(['admin', 'general_manager', 'operations_manager', 'finance_manager'] as const)(
      '%s abre la lista de cuentas',
      async (role) => {
        renderRouteAs(role, USERS_BASE)
        expect(await screen.findByRole('heading', { level: 1, name: /^usuarios$/i })).toBeInTheDocument()
      },
    )

    it.each(['sales', 'dispatcher', 'warehouse_keeper'] as const)(
      '%s recibe Sin acceso a Usuarios al escribir la URL, sin pedir la lista',
      async (role) => {
        let pedidos = 0
        server.use(
          http.get(`${API}/users`, () => {
            pedidos += 1
            return HttpResponse.json([])
          }),
        )
        renderRouteAs(role, USERS_BASE)
        expect(await screen.findByText(/sin acceso a usuarios/i)).toBeInTheDocument()
        expect(pedidos).toBe(0)
      },
    )

    it('sin sesión la URL de Usuarios lleva al login', async () => {
      const router = goTo(null, USERS_BASE)
      await waitFor(() => expect(router.state.location.pathname).toBe(LOGIN_PATH))
    })

    it('en la lista, Usuarios queda marcado en el menú', async () => {
      renderRouteAs('admin', USERS_BASE)
      await screen.findByRole('heading', { level: 1, name: /^usuarios$/i })
      expect(screen.getByRole('link', { name: /^usuarios$/i })).toHaveAttribute('aria-current', 'page')
    })

    it.each(['admin', 'general_manager', 'operations_manager', 'finance_manager'] as const)(
      '%s abre el alta de una cuenta',
      async (role) => {
        renderRouteAs(role, userAccountCreatePath())
        expect(await screen.findByRole('heading', { level: 1, name: 'Nuevo usuario' })).toBeInTheDocument()
      },
    )

    it.each(['sales', 'dispatcher', 'warehouse_keeper'] as const)(
      '%s recibe Sin acceso a Usuarios en el alta',
      async (role) => {
        renderRouteAs(role, userAccountCreatePath())
        expect(await screen.findByText(/sin acceso a usuarios/i)).toBeInTheDocument()
        expect(screen.queryByRole('heading', { name: 'Nuevo usuario' })).not.toBeInTheDocument()
      },
    )

    it('sin sesión el alta lleva al login', async () => {
      const router = goTo(null, userAccountCreatePath())
      await waitFor(() => expect(router.state.location.pathname).toBe(LOGIN_PATH))
    })

    it('en el alta, Usuarios queda marcado en el menú', async () => {
      renderRouteAs('admin', userAccountCreatePath())
      await screen.findByRole('heading', { level: 1, name: 'Nuevo usuario' })
      expect(screen.getByRole('link', { name: /^usuarios$/i })).toHaveAttribute('aria-current', 'page')
    })

    it('"nuevo" no se toma como el id de una cuenta', async () => {
      const sink: { ids?: number[] } = {}
      server.use(getUserAccountCapture(sink))
      renderRouteAs('admin', userAccountCreatePath())
      await screen.findByRole('heading', { level: 1, name: 'Nuevo usuario' })
      expect(sink.ids).toEqual([])
    })

    it.each(['admin', 'general_manager', 'operations_manager', 'finance_manager'] as const)(
      '%s abre el detalle de una cuenta',
      async (role) => {
        server.use(getUserAccountOk(fakeUserAccountDetail({ id: 12 })))
        renderRouteAs(role, userAccountDetailPath(12))
        expect(await screen.findByRole('heading', { level: 1, name: 'jperez' })).toBeInTheDocument()
      },
    )

    it.each(['sales', 'dispatcher', 'warehouse_keeper'] as const)(
      '%s recibe Sin acceso a Usuarios en el detalle, sin pedirlo',
      async (role) => {
        const sink: { ids?: number[] } = {}
        server.use(getUserAccountCapture(sink))
        renderRouteAs(role, userAccountDetailPath(12))
        expect(await screen.findByText(/sin acceso a usuarios/i)).toBeInTheDocument()
        expect(sink.ids).toEqual([])
      },
    )

    /** Con el almacenero: si la guarda de rol fuera primero, vería "Sin acceso" y no su aterrizaje. */
    it.each(['0', '-3', '1e2', 'abc'])(
      'el id %s del detalle desvía al aterrizaje antes de evaluar permisos',
      async (id) => {
        const sink: { ids?: number[] } = {}
        server.use(getUserAccountCapture(sink))
        const router = goTo('warehouse_keeper', `${USERS_BASE}/${id}`)
        await waitFor(() => expect(router.state.location.pathname).toBe(WAREHOUSE_BASE))
        expect(screen.queryByText(/sin acceso/i)).not.toBeInTheDocument()
        expect(sink.ids).toEqual([])
      },
    )

    it('sin sesión el detalle lleva al login', async () => {
      const router = goTo(null, userAccountDetailPath(12))
      await waitFor(() => expect(router.state.location.pathname).toBe(LOGIN_PATH))
    })

    /** La fila y el endpoint difieren a propósito: el detalle tiene que salir del endpoint. */
    it('desde la lista, la fila lleva al detalle con los datos del endpoint', async () => {
      const user = userEvent.setup()
      const fila = fakeUserAccount({
        id: 12,
        role: { name: 'operations_manager', description: 'Cargo de la fila', level: 3, canLogin: true, driverProfile: 'NONE' },
      })
      server.use(
        http.get(`${API}/users`, () => HttpResponse.json([fila])),
        getUserAccountOk(fakeUserAccountDetail({ id: 12 })),
      )
      const router = goTo('admin', USERS_BASE)

      await user.click(await screen.findByRole('button', { name: /^ver la cuenta jperez /i }))

      await waitFor(() => expect(router.state.location.pathname).toBe(userAccountDetailPath(12)))
      expect(await screen.findByRole('heading', { level: 1, name: 'jperez' })).toBeInTheDocument()
      expect(screen.getByText('Juan Pérez Quispe · Gerente de Operaciones')).toBeInTheDocument()
      expect(screen.queryByText('Cargo de la fila')).not.toBeInTheDocument()
    })

    it('en el detalle, Usuarios queda marcado en el menú', async () => {
      server.use(getUserAccountOk(fakeUserAccountDetail({ id: 12 })))
      renderRouteAs('admin', userAccountDetailPath(12))

      await screen.findByRole('heading', { level: 1, name: 'jperez' })
      expect(screen.getByRole('link', { name: /^usuarios$/i })).toHaveAttribute('aria-current', 'page')
      expect(screen.getByRole('link', { name: /^trabajadores$/i })).not.toHaveAttribute('aria-current')
    })
  })

  describe('Flota', () => {
    it.each(['admin', 'general_manager', 'operations_manager', 'finance_manager'] as const)(
      '%s entra a la lista de la flota',
      async (role) => {
        renderRouteAs(role, FLEET_BASE)
        expect(await screen.findByRole('heading', { level: 1, name: /^flota$/i })).toBeInTheDocument()
      },
    )

    it.each(['sales', 'dispatcher', 'warehouse_keeper'] as const)(
      '%s recibe Sin acceso a Flota al escribir la URL, sin pedir la lista',
      async (role) => {
        let pedidos = 0
        server.use(
          http.get(`${API}/fleet-units`, () => {
            pedidos += 1
            return HttpResponse.json([])
          }),
        )
        renderRouteAs(role, FLEET_BASE)
        expect(await screen.findByText(/sin acceso a flota/i)).toBeInTheDocument()
        expect(pedidos).toBe(0)
      },
    )

    it('sin sesión la URL de la flota lleva al login', async () => {
      const router = goTo(null, FLEET_BASE)
      await waitFor(() => expect(router.state.location.pathname).toBe(LOGIN_PATH))
    })

    it('en la lista, Flota queda marcado en el menú', async () => {
      renderRouteAs('finance_manager', FLEET_BASE)
      await screen.findByRole('heading', { level: 1, name: /^flota$/i })
      expect(screen.getByRole('link', { name: /^flota$/i })).toHaveAttribute('aria-current', 'page')
    })

    it.each(['admin', 'general_manager', 'operations_manager', 'finance_manager'] as const)(
      '%s abre la ficha de una unidad',
      async (role) => {
        server.use(fleetUnitDetailOk(fakeFleetUnitDetailOfKind('TRAILER')))
        renderRouteAs(role, fleetUnitDetailPath('TRAILER', 9))
        expect(await screen.findByRole('heading', { level: 1, name: 'Carreta ZC2345' })).toBeInTheDocument()
      },
    )

    it.each(['sales', 'dispatcher', 'warehouse_keeper'] as const)(
      '%s recibe Sin acceso a Flota en la ficha de una unidad, sin pedirla',
      async (role) => {
        const sink: FleetUnitDetailSink = {}
        server.use(fleetUnitDetailOk(fakeFleetUnitDetail(), sink))
        renderRouteAs(role, fleetUnitDetailPath('TRACTOR', 5))
        expect(await screen.findByText(/sin acceso a flota/i)).toBeInTheDocument()
        expect(sink.calls).toEqual([])
      },
    )

    /** Con un cargo que no abre la flota: "Sin acceso" diría que la guarda de cargo corrió primero. */
    it.each(['camiones/5', 'tracto/5', 'Tractos/5', 'tractos/abc', 'tractos/0', 'tractos/1e2', 'carretas/-3'])(
      'un tipo o un id que no existen llevan a la pantalla de siempre, antes que la guarda de cargo: %s',
      async (resto) => {
        const router = goTo('sales', `${FLEET_BASE}/${resto}`)
        await waitFor(() => expect(router.state.location.pathname).toBe(landingPathFor('sales')))
        expect(screen.queryByText(/sin acceso a flota/i)).not.toBeInTheDocument()
      },
    )

    it.each([
      ['tractos/12', 'Tracto ZT1234'],
      ['carretas/12', 'Carreta ZC2345'],
      ['escoltas/12', 'Escolta ZE9876'],
    ])('un tipo y un id válidos llegan a la ficha: %s', async (resto, titulo) => {
      server.use(fleetUnitDetailByKind())
      const router = goTo('admin', `${FLEET_BASE}/${resto}`)
      await screen.findByRole('heading', { level: 1, name: titulo })
      expect(router.state.location.pathname).toBe(`${FLEET_BASE}/${resto}`)
    })

    it('sin sesión la ficha de una unidad lleva al login', async () => {
      const router = goTo(null, fleetUnitDetailPath('ESCORT', 3))
      await waitFor(() => expect(router.state.location.pathname).toBe(LOGIN_PATH))
    })

    it.each(['admin', 'general_manager', 'operations_manager', 'finance_manager'] as const)(
      '%s ve "Nueva unidad" en la lista y llega con él al alta',
      async (role) => {
        const user = userEvent.setup()
        const router = goTo(role, FLEET_BASE)
        await user.click(await screen.findByRole('link', { name: 'Nueva unidad' }))
        expect(await screen.findByRole('heading', { level: 1, name: 'Nueva unidad' })).toBeInTheDocument()
        expect(router.state.location.pathname).toBe(fleetUnitCreatePath())
      },
    )

    it.each(['sales', 'dispatcher', 'warehouse_keeper'] as const)(
      '%s recibe Sin acceso a Flota en el alta de una unidad, sin enviar nada',
      async (role) => {
        const sink: FleetUnitCreateSink = {}
        server.use(createFleetUnitCapture(sink))
        renderRouteAs(role, fleetUnitCreatePath())
        expect(await screen.findByText(/sin acceso a flota/i)).toBeInTheDocument()
        expect(screen.queryByRole('heading', { level: 1, name: 'Nueva unidad' })).not.toBeInTheDocument()
        expect(sink.bodies).toEqual([])
      },
    )

    it('sin sesión el alta de una unidad lleva al login', async () => {
      const router = goTo(null, fleetUnitCreatePath())
      await waitFor(() => expect(router.state.location.pathname).toBe(LOGIN_PATH))
    })

    it('en el alta de una unidad, Flota queda marcado en el menú', async () => {
      renderRouteAs('finance_manager', fleetUnitCreatePath())
      await screen.findByRole('heading', { level: 1, name: 'Nueva unidad' })
      expect(screen.getByRole('link', { name: /^flota$/i })).toHaveAttribute('aria-current', 'page')
    })

    it.each(['admin', 'general_manager', 'operations_manager', 'finance_manager'] as const)(
      '%s ve "Editar" en la ficha y llega con él a la edición',
      async (role) => {
        const user = userEvent.setup()
        server.use(fleetUnitDetailOk(fakeFleetUnitDetailOfKind('TRAILER')))
        const router = goTo(role, fleetUnitDetailPath('TRAILER', 9))
        await user.click(await screen.findByRole('link', { name: 'Editar' }))
        expect(await screen.findByRole('heading', { level: 1, name: 'Editar Carreta ZC2345' })).toBeInTheDocument()
        expect(router.state.location.pathname).toBe(fleetUnitEditPath('TRAILER', 9))
      },
    )

    it.each(['sales', 'dispatcher', 'warehouse_keeper'] as const)(
      '%s recibe Sin acceso a Flota en la edición de una unidad, sin pedirla',
      async (role) => {
        const sink: FleetUnitDetailSink = {}
        server.use(fleetUnitDetailOk(fakeFleetUnitDetail(), sink))
        renderRouteAs(role, fleetUnitEditPath('TRACTOR', 5))
        expect(await screen.findByText(/sin acceso a flota/i)).toBeInTheDocument()
        expect(sink.calls).toEqual([])
      },
    )

    it.each(['camiones/5', 'tractos/abc', 'tractos/0', 'carretas/-3'])(
      'en la edición, un tipo o un id inválidos van a la pantalla de siempre, antes que la guarda de cargo: %s',
      async (resto) => {
        const router = goTo('sales', `${FLEET_BASE}/${resto}/editar`)
        await waitFor(() => expect(router.state.location.pathname).toBe(landingPathFor('sales')))
        expect(screen.queryByText(/sin acceso a flota/i)).not.toBeInTheDocument()
      },
    )

    it('sin sesión la edición de una unidad lleva al login', async () => {
      const router = goTo(null, fleetUnitEditPath('ESCORT', 3))
      await waitFor(() => expect(router.state.location.pathname).toBe(LOGIN_PATH))
    })

    it('en la edición de una unidad, Flota queda marcado en el menú', async () => {
      server.use(fleetUnitDetailOk(fakeFleetUnitDetail()))
      renderRouteAs('finance_manager', fleetUnitEditPath('TRACTOR', 5))
      await screen.findByRole('heading', { level: 1, name: 'Editar Tracto ZT1234' })
      expect(screen.getByRole('link', { name: /^flota$/i })).toHaveAttribute('aria-current', 'page')
    })

    it('en la ficha de una unidad, Flota queda marcado en el menú', async () => {
      server.use(fleetUnitDetailOk(fakeFleetUnitDetail()))
      renderRouteAs('finance_manager', fleetUnitDetailPath('TRACTOR', 5))
      await screen.findByRole('heading', { level: 1, name: 'Tracto ZT1234' })
      expect(screen.getByRole('link', { name: /^flota$/i })).toHaveAttribute('aria-current', 'page')
    })
  })

  describe('maestro de clientes', () => {
    it.each(['admin', 'general_manager', 'operations_manager'] as const)(
      '%s abre la búsqueda de clientes',
      async (role) => {
        renderRouteAs(role, CLIENTS_BASE)
        expect(await screen.findByRole('heading', { level: 1, name: /^clientes$/i })).toBeInTheDocument()
      },
    )

    /**
     * El nombre del módulo en el mensaje no es decorado: sin él la pantalla diría
     * "Sin acceso" a secas, y este caso pasaría igual con la guarda apuntando al
     * módulo equivocado.
     */
    it.each(['sales', 'dispatcher', 'finance_manager', 'warehouse_keeper'] as const)(
      '%s recibe Sin acceso al escribir la URL de clientes',
      async (role) => {
        renderRouteAs(role, CLIENTS_BASE)
        expect(await screen.findByText(/sin acceso a clientes/i)).toBeInTheDocument()
      },
    )

    it.each(['admin', 'general_manager', 'operations_manager'] as const)(
      '%s abre el formulario de un cliente',
      async (role) => {
        renderRouteAs(role, `${CLIENTS_BASE}/7/editar`)
        expect(await screen.findByLabelText('Razón social')).toBeInTheDocument()
      },
    )

    /**
     * El rol elegido es todo el caso. Con uno permitido, el desvío se vería igual
     * con las guardas en cualquier orden, porque pasaría la de permisos y caería
     * igual en su aterrizaje: solo un rol que NO puede abrir clientes distingue
     * "desvió antes" de "mostró sin acceso".
     *
     * El `1e2` entra a propósito: convertido a número da 100, así que validar con
     * una conversión en vez de con el texto dejaría pasar un id que la aplicación
     * nunca escribió.
     */
    it.each(['0', '-3', '1e2', 'abc'])(
      'el id %s desvía al aterrizaje del rol antes de evaluar permisos',
      async (id) => {
        const router = goTo('warehouse_keeper', `${CLIENTS_BASE}/${id}/editar`)
        await waitFor(() => expect(router.state.location.pathname).toBe(WAREHOUSE_BASE))
        expect(screen.queryByText(/sin acceso/i)).not.toBeInTheDocument()
      },
    )

    it.each(['sales', 'dispatcher', 'finance_manager', 'warehouse_keeper'] as const)(
      '%s no abre el formulario de un cliente',
      async (role) => {
        renderRouteAs(role, `${CLIENTS_BASE}/7/editar`)
        expect(await screen.findByText(/sin acceso a clientes/i)).toBeInTheDocument()
      },
    )

    it.each(['admin', 'general_manager', 'operations_manager'] as const)(
      '%s abre el detalle de un cliente',
      async (role) => {
        renderRouteAs(role, `${CLIENTS_BASE}/7`)
        expect(await screen.findByRole('heading', { level: 1 })).toHaveTextContent('ACME S.A.C.')
      },
    )

    /**
     * Los cuatro roles, no uno. Con `warehouse_keeper` solo, ensanchar la lista a
     * la de cotizaciones pasaría sin que nada falle, y esa lista incluye a
     * ventas, que es justo a quien esta pantalla no se le abre.
     */
    it.each(['sales', 'dispatcher', 'finance_manager', 'warehouse_keeper'] as const)(
      '%s no abre el detalle de un cliente',
      async (role) => {
        renderRouteAs(role, `${CLIENTS_BASE}/7`)
        expect(await screen.findByText(/sin acceso a clientes/i)).toBeInTheDocument()
      },
    )


    /**
     * El destino de un `navigate()` se mide contra la tabla REAL de rutas, no
     * contra la que declara el test de una pantalla.
     *
     * El test de la pantalla de edición se fabrica su propia tabla, así que por
     * construcción no puede notar que el router no tenga el destino: pasaría
     * igual apuntando a una URL inexistente, y el usuario terminaría en el
     * aterrizaje de su rol después de guardar. Esta red vive acá, que es donde
     * se monta el router de verdad.
     */
    it('guardar una edición aterriza en el detalle, contra la tabla real de rutas', async () => {
      const user = userEvent.setup()
      server.use(
        http.get(`${API}/clients/:id`, ({ params }) =>
          HttpResponse.json(fakeClient({ id: Number(params.id) })),
        ),
        http.put(`${API}/clients/:id`, ({ params }) =>
          HttpResponse.json(fakeClient({ id: Number(params.id), name: 'ACME CORREGIDA' })),
        ),
      )
      const router = goTo('admin', `${CLIENTS_BASE}/7/editar`)

      await user.type(await screen.findByLabelText('Razón social'), 'X')
      await user.click(screen.getByRole('button', { name: /guardar/i }))

      await waitFor(() => expect(router.state.location.pathname).toBe(`${CLIENTS_BASE}/7`))
      // Y esa URL rinde el detalle de verdad: sin la ruta en la tabla, el comodín
      // mandaría al aterrizaje del rol y el camino terminaría en otra pantalla.
      expect(await screen.findByRole('link', { name: /^editar$/i })).toBeInTheDocument()
    })

    it.each(['0', '-3', '1e2', 'abc'])(
      'el id %s del detalle desvía al aterrizaje del rol',
      async (id) => {
        const router = goTo('warehouse_keeper', `${CLIENTS_BASE}/${id}`)
        await waitFor(() => expect(router.state.location.pathname).toBe(WAREHOUSE_BASE))
        expect(screen.queryByText(/sin acceso/i)).not.toBeInTheDocument()
      },
    )

  })

})

/**
 * La sesión que deja el ingreso es la que usan las pantallas hasta recargar: si perdiera el
 * trabajador, la propia ficha volvería a ofrecer la baja sin que ningún otro test lo note.
 */
describe('router: la propia ficha después de iniciar sesión', () => {
  beforeEach(() => {
    tokenStorage.clear()
  })

  it('la sesión del ingreso reconoce la propia ficha: no ofrece Desactivar', async () => {
    const user = userEvent.setup()
    server.use(getWorkerOk(fakeWorkerDetail({ id: fakeUser.workerId, role: ROLES[0], isActive: true })))
    const router = createMemoryRouter(routes, { initialEntries: [workerDetailPath(fakeUser.workerId)] })
    render(
      <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
        <ThemeProvider>
          <AuthProvider>
            <RouterProvider router={router} />
          </AuthProvider>
        </ThemeProvider>
      </QueryClientProvider>,
    )
    await waitFor(() => expect(router.state.location.pathname).toBe(LOGIN_PATH))
    await user.type(await screen.findByLabelText('Usuario'), 'admin')
    await user.type(screen.getByLabelText('Contraseña'), 'clave-de-prueba')
    await user.click(screen.getByRole('button', { name: 'Iniciar sesión' }))

    // Editar aparece recién con la sesión cargada: antes faltaría todo por otra razón.
    expect(await screen.findByRole('link', { name: 'Editar' }, { timeout: 4000 })).toBeInTheDocument()
    expect(router.state.location.pathname).toBe(workerDetailPath(fakeUser.workerId))
    expect(screen.queryByRole('button', { name: /Desactivar|Reactivar/ })).not.toBeInTheDocument()
  })
})
