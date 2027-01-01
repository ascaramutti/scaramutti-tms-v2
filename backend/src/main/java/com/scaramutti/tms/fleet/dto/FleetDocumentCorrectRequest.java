package com.scaramutti.tms.fleet.dto;

import jakarta.validation.constraints.NotNull;

import java.time.LocalDate;

public record FleetDocumentCorrectRequest(
    @NotNull LocalDate expiresOn
) {}
