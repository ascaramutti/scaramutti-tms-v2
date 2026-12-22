package com.scaramutti.tms.fleet.mapper;

import com.scaramutti.tms.fleet.dto.FleetDocumentResponse;
import com.scaramutti.tms.fleet.dto.FleetUnitActiveService;
import com.scaramutti.tms.fleet.dto.FleetUnitAuthorRef;
import com.scaramutti.tms.fleet.dto.FleetUnitDetailResponse;
import com.scaramutti.tms.fleet.dto.FleetUnitDocumentTypeStatus;
import com.scaramutti.tms.fleet.dto.FleetUnitDocumentsResponse;
import com.scaramutti.tms.fleet.dto.FleetUnitRef;
import com.scaramutti.tms.fleet.dto.FleetUnitResponse;
import com.scaramutti.tms.fleet.model.FleetDocumentRequirement;
import com.scaramutti.tms.fleet.model.FleetDocumentStatus;
import com.scaramutti.tms.fleet.model.FleetDocumentType;
import com.scaramutti.tms.fleet.model.FleetUnitKind;
import com.scaramutti.tms.fleet.model.TrailerFamily;
import com.scaramutti.tms.fleet.service.FleetPlates;
import com.scaramutti.tms.fleet.service.cmd.RegisterFleetDocumentCommand;
import com.scaramutti.tms.shared.entity.FleetDocument;
import com.scaramutti.tms.shared.mapper.SharedMapperConfig;
import com.scaramutti.tms.shared.repository.FleetDocumentRepository.FleetDocumentRow;
import com.scaramutti.tms.shared.repository.FleetUnitRepository.FleetUnitDetailRow;
import com.scaramutti.tms.shared.repository.FleetUnitRepository.FleetUnitRow;
import com.scaramutti.tms.shared.repository.ServiceRepository.FleetUnitActiveServiceRow;
import com.scaramutti.tms.shared.repository.WorkerRepository.UserRefRow;
import com.scaramutti.tms.sharedcatalogs.model.FleetResourceStatus;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

import java.time.LocalDate;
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

    @Mapping(target = "trailerFamily", source = "row.family")
    @Mapping(target = "hasOfficialPlate", expression = "java(FleetPlates.hasOfficialPlate(row.plate()))")
    FleetUnitDetailResponse toFleetUnitDetailResponse(FleetUnitKind kind, FleetUnitDetailRow row,
        List<FleetUnitActiveServiceRow> activeServices);

    FleetUnitActiveService toFleetUnitActiveService(FleetUnitActiveServiceRow activeServiceRow);

    FleetUnitAuthorRef toFleetUnitAuthorRef(UserRefRow userRefRow);

    @Mapping(target = "unit", expression = "java(toFleetUnitRef(kind, row))")
    FleetUnitDocumentsResponse toFleetUnitDocumentsResponse(FleetUnitKind kind, FleetUnitDetailRow row, LocalDate asOf,
        List<FleetUnitDocumentTypeStatus> documents);

    FleetUnitRef toFleetUnitRef(FleetUnitKind kind, FleetUnitDetailRow row);

    FleetUnitDocumentTypeStatus toFleetUnitDocumentTypeStatus(FleetDocumentType type,
        FleetDocumentRequirement requirement, FleetDocumentStatus status, Integer daysUntilExpiry,
        FleetDocumentRow current, List<FleetDocumentRow> history);

    FleetDocumentResponse toFleetDocumentResponse(FleetDocumentRow fleetDocumentRow);

    @Mapping(target = "id", ignore = true)
    @Mapping(target = "tractorId",
        expression = "java(command.kind() == FleetUnitKind.TRACTOR ? command.id() : null)")
    @Mapping(target = "trailerId",
        expression = "java(command.kind() == FleetUnitKind.TRAILER ? command.id() : null)")
    @Mapping(target = "escortVehicleId",
        expression = "java(command.kind() == FleetUnitKind.ESCORT ? command.id() : null)")
    @Mapping(target = "docType", source = "command.type")
    @Mapping(target = "registeredAt", ignore = true)
    @Mapping(target = "correctedBy", ignore = true)
    @Mapping(target = "correctedAt", ignore = true)
    FleetDocument toFleetDocumentEntity(RegisterFleetDocumentCommand command, Integer registeredBy);

    default FleetResourceStatus toFleetResourceStatus(String catalogName) {
        return FleetResourceStatus.fromCatalogName(catalogName);
    }

    default TrailerFamily toTrailerFamily(String family) {
        return family == null ? null : TrailerFamily.valueOf(family);
    }
}
