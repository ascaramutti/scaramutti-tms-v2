package com.scaramutti.tms.fleet.service.cmd;

import com.scaramutti.tms.fleet.model.FleetUnitKind;

public record CreateFleetUnitCommand(
    FleetUnitKind kind,
    String plate,
    String brand,
    String detail,
    String model,
    Integer year,
    String trailerFamily
) {}
