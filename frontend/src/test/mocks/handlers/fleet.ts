import { http, HttpResponse } from 'msw'
import type { FleetUnitDetailResponse, FleetUnitKind, UserRef } from '../../../api'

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
