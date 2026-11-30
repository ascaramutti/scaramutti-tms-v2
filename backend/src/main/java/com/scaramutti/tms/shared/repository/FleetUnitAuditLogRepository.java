package com.scaramutti.tms.shared.repository;

import com.scaramutti.tms.shared.entity.FleetUnitAuditLog;
import io.quarkus.hibernate.orm.panache.PanacheRepositoryBase;
import jakarta.enterprise.context.ApplicationScoped;

/**
 * Rastro de la flota. Sin lecturas propias a proposito, como los de trabajadores y cuentas: el
 * historial todavia no se muestra, y una consulta "por las dudas" lo abriria antes de que exista la
 * pantalla que decide quien puede verlo.
 */
@ApplicationScoped
public class FleetUnitAuditLogRepository implements PanacheRepositoryBase<FleetUnitAuditLog, Long> {
}
