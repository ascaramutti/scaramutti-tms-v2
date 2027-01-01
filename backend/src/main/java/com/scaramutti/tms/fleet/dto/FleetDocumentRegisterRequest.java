package com.scaramutti.tms.fleet.dto;

import com.scaramutti.tms.fleet.model.FleetDocumentType;
import jakarta.validation.constraints.NotNull;

import java.time.LocalDate;

public record FleetDocumentRegisterRequest(
    @NotNull FleetDocumentType type,
    @NotNull LocalDate expiresOn
) {}
