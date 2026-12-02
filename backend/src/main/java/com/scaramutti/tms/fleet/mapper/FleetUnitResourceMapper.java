package com.scaramutti.tms.fleet.mapper;

import com.scaramutti.tms.fleet.model.FleetUnitKind;
import com.scaramutti.tms.fleet.service.cmd.ListFleetUnitsQuery;
import com.scaramutti.tms.shared.mapper.SharedMapperConfig;
import com.scaramutti.tms.shared.util.StringUtils;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.NullValueMappingStrategy;

/**
 * {@code RETURN_DEFAULT} es obligatorio: los tres filtros son opcionales y, sin ninguno, MapStruct
 * devolveria el Query nulo.
 */
@Mapper(
    config = SharedMapperConfig.class,
    uses = StringUtils.class,
    nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT
)
public interface FleetUnitResourceMapper {

    @Mapping(target = "q", source = "q", qualifiedByName = "trimToNull")
    ListFleetUnitsQuery toListFleetUnitsQuery(FleetUnitKind kind, Boolean isActive, String q);
}
