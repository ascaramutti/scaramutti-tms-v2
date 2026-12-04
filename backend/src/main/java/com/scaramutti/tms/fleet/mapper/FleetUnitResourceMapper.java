package com.scaramutti.tms.fleet.mapper;

import com.scaramutti.tms.fleet.dto.FleetUnitCreateRequest;
import com.scaramutti.tms.fleet.model.FleetUnitKind;
import com.scaramutti.tms.fleet.service.cmd.CreateFleetUnitCommand;
import com.scaramutti.tms.fleet.service.cmd.ListFleetUnitsQuery;
import com.scaramutti.tms.shared.mapper.SharedMapperConfig;
import com.scaramutti.tms.shared.util.StringUtils;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.Named;
import org.mapstruct.NullValueMappingStrategy;

import java.util.regex.Pattern;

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

    Pattern EDGE_BLANKS = Pattern.compile("^[\\p{Z}\\p{Cc}\\p{Cf}]+|[\\p{Z}\\p{Cc}\\p{Cf}]+$");

    @Mapping(target = "brand", source = "brand", qualifiedByName = "trimSpacesToNull")
    @Mapping(target = "detail", source = "detail", qualifiedByName = "trimSpacesToNull")
    @Mapping(target = "model", source = "model", qualifiedByName = "trimSpacesToNull")
    CreateFleetUnitCommand toCreateFleetUnitCommand(FleetUnitCreateRequest fleetUnitCreateRequest);

    /** Tambien los espacios, saltos e invisibles de Unicode: {@code trim} no los quita y la base no los rechaza. */
    @Named("trimSpacesToNull")
    default String trimSpacesToNull(String text) {
        if (text == null) {
            return null;
        }
        String trimmed = EDGE_BLANKS.matcher(text).replaceAll("");
        return trimmed.isEmpty() ? null : trimmed;
    }
}
