package com.scaramutti.tms.fleet.service.cmd;

import com.scaramutti.tms.fleet.model.FleetUnitKind;

import java.time.LocalDate;

public record CorrectFleetDocumentCommand(
    FleetUnitKind kind,
    Integer id,
    Long documentId,
    LocalDate expiresOn
) {}
