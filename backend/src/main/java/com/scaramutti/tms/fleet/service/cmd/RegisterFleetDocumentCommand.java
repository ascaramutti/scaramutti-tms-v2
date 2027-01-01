package com.scaramutti.tms.fleet.service.cmd;

import com.scaramutti.tms.fleet.model.FleetDocumentType;
import com.scaramutti.tms.fleet.model.FleetUnitKind;

import java.time.LocalDate;

public record RegisterFleetDocumentCommand(
    FleetUnitKind kind,
    Integer id,
    FleetDocumentType type,
    LocalDate expiresOn
) {}
