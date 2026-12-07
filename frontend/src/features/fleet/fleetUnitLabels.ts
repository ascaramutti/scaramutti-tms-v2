import type { FleetUnitResponse, TrailerFamily } from '../../api'

/** En minúsculas, cada nombre es el valor con espacios: es el texto contra el que busca el servidor. */
export const TRAILER_FAMILY_LABEL: Record<TrailerFamily, string> = {
  PLATAFORMA: 'Plataforma',
  PLATAFORMA_EXTENSIBLE: 'Plataforma extensible',
  PLATAFORMA_CONTAINERA: 'Plataforma containera',
  CAMABAJA: 'Camabaja',
  CAMACUNA: 'Camacuna',
  MODULAR: 'Modular',
}

export const FLEET_NO_VALUE = '\u2014'

const SEPARATOR = ' · '

function filledParts(...parts: (string | number | null | undefined)[]): string[] {
  return parts.flatMap((part) => (part == null ? [] : [String(part).trim()])).filter((part) => part !== '')
}

type DescribedFleetUnit = Pick<FleetUnitResponse, 'kind' | 'brand' | 'model' | 'year' | 'detail' | 'trailerFamily'>

/** Lo que la unidad tenga, en una línea; `null` si no tiene nada. */
export function fleetUnitDescription(unit: DescribedFleetUnit): string | null {
  const parts =
    unit.kind === 'TRAILER'
      ? filledParts(unit.trailerFamily ? TRAILER_FAMILY_LABEL[unit.trailerFamily] : null, unit.detail, unit.brand)
      : filledParts(filledParts(unit.brand, unit.model).join(' '), unit.year, unit.detail)
  return parts.length > 0 ? parts.join(SEPARATOR) : null
}

/** La línea bajo el título de la ficha: la descripción no entra, ya tiene su renglón en los datos. */
export function fleetUnitSubtitle(unit: DescribedFleetUnit): string | null {
  return fleetUnitDescription({ ...unit, detail: null })
}
