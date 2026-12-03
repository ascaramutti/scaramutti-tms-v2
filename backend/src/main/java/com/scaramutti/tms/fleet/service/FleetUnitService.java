package com.scaramutti.tms.fleet.service;

import com.scaramutti.tms.auth.security.CurrentUser;
import com.scaramutti.tms.fleet.FleetError;
import com.scaramutti.tms.fleet.dto.FleetUnitDetailResponse;
import com.scaramutti.tms.fleet.dto.FleetUnitResponse;
import com.scaramutti.tms.fleet.mapper.FleetUnitServiceMapper;
import com.scaramutti.tms.fleet.model.FleetUnitAuditChangeType;
import com.scaramutti.tms.fleet.model.FleetUnitAuditField;
import com.scaramutti.tms.fleet.model.FleetUnitKind;
import com.scaramutti.tms.fleet.model.TrailerFamily;
import com.scaramutti.tms.fleet.service.cmd.CreateFleetUnitCommand;
import com.scaramutti.tms.fleet.service.cmd.ListFleetUnitsQuery;
import com.scaramutti.tms.shared.entity.EscortVehicle;
import com.scaramutti.tms.shared.entity.FleetUnitAuditLog;
import com.scaramutti.tms.shared.entity.Tractor;
import com.scaramutti.tms.shared.entity.Trailer;
import com.scaramutti.tms.shared.exception.CommonError;
import com.scaramutti.tms.shared.repository.EscortVehicleRepository;
import com.scaramutti.tms.shared.repository.FleetUnitAuditLogRepository;
import com.scaramutti.tms.shared.repository.FleetUnitRepository;
import com.scaramutti.tms.shared.repository.FleetUnitRepository.FleetUnitDetailRow;
import com.scaramutti.tms.shared.repository.FleetUnitRepository.FleetUnitRow;
import com.scaramutti.tms.shared.repository.ResourceStatusRepository;
import com.scaramutti.tms.shared.repository.ServiceRepository;
import com.scaramutti.tms.shared.repository.TractorRepository;
import com.scaramutti.tms.shared.repository.TrailerRepository;
import com.scaramutti.tms.shared.repository.UserRepository;
import com.scaramutti.tms.shared.util.DateUtils;
import com.scaramutti.tms.sharedcatalogs.model.FleetResourceStatus;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;

import java.time.Year;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

@ApplicationScoped
public class FleetUnitService {

    static final Set<String> WRITE_ROLES = Set.of("admin", "general_manager", "operations_manager", "finance_manager");

    @Inject FleetUnitRepository fleetUnitRepository;
    @Inject ServiceRepository serviceRepository;
    @Inject TractorRepository tractorRepository;
    @Inject TrailerRepository trailerRepository;
    @Inject EscortVehicleRepository escortVehicleRepository;
    @Inject FleetUnitAuditLogRepository fleetUnitAuditLogRepository;
    @Inject ResourceStatusRepository resourceStatusRepository;
    @Inject UserRepository userRepository;
    @Inject FleetUnitWriteLock fleetUnitWriteLock;
    @Inject FleetUnitServiceMapper fleetUnitServiceMapper;
    @Inject CurrentUser currentUser;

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

    @Transactional
    public FleetUnitDetailResponse createFleetUnit(CreateFleetUnitCommand command) {
        String plate = FleetPlates.normalize(command.plate())
            .orElseThrow(() -> CommonError.VALIDATION_FAILED.toException(
                "La placa tiene que quedar en 6 letras o números, sin contar espacios ni el guion"));
        if (!FleetPlates.hasOfficialPlate(plate)) {
            throw CommonError.VALIDATION_FAILED.toException("La placa tiene que llevar al menos un número");
        }
        requireOnlyTheFieldsOfItsKind(command);
        requireYearInRange(command.year());
        String family = requireKnownFamily(command);
        rejectDisabledWriter();

        Integer statusId = resourceStatusRepository.findByNameIgnoringCase(FleetResourceStatus.AVAILABLE.name())
            .orElseThrow(() -> new IllegalStateException("El catalogo de disponibilidad no tiene la fila available"))
            .id;
        Integer actorId = currentUser.requireId();
        Integer id = fleetUnitWriteLock.insertTranslatingConflicts(() -> {
            Integer unitId = insertUnit(command, plate, family, statusId, actorId);
            fleetUnitAuditLogRepository.persist(created(command.kind(), unitId, plate, actorId));
            return unitId;
        });
        return getFleetUnit(command.kind(), id);
    }

    private static void requireOnlyTheFieldsOfItsKind(CreateFleetUnitCommand command) {
        if (command.kind() == FleetUnitKind.TRAILER) {
            if (command.model() != null || command.year() != null) {
                throw CommonError.VALIDATION_FAILED.toException("Una carreta no lleva modelo ni año");
            }
            if (command.trailerFamily() == null) {
                throw CommonError.VALIDATION_FAILED.toException("Una carreta lleva su tipo");
            }
        } else if (command.trailerFamily() != null) {
            throw CommonError.VALIDATION_FAILED.toException("Solo una carreta lleva tipo de carreta");
        }
    }

    private static void requireYearInRange(Integer year) {
        if (year != null && year > Year.now(DateUtils.LIMA).getValue() + 1) {
            throw CommonError.VALIDATION_FAILED.toException("El año tiene que estar entre 1950 y el año que viene");
        }
    }

    private static String requireKnownFamily(CreateFleetUnitCommand command) {
        if (command.trailerFamily() == null) {
            return null;
        }
        return Arrays.stream(TrailerFamily.values()).map(Enum::name)
            .filter(command.trailerFamily()::equals)
            .findFirst()
            .orElseThrow(FleetError.TRAILER_FAMILY_UNKNOWN::toException);
    }

    /** Antes de escribir y sin cargar nada: el token puede traer un cargo viejo o una cuenta apagada. */
    private void rejectDisabledWriter() {
        if (!userRepository.isEnabledToWrite(currentUser.requireId(), WRITE_ROLES)) {
            throw CommonError.FORBIDDEN.toException();
        }
    }

    private Integer insertUnit(CreateFleetUnitCommand command, String plate, String family, Integer statusId,
            Integer actorId) {
        switch (command.kind()) {
            case TRACTOR -> {
                Tractor tractor = new Tractor();
                tractor.plate = plate;
                tractor.brand = command.brand();
                tractor.model = command.model();
                tractor.year = command.year();
                tractor.detail = command.detail();
                tractor.statusId = statusId;
                tractor.isActive = true;
                tractor.createdBy = actorId;
                tractorRepository.persist(tractor);
                return tractor.id;
            }
            case TRAILER -> {
                Trailer trailer = new Trailer();
                trailer.plate = plate;
                trailer.family = family;
                trailer.brand = command.brand();
                trailer.detail = command.detail();
                trailer.statusId = statusId;
                trailer.isActive = true;
                trailer.createdBy = actorId;
                trailerRepository.persist(trailer);
                return trailer.id;
            }
            case ESCORT -> {
                EscortVehicle escort = new EscortVehicle();
                escort.plate = plate;
                escort.brand = command.brand();
                escort.model = command.model();
                escort.year = command.year();
                escort.detail = command.detail();
                escort.statusId = statusId;
                escort.isActive = true;
                escort.createdBy = actorId;
                escortVehicleRepository.persist(escort);
                return escort.id;
            }
            default -> throw new IllegalArgumentException("Tipo de unidad sin tabla: " + command.kind());
        }
    }

    private static FleetUnitAuditLog created(FleetUnitKind kind, Integer unitId, String plate, Integer actorId) {
        FleetUnitAuditLog log = new FleetUnitAuditLog();
        switch (kind) {
            case TRACTOR -> log.tractorId = unitId;
            case TRAILER -> log.trailerId = unitId;
            case ESCORT -> log.escortVehicleId = unitId;
            default -> throw new IllegalArgumentException("Tipo de unidad sin columna en el rastro: " + kind);
        }
        log.changeType = FleetUnitAuditChangeType.CREATED.name();
        log.fieldName = FleetUnitAuditField.PLATE.fieldName();
        log.fieldLabel = FleetUnitAuditField.PLATE.label();
        log.newValue = plate;
        log.changedBy = actorId;
        return log;
    }
}
