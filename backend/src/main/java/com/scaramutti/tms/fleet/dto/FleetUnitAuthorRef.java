package com.scaramutti.tms.fleet.dto;

import org.eclipse.microprofile.openapi.annotations.media.Schema;

public record FleetUnitAuthorRef(
    @Schema(example = "3") Integer id,
    @Schema(example = "operations_manager") String username,
    @Schema(example = "Juan Pérez Huamán") String fullName,
    @Schema(example = "Gerente de Operaciones", nullable = true) String position
) {}
