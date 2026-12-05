package com.scaramutti.tms.fleet.dto;

import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.eclipse.microprofile.openapi.annotations.media.Schema;

import static com.scaramutti.tms.fleet.dto.FleetUnitCreateRequest.WITHOUT_NUL;

/** El minimo del motivo no va aca: con la anotacion saldria como cuerpo invalido y no con su codigo. */
public record FleetUnitDeactivateRequest(
    @Size(max = 200) @Pattern(regexp = WITHOUT_NUL) @Schema(example = "Vendida") String reason
) {}
