package com.scaramutti.tms.fleet.service.cmd;

import com.scaramutti.tms.fleet.model.FleetUnitKind;

public record UpdateFleetUnitCommand(
    FleetUnitKind kind,
    Integer id,
    String plate,
    String plateChangeReason,
    String brand,
    String detail,
    String model,
    Integer year,
    String trailerFamily
) {}
