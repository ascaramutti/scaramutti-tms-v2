package com.scaramutti.tms.fleet.service.cmd;

import com.scaramutti.tms.fleet.model.FleetUnitKind;

/**
 * Los filtros de la lista de flota. Nulos: {@code kind}, los tres tipos; {@code isActive}, activas
 * y de baja; {@code q}, sin busqueda.
 */
public record ListFleetUnitsQuery(
    FleetUnitKind kind,
    Boolean isActive,
    String q
) {}
