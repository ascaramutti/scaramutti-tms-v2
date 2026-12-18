package com.scaramutti.tms.fleet.service.cmd;

import com.scaramutti.tms.fleet.model.FleetUnitKind;

public record DeactivateFleetUnitCommand(
    FleetUnitKind kind,
    Integer id,
    String reason
) {}
