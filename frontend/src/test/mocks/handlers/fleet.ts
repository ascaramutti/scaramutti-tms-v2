import { delay, http, HttpResponse } from 'msw'
import type {
  FleetUnitCreateRequest,
  FleetUnitDetailResponse,
  FleetUnitKind,
  FleetUnitUpdateRequest,
  UserRef,
} from '../../../api'

const API = 'http://localhost:8080/api/v1'

export const CREADORA: UserRef = {
  id: 31,
  username: 'vtorres',
  fullName: 'Valeria Torres Ríos',
  position: 'Gerente de Operaciones',
}

export const MODIFICADOR: UserRef = {
  id: 47,
  username: 'jperez',
  fullName: 'Jorge Pérez Salas',
  position: 'Jefe de Finanzas',
}

/**
 * Ficha de una unidad (`GET /fleet-units/{kind}/{id}`): un tracto activo con todos sus datos, cada
 * uno distinto de los demás. Los instantes caen de noche en Lima: fuera de esa zona dan el día siguiente.
 */
export function fakeFleetUnitDetail(overrides: Partial<FleetUnitDetailResponse> = {}): FleetUnitDetailResponse {
  return {
    kind: 'TRACTOR',
    id: 5,
    plate: 'ZT1234',
    hasOfficialPlate: true,
    brand: 'Volvo',
    model: 'FH',
    year: 2019,
    detail: 'brazo grúa',
    trailerFamily: null,
    isActive: true,
    deactivationReason: null,
    deactivatedAt: null,
    deactivatedBy: null,
    activeServices: [],
    createdBy: CREADORA,
    createdAt: '2025-12-03T03:30:00Z',
    updatedBy: MODIFICADOR,
    updatedAt: '2026-11-11T04:10:00Z',
    ...overrides,
  }
}

const POR_TIPO: Record<FleetUnitKind, Partial<FleetUnitDetailResponse>> = {
  TRACTOR: {},
  TRAILER: {
    kind: 'TRAILER',
    id: 9,
    plate: 'ZC2345',
    brand: 'Randon',
    model: null,
    year: null,
    detail: 'c/ motor 45',
    trailerFamily: 'CAMACUNA',
  },
  ESCORT: { kind: 'ESCORT', id: 3, plate: 'ZE9876', brand: 'Toyota', model: 'Hilux', year: 2021, detail: 'baliza nueva' },
}

/** Una unidad que la base puede tener, del tipo pedido: una carreta sin modelo ni año y con su familia. */
export function fakeFleetUnitDetailOfKind(kind: FleetUnitKind) {
  return fakeFleetUnitDetail(POR_TIPO[kind])
}

export type FleetUnitDetailSink = { calls?: { kind: string; id: string }[] }

function problema(code: string, status: number, detail: string) {
  return HttpResponse.json(
    { type: `urn:tms:error:${code.toLowerCase()}`, title: 'Error', status, code, detail, traceId: 'test' },
    { status, headers: { 'Content-Type': 'application/problem+json' } },
  )
}

/** Anota cada pedido con su tipo y su id, tal como llegaron en la URL. */
function contando(sink: FleetUnitDetailSink | undefined, respuesta: () => Response) {
  if (sink) sink.calls = []
  return http.get(`${API}/fleet-units/:kind/:id`, ({ params }) => {
    if (sink) sink.calls = [...(sink.calls ?? []), { kind: String(params.kind), id: String(params.id) }]
    return respuesta()
  })
}

export function fleetUnitDetailOk(unit: FleetUnitDetailResponse, sink?: FleetUnitDetailSink) {
  return contando(sink, () => HttpResponse.json(unit))
}

/** Responde la unidad del tipo que llega en la URL. */
export function fleetUnitDetailByKind() {
  return http.get(`${API}/fleet-units/:kind/:id`, ({ params }) =>
    HttpResponse.json(fakeFleetUnitDetailOfKind(params.kind as FleetUnitKind)),
  )
}

export function fleetUnitDetailNotFound(sink?: FleetUnitDetailSink) {
  return contando(sink, () => problema('FLT-001', 404, 'Unidad no encontrada'))
}

export function fleetUnitDetailForbidden(sink?: FleetUnitDetailSink) {
  return contando(sink, () => problema('COM-003', 403, 'No tiene permisos para acceder a este recurso'))
}

export function fleetUnitDetailProblem(status: number, detail: string, sink?: FleetUnitDetailSink) {
  return contando(sink, () => problema('COM-999', status, detail))
}

export function fleetUnitDetailError(status = 500, sink?: FleetUnitDetailSink) {
  return contando(sink, () => HttpResponse.json({ status }, { status }))
}

export type FleetUnitCreateSink = { bodies?: FleetUnitCreateRequest[] }

/** El alta responde la unidad dada (o una que repite lo enviado) y guarda cada cuerpo. */
export function createFleetUnitCapture(sink: FleetUnitCreateSink, response?: FleetUnitDetailResponse, ms = 0) {
  sink.bodies = []
  return http.post(`${API}/fleet-units`, async ({ request }) => {
    const body = (await request.json()) as FleetUnitCreateRequest
    sink.bodies = [...(sink.bodies ?? []), body]
    if (ms) await delay(ms)
    return HttpResponse.json(
      response ??
        fakeFleetUnitDetail({
          kind: body.kind,
          id: 77,
          plate: 'ZT5555',
          brand: body.brand ?? null,
          model: body.model ?? null,
          year: body.year ?? null,
          detail: body.detail ?? null,
          trailerFamily: body.trailerFamily ?? null,
          updatedBy: null,
        }),
      { status: 201 },
    )
  })
}

/** Un error del alta, con el detail que mandaría el servidor y, si viene, su lista de campos. */
export function createFleetUnitProblem(
  code: string,
  status: number,
  detail: string,
  sink?: FleetUnitCreateSink,
  errors?: { field: string; message: string }[],
) {
  if (sink) sink.bodies = []
  return http.post(`${API}/fleet-units`, async ({ request }) => {
    if (sink) sink.bodies = [...(sink.bodies ?? []), (await request.json()) as FleetUnitCreateRequest]
    return HttpResponse.json(
      { type: `urn:tms:error:${code.toLowerCase()}`, title: 'Error', status, code, detail, traceId: 'test', ...(errors && { errors }) },
      { status, headers: { 'Content-Type': 'application/problem+json' } },
    )
  })
}

export function createFleetUnitNetworkError() {
  return http.post(`${API}/fleet-units`, () => HttpResponse.error())
}

export type FleetUnitUpdateSink = { calls?: { kind: string; id: string; body: FleetUnitUpdateRequest }[] }

/** La edición responde la unidad dada (o la del tipo de la URL con lo enviado) y guarda cada pedido. */
export function updateFleetUnitCapture(sink: FleetUnitUpdateSink, response?: FleetUnitDetailResponse, ms = 0) {
  sink.calls = []
  return http.put(`${API}/fleet-units/:kind/:id`, async ({ params, request }) => {
    const body = (await request.json()) as FleetUnitUpdateRequest
    sink.calls = [...(sink.calls ?? []), { kind: String(params.kind), id: String(params.id), body }]
    if (ms) await delay(ms)
    return HttpResponse.json(
      response ??
        fakeFleetUnitDetail({
          ...fakeFleetUnitDetailOfKind(params.kind as FleetUnitKind),
          id: Number(params.id),
          plate: body.plate.replace(/[\s-]/g, '').toUpperCase(),
          hasOfficialPlate: /\d/.test(body.plate),
          brand: body.brand ?? null,
          model: body.model ?? null,
          year: body.year ?? null,
          detail: body.detail ?? null,
          trailerFamily: body.trailerFamily ?? null,
        }),
    )
  })
}

/** Un error de la edición, con el detail que mandaría el servidor y, si viene, su lista de campos. */
export function updateFleetUnitProblem(
  code: string,
  status: number,
  detail: string,
  sink?: FleetUnitUpdateSink,
  errors?: { field: string; message: string }[],
) {
  if (sink) sink.calls = []
  return http.put(`${API}/fleet-units/:kind/:id`, async ({ params, request }) => {
    const body = (await request.json()) as FleetUnitUpdateRequest
    if (sink) sink.calls = [...(sink.calls ?? []), { kind: String(params.kind), id: String(params.id), body }]
    return HttpResponse.json(
      { type: `urn:tms:error:${code.toLowerCase()}`, title: 'Error', status, code, detail, traceId: 'test', ...(errors && { errors }) },
      { status, headers: { 'Content-Type': 'application/problem+json' } },
    )
  })
}

export function updateFleetUnitNetworkError() {
  return http.put(`${API}/fleet-units/:kind/:id`, () => HttpResponse.error())
}

export type FleetUnitStatusAction = 'deactivate' | 'reactivate'

export type FleetUnitStatusSink = {
  calls?: { action: FleetUnitStatusAction; kind: string; id: string; body: string; contentType: string | null }[]
}

async function anotarCambioDeEstado(
  sink: FleetUnitStatusSink | undefined,
  action: FleetUnitStatusAction,
  params: Record<string, string | readonly string[] | undefined>,
  request: Request,
) {
  // El cuerpo crudo: la reactivación no manda ninguno, y un objeto vacío se notaría.
  const body = await request.text()
  if (sink) {
    sink.calls = [
      ...(sink.calls ?? []),
      { action, kind: String(params.kind), id: String(params.id), body, contentType: request.headers.get('content-type') },
    ]
  }
  return body
}

/**
 * Dar de baja o reactivar: responde la unidad dada o, sin ella, la del tipo de la URL en el estado
 * pedido, y guarda cada pedido.
 */
export function changeFleetUnitStatusCapture(
  action: FleetUnitStatusAction,
  sink: FleetUnitStatusSink,
  response?: FleetUnitDetailResponse,
  ms = 0,
) {
  sink.calls = []
  return http.post(`${API}/fleet-units/:kind/:id/${action}`, async ({ params, request }) => {
    const body = await anotarCambioDeEstado(sink, action, params, request)
    if (ms) await delay(ms)
    const base = { ...fakeFleetUnitDetailOfKind(params.kind as FleetUnitKind), id: Number(params.id) }
    return HttpResponse.json(
      response ??
        fakeFleetUnitDetail(
          action === 'deactivate'
            ? {
                ...base,
                isActive: false,
                deactivationReason: (JSON.parse(body) as { reason: string }).reason,
                deactivatedAt: '2026-12-11T15:00:00Z',
                deactivatedBy: MODIFICADOR,
              }
            : base,
        ),
    )
  })
}

/** Un error de dar de baja o de reactivar, con el detail que mandaría el servidor. */
export function changeFleetUnitStatusProblem(
  action: FleetUnitStatusAction,
  code: string,
  status: number,
  detail: string,
  sink?: FleetUnitStatusSink,
  ms = 0,
) {
  if (sink) sink.calls = []
  return http.post(`${API}/fleet-units/:kind/:id/${action}`, async ({ params, request }) => {
    await anotarCambioDeEstado(sink, action, params, request)
    if (ms) await delay(ms)
    return problema(code, status, detail)
  })
}

export function changeFleetUnitStatusNetworkError(action: FleetUnitStatusAction) {
  return http.post(`${API}/fleet-units/:kind/:id/${action}`, () => HttpResponse.error())
}
