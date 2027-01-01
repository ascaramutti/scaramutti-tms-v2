package com.scaramutti.tms.fleet.mapper;

import com.scaramutti.tms.fleet.dto.FleetDocumentCorrectRequest;
import com.scaramutti.tms.fleet.dto.FleetDocumentRegisterRequest;
import com.scaramutti.tms.fleet.dto.FleetUnitCreateRequest;
import com.scaramutti.tms.fleet.dto.FleetUnitDeactivateRequest;
import com.scaramutti.tms.fleet.dto.FleetUnitUpdateRequest;
import com.scaramutti.tms.fleet.model.FleetUnitKind;
import com.scaramutti.tms.fleet.service.cmd.CorrectFleetDocumentCommand;
import com.scaramutti.tms.fleet.service.cmd.CreateFleetUnitCommand;
import com.scaramutti.tms.fleet.service.cmd.DeactivateFleetUnitCommand;
import com.scaramutti.tms.fleet.service.cmd.ListFleetUnitsQuery;
import com.scaramutti.tms.fleet.service.cmd.RegisterFleetDocumentCommand;
import com.scaramutti.tms.fleet.service.cmd.UpdateFleetUnitCommand;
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

    @Mapping(target = "kind", source = "kind")
    @Mapping(target = "id", source = "id")
    @Mapping(target = "plate", source = "fleetUnitUpdateRequest.plate")
    @Mapping(target = "plateChangeReason", source = "fleetUnitUpdateRequest.plateChangeReason",
        qualifiedByName = "trimSpacesToNull")
    @Mapping(target = "brand", source = "fleetUnitUpdateRequest.brand", qualifiedByName = "trimSpacesToNull")
    @Mapping(target = "detail", source = "fleetUnitUpdateRequest.detail", qualifiedByName = "trimSpacesToNull")
    @Mapping(target = "model", source = "fleetUnitUpdateRequest.model", qualifiedByName = "trimSpacesToNull")
    @Mapping(target = "year", source = "fleetUnitUpdateRequest.year")
    @Mapping(target = "trailerFamily", source = "fleetUnitUpdateRequest.trailerFamily")
    UpdateFleetUnitCommand toUpdateFleetUnitCommand(FleetUnitKind kind, Integer id,
        FleetUnitUpdateRequest fleetUnitUpdateRequest);

    @Mapping(target = "kind", source = "kind")
    @Mapping(target = "id", source = "id")
    @Mapping(target = "reason", source = "fleetUnitDeactivateRequest.reason", qualifiedByName = "trimSpacesToNull")
    DeactivateFleetUnitCommand toDeactivateFleetUnitCommand(FleetUnitKind kind, Integer id,
        FleetUnitDeactivateRequest fleetUnitDeactivateRequest);

    RegisterFleetDocumentCommand toRegisterFleetDocumentCommand(FleetUnitKind kind, Integer id,
        FleetDocumentRegisterRequest fleetDocumentRegisterRequest);

    CorrectFleetDocumentCommand toCorrectFleetDocumentCommand(FleetUnitKind kind, Integer id, Long documentId,
        FleetDocumentCorrectRequest fleetDocumentCorrectRequest);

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
