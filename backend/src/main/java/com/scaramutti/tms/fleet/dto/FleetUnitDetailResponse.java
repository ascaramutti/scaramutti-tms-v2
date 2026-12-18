package com.scaramutti.tms.fleet.dto;

import com.scaramutti.tms.fleet.model.FleetUnitKind;
import com.scaramutti.tms.fleet.model.TrailerFamily;
import org.eclipse.microprofile.openapi.annotations.media.Schema;

import java.time.OffsetDateTime;
import java.util.List;

public record FleetUnitDetailResponse(
    FleetUnitKind kind,
    @Schema(example = "5") Integer id,
    @Schema(example = "ABC123", minLength = 6, maxLength = 6) String plate,
    Boolean hasOfficialPlate,
    @Schema(example = "Volvo", nullable = true) String brand,
    @Schema(example = "brazo grua", nullable = true) String detail,
    @Schema(example = "FH", nullable = true) String model,
    @Schema(example = "2019", nullable = true) Integer year,
    @Schema(nullable = true) TrailerFamily trailerFamily,
    Boolean isActive,
    @Schema(nullable = true) String deactivationReason,
    @Schema(nullable = true) OffsetDateTime deactivatedAt,
    @Schema(nullable = true) FleetUnitAuthorRef deactivatedBy,
    List<FleetUnitActiveService> activeServices,
    @Schema(nullable = true) FleetUnitAuthorRef createdBy,
    OffsetDateTime createdAt,
    @Schema(nullable = true) FleetUnitAuthorRef updatedBy,
    OffsetDateTime updatedAt
) {}
