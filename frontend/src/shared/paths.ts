import type { FleetUnitKind } from '../api'

/**
 * Las rutas de la SPA, en un solo lugar.
 *
 * Todo lo que en el código dice una URL de la aplicación sale de acá: el router,
 * la barra lateral, los `navigate`, los enlaces y la recarga al login del 401.
 * Fuera de este módulo no queda escrita ninguna, y una guarda de la suite lo
 * verifica en cada corrida.
 *
 * Cada una se declara con su valor entero y no compuesta desde una base común:
 * hasta la mudanza de 2026-09 la aplicación se servía bajo un prefijo heredado
 * de cuando convivía con la v1 detrás de un gateway, y ese prefijo era la base.
 * Ahora la SPA es la raíz del dominio, así que una base no agregaría nada y
 * componer desde una cadena vacía solo invita a la barra doble.
 */

/** Ingreso. Es también a donde vuelve la aplicación cuando la API da un 401. */
export const LOGIN_PATH = '/login'

/** Administrar cuenta. Hoy tiene una sola pantalla, pero es un subárbol. */
export const ACCOUNT_BASE = '/cuenta'

/** Cambio de contraseña, la única pantalla de "administrar cuenta". */
export const CHANGE_PASSWORD_PATH = `${ACCOUNT_BASE}/cambiar-contrasena`

/**
 * Módulo de cotizaciones. Es el único que conserva sus URL en la mudanza: el
 * prefijo viejo llevaba su nombre, así que para este módulo no cambió nada.
 */
export const QUOTATIONS_BASE = '/cotizaciones'

/**
 * Módulo Clientes. Raíz propia y no un hijo de cotizaciones: el maestro de
 * clientes lo consultan cotizaciones y operaciones, y quién lo edita no es quién
 * cotiza.
 */
export const CLIENTS_BASE = '/clientes'

/** Módulo Trabajadores: el padrón de personas de la empresa, con raíz propia como clientes. */
export const WORKERS_BASE = '/trabajadores'

export const USERS_BASE = '/usuarios'

export const FLEET_BASE = '/flota'

/** Módulo Almacén. */
export const WAREHOUSE_BASE = '/almacen'

/** Módulo Operaciones. */
export const OPERATIONS_BASE = '/operaciones'

/**
 * Los detalles con id se arman con una función solo donde varios sitios
 * construyen la misma URL; donde hay uno o dos, se compone con la base y se lee
 * igual de bien sin sumar vocabulario.
 */
export function quotationDetailPath(id: number | string): string {
  return `${QUOTATIONS_BASE}/${id}`
}

export function warehouseProductPath(id: number | string): string {
  return `${WAREHOUSE_BASE}/productos/${id}`
}

export function workerDetailPath(id: number | string): string {
  return `${WORKERS_BASE}/${id}`
}

export function workerEditPath(id: number | string): string {
  return `${WORKERS_BASE}/${id}/editar`
}

export function userAccountDetailPath(id: number | string): string {
  return `${USERS_BASE}/${id}`
}

export function userAccountCreatePath(): string {
  return `${USERS_BASE}/nuevo`
}

const FLEET_UNIT_KIND_SEGMENTS: Record<FleetUnitKind, string> = {
  TRACTOR: 'tractos',
  TRAILER: 'carretas',
  ESCORT: 'escoltas',
}

export function fleetUnitDetailPath(kind: FleetUnitKind, id: number | string): string {
  return `${FLEET_BASE}/${FLEET_UNIT_KIND_SEGMENTS[kind]}/${id}`
}

export function fleetUnitEditPath(kind: FleetUnitKind, id: number | string): string {
  return `${fleetUnitDetailPath(kind, id)}/editar`
}

export function fleetUnitCreatePath(): string {
  return `${FLEET_BASE}/nueva`
}

export function fleetUnitKindFromSegment(segment: string | undefined): FleetUnitKind | undefined {
  return (Object.keys(FLEET_UNIT_KIND_SEGMENTS) as FleetUnitKind[]).find(
    (kind) => FLEET_UNIT_KIND_SEGMENTS[kind] === segment,
  )
}
