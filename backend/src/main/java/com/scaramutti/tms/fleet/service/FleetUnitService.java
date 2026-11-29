package com.scaramutti.tms.fleet.service;

import com.scaramutti.tms.fleet.dto.FleetUnitResponse;
import com.scaramutti.tms.fleet.mapper.FleetUnitServiceMapper;
import com.scaramutti.tms.fleet.service.cmd.ListFleetUnitsQuery;
import com.scaramutti.tms.shared.repository.FleetUnitRepository;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import java.util.List;

/**
 * Listado unificado de unidades de flota (GET /fleet-units). Read-only, sin
 * {@code @Transactional}. La union de los tres subtipos, los filtros y el orden los resuelve
 * {@link FleetUnitRepository#search}; el shaping al response vive en el mapper.
 */
@ApplicationScoped
public class FleetUnitService {

    @Inject FleetUnitRepository fleetUnitRepository;
    @Inject FleetUnitServiceMapper fleetUnitServiceMapper;

    public List<FleetUnitResponse> listFleetUnits(ListFleetUnitsQuery query) {
        return fleetUnitServiceMapper.toFleetUnitResponseList(
            fleetUnitRepository.search(query.kind(), query.isActive())
        );
    }
}
