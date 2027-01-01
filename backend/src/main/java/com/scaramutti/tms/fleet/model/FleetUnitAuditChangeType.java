package com.scaramutti.tms.fleet.model;

/**
 * Que clase de cambio registra una fila del rastro de la flota: el dominio que la columna cierra con
 * su restriccion, guardado por su nombre.
 */
public enum FleetUnitAuditChangeType {
    CREATED,
    FIELD_EDIT,
    PLATE_CHANGED,
    DEACTIVATED,
    REACTIVATED,
    DOCUMENT_CORRECTED
}
