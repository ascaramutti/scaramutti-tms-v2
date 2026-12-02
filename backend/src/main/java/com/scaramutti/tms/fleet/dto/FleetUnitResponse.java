package com.scaramutti.tms.fleet.dto;

import com.scaramutti.tms.fleet.model.FleetUnitKind;
import com.scaramutti.tms.fleet.model.TrailerFamily;
import com.scaramutti.tms.sharedcatalogs.model.FleetResourceStatus;
import org.eclipse.microprofile.openapi.annotations.media.Schema;

/** Plano y no anidado en {@code FleetUnitRef}: el contrato lo arma con {@code allOf}, que aplana los campos. */
public record FleetUnitResponse(
    FleetUnitKind kind,
    @Schema(example = "5") Integer id,
    @Schema(example = "ABC123", minLength = 6, maxLength = 6) String plate,
    Boolean hasOfficialPlate,
    @Schema(example = "Volvo", nullable = true) String brand,
    @Schema(example = "brazo grua", nullable = true) String detail,
    @Schema(example = "FH", nullable = true) String model,
    @Schema(example = "2019", nullable = true) Integer year,
    @Schema(nullable = true) TrailerFamily trailerFamily,
    @Schema(nullable = true) FleetResourceStatus status,
    Boolean isActive
) {}
