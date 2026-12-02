package com.scaramutti.tms.fleet.mapper;

import com.scaramutti.tms.fleet.dto.FleetUnitResponse;
import com.scaramutti.tms.fleet.model.TrailerFamily;
import com.scaramutti.tms.fleet.service.FleetPlates;
import com.scaramutti.tms.shared.mapper.SharedMapperConfig;
import com.scaramutti.tms.shared.repository.FleetUnitRepository.FleetUnitRow;
import com.scaramutti.tms.sharedcatalogs.model.FleetResourceStatus;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

import java.util.List;

/**
 * La disponibilidad no usa el {@code valueOf} que generaria MapStruct: en la base son nombres en
 * minusculas de un catalogo de v1, y {@link FleetResourceStatus#fromCatalogName} revienta ante uno
 * desconocido en vez de dejarlo pasar como null.
 */
@Mapper(config = SharedMapperConfig.class, imports = FleetPlates.class)
public interface FleetUnitServiceMapper {

    @Mapping(target = "status", source = "statusName")
    @Mapping(target = "trailerFamily", source = "family")
    @Mapping(target = "hasOfficialPlate", expression = "java(FleetPlates.hasOfficialPlate(row.plate()))")
    FleetUnitResponse toFleetUnitResponse(FleetUnitRow row);

    List<FleetUnitResponse> toFleetUnitResponseList(List<FleetUnitRow> rows);

    default FleetResourceStatus toFleetResourceStatus(String catalogName) {
        return FleetResourceStatus.fromCatalogName(catalogName);
    }

    default TrailerFamily toTrailerFamily(String family) {
        return family == null ? null : TrailerFamily.valueOf(family);
    }
}
