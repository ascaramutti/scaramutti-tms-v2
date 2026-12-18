package com.scaramutti.tms.fleet.dto;

import com.scaramutti.tms.fleet.model.FleetUnitKind;
import org.eclipse.microprofile.openapi.annotations.media.Schema;

/**
 * Referencia mínima a una unidad de flota. {@code id} es el id de la tabla del SUBTIPO; la
 * dirección completa es el par {@code (kind, id)}. {@code plate} = placa de 6 caracteres sin
 * guión (estándar del dueño; la presentación lo agrega).
 *
 * <p>Es el mismo dato con el mismo significado para todo módulo que nombra una unidad, así que
 * duplicar el record dejaría dos definiciones de la misma cosa que después se separan sin que
 * nada falle.
 */
public record FleetUnitRef(
    FleetUnitKind kind,
    @Schema(example = "5") Integer id,
    @Schema(example = "ABC123", minLength = 6, maxLength = 6) String plate
) {}
