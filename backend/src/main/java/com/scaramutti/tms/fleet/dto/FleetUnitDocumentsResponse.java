package com.scaramutti.tms.fleet.dto;

import org.eclipse.microprofile.openapi.annotations.media.Schema;

import java.time.LocalDate;
import java.util.List;

public record FleetUnitDocumentsResponse(
    FleetUnitRef unit,
    Boolean isActive,
    @Schema(example = "2027-03-03") LocalDate asOf,
    List<FleetUnitDocumentTypeStatus> documents
) {}
