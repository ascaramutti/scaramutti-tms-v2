package com.scaramutti.tms.fleet.dto;

import org.eclipse.microprofile.openapi.annotations.media.Schema;

import java.time.LocalDate;
import java.time.OffsetDateTime;

public record FleetDocumentResponse(
    @Schema(example = "41") Long id,
    @Schema(example = "2027-03-15") LocalDate expiresOn,
    FleetUnitAuthorRef registeredBy,
    OffsetDateTime registeredAt,
    @Schema(nullable = true) FleetUnitAuthorRef correctedBy,
    @Schema(nullable = true) OffsetDateTime correctedAt
) {}
