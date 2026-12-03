package com.scaramutti.tms.fleet.dto;

import org.eclipse.microprofile.openapi.annotations.media.Schema;

public record FleetUnitActiveService(
    @Schema(example = "11") Long id,
    @Schema(example = "SRV-0011") String code,
    @Schema(example = "IN_PROGRESS") String status
) {}
