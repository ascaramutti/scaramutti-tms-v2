package com.scaramutti.tms.fleet.dto;

import com.scaramutti.tms.fleet.model.FleetDocumentRequirement;
import com.scaramutti.tms.fleet.model.FleetDocumentStatus;
import com.scaramutti.tms.fleet.model.FleetDocumentType;
import org.eclipse.microprofile.openapi.annotations.media.Schema;

import java.util.List;

public record FleetUnitDocumentTypeStatus(
    FleetDocumentType type,
    FleetDocumentRequirement requirement,
    FleetDocumentStatus status,
    @Schema(example = "12", nullable = true) Integer daysUntilExpiry,
    @Schema(nullable = true) FleetDocumentResponse current,
    List<FleetDocumentResponse> history
) {}
