import type { ReactNode } from 'react'
import { useParams } from 'react-router-dom'
import { LandingRedirect } from '../../shared/auth/LandingRedirect'
import { fleetUnitKindFromSegment } from '../../shared/paths'

/** Antes que la guarda de cargo: un tipo que no existe no es un problema de permisos. */
export function RequireFleetUnitKind({ children }: { children: ReactNode }) {
  const { tipo } = useParams<{ tipo: string }>()
  if (fleetUnitKindFromSegment(tipo) === undefined) {
    return <LandingRedirect />
  }
  return <>{children}</>
}
