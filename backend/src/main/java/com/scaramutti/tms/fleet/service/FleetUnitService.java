package com.scaramutti.tms.fleet.service;

import com.scaramutti.tms.fleet.FleetError;
import com.scaramutti.tms.fleet.dto.FleetUnitDetailResponse;
import com.scaramutti.tms.fleet.dto.FleetUnitResponse;
import com.scaramutti.tms.fleet.mapper.FleetUnitServiceMapper;
import com.scaramutti.tms.fleet.model.FleetUnitKind;
import com.scaramutti.tms.fleet.service.cmd.ListFleetUnitsQuery;
import com.scaramutti.tms.shared.repository.FleetUnitRepository;
import com.scaramutti.tms.shared.repository.FleetUnitRepository.FleetUnitDetailRow;
import com.scaramutti.tms.shared.repository.FleetUnitRepository.FleetUnitRow;
import com.scaramutti.tms.shared.repository.ServiceRepository;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import java.util.List;

@ApplicationScoped
public class FleetUnitService {

    @Inject FleetUnitRepository fleetUnitRepository;
    @Inject ServiceRepository serviceRepository;
    @Inject FleetUnitServiceMapper fleetUnitServiceMapper;

    public List<FleetUnitResponse> listFleetUnits(ListFleetUnitsQuery query) {
        List<FleetUnitRow> rows = fleetUnitRepository.search(query.kind(), query.isActive());
        List<String> words = FleetUnitSearch.words(query.q());
        if (!words.isEmpty()) {
            rows = rows.stream()
                .filter(row -> FleetUnitSearch.matches(words, row.plate(), row.family(), row.detail(), row.brand(),
                    row.model()))
                .toList();
        }
        return fleetUnitServiceMapper.toFleetUnitResponseList(rows);
    }

    public FleetUnitDetailResponse getFleetUnit(FleetUnitKind kind, Integer id) {
        FleetUnitDetailRow row = fleetUnitRepository.findDetail(kind, id)
            .orElseThrow(FleetError.NOT_FOUND::toException);
        return fleetUnitServiceMapper.toFleetUnitDetailResponse(kind, row,
            serviceRepository.listActiveServicesOfFleetUnit(kind, id));
    }
}
