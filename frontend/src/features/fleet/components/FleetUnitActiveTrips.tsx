import { Link } from 'react-router-dom'
import type { FleetUnitActiveService } from '../../../api'
import { useAuth } from '../../../shared/auth/AuthContext'
import { canRoleOpenPath } from '../../../shared/auth/canRoleOpenPath'
import { OPERATIONS_BASE } from '../../../shared/paths'
import { ServiceStatusBadge } from '../../operations/components/ServiceStatusBadge'
import { DetailCard } from '../../operations/components/detail/DetailCard'

const LINK =
  'rounded font-medium text-accent hover:text-accent-hover hover:underline focus:outline-none focus-visible:ring-2 focus-visible:ring-focus'

export function FleetUnitActiveTrips({ services }: { services: FleetUnitActiveService[] }) {
  const { user } = useAuth()
  return (
    <DetailCard title="Viajes en curso" headingId="unidad-viajes">
      <ul className="mt-2 divide-y divide-border">
        {services.map((service) => {
          const path = `${OPERATIONS_BASE}/servicios/${service.id}`
          return (
            <li key={service.id} className="flex items-center gap-3 py-2 text-sm">
              {canRoleOpenPath(path, user?.role) ? (
                <Link to={path} className={LINK}>
                  {service.code}
                </Link>
              ) : (
                <span className="font-medium text-fg">{service.code}</span>
              )}
              <ServiceStatusBadge status={service.status} />
            </li>
          )
        })}
      </ul>
    </DetailCard>
  )
}
