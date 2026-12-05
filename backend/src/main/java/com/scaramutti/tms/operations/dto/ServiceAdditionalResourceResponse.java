package com.scaramutti.tms.operations.dto;

import com.scaramutti.tms.fleet.dto.FleetUnitRef;
import com.scaramutti.tms.operations.dto.embedded.ServiceDriverSummary;
import com.scaramutti.tms.operations.dto.embedded.ServiceUserSummary;
import org.eclipse.microprofile.openapi.annotations.media.Schema;

import java.time.OffsetDateTime;

/**
 * Recurso de REFUERZO de un viaje que ya estaba en ruta, con el motivo por el que se sumo y quien
 * lo sumo.
 *
 * <p>Una fila es un PEDIDO, no un recurso: puede traer conductor, tracto y carreta a la vez, o uno
 * solo. Los que no participaron viajan en null, y por eso los tres son opcionales pese a que el
 * pedido que la creo exigio al menos uno.
 */
public record ServiceAdditionalResourceResponse(

    Long id,

    @Schema(nullable = true, description = "Conductor sumado; null si este refuerzo no incluyó ninguno")
    ServiceDriverSummary driver,

    @Schema(description = "true si el viaje está pendiente de inicio o en ruta y el conductor de este refuerzo ya no se "
        + "puede asignar (trabajador dado de baja, ficha apagada o cargo distinto de conductor). Siempre presente; "
        + "false si el refuerzo no incluyó conductor")
    boolean driverNeedsReassignment,

    @Schema(nullable = true, description = "Tracto sumado; null si este refuerzo no incluyó ninguno")
    FleetUnitRef tractor,

    @Schema(description = "true si el viaje está pendiente de inicio o en ruta y el tracto de este refuerzo está de "
        + "baja. Siempre presente; false si el refuerzo no incluyó tracto")
    boolean tractorNeedsReassignment,

    @Schema(nullable = true, description = "Carreta sumada; null si este refuerzo no incluyó ninguna")
    FleetUnitRef trailer,

    @Schema(description = "true si el viaje está pendiente de inicio o en ruta y la carreta de este refuerzo está de "
        + "baja. Siempre presente; false si el refuerzo no incluyó carreta")
    boolean trailerNeedsReassignment,

    @Schema(description = "Por qué se sumó. Obligatorio al crearlo, así que nunca viaja vacío")
    String reason,

    ServiceUserSummary assignedBy,

    OffsetDateTime assignedAt
) {}
