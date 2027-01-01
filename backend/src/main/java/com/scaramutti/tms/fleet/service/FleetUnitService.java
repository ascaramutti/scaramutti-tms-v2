package com.scaramutti.tms.fleet.service;

import com.scaramutti.tms.auth.security.CurrentUser;
import com.scaramutti.tms.fleet.FleetError;
import com.scaramutti.tms.fleet.dto.FleetUnitDetailResponse;
import com.scaramutti.tms.fleet.dto.FleetUnitResponse;
import com.scaramutti.tms.fleet.mapper.FleetUnitServiceMapper;
import com.scaramutti.tms.fleet.model.FleetDocumentType;
import com.scaramutti.tms.fleet.model.FleetUnitAuditChangeType;
import com.scaramutti.tms.fleet.model.FleetUnitAuditField;
import com.scaramutti.tms.fleet.model.FleetUnitKind;
import com.scaramutti.tms.fleet.model.TrailerFamily;
import com.scaramutti.tms.fleet.service.cmd.CreateFleetUnitCommand;
import com.scaramutti.tms.fleet.service.cmd.DeactivateFleetUnitCommand;
import com.scaramutti.tms.fleet.service.cmd.ListFleetUnitsQuery;
import com.scaramutti.tms.fleet.service.cmd.UpdateFleetUnitCommand;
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

import java.time.LocalDate;
import java.time.Year;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

@ApplicationScoped
public class FleetUnitService {

    static final Set<String> WRITE_ROLES = Set.of("admin", "general_manager", "operations_manager", "finance_manager");

    static final int MIN_REASON_LENGTH = 3;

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
        String plate = requireShapedPlate(command.plate());
        requireADigit(plate);
        requireOnlyTheFieldsOfItsKind(command.kind(), command.model(), command.year(), command.trailerFamily());
        requireYearInRange(command.year());
        String family = requireKnownFamily(command.trailerFamily());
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

    /**
     * El digito y el motivo se miden con la fila ya tomada: sin cambio de placa no se piden, y asi se
     * edita una unidad sin placa oficial.
     */
    @Transactional
    public FleetUnitDetailResponse updateFleetUnit(UpdateFleetUnitCommand updateFleetUnitCommand) {
        FleetUnitKind kind = updateFleetUnitCommand.kind();
        Integer id = updateFleetUnitCommand.id();
        String plate = requireShapedPlate(updateFleetUnitCommand.plate());
        requireOnlyTheFieldsOfItsKind(kind, updateFleetUnitCommand.model(), updateFleetUnitCommand.year(),
            updateFleetUnitCommand.trailerFamily());
        requireYearInRange(updateFleetUnitCommand.year());
        String family = requireKnownFamily(updateFleetUnitCommand.trailerFamily());
        if (!exists(kind, id)) {
            throw FleetError.NOT_FOUND.toException();
        }
        rejectDisabledWriter();
        LockedUnit unit = lockThenFind(kind, id);

        Integer actorId = currentUser.requireId();
        List<FleetUnitAuditLog> trail = new ArrayList<>();
        if (!plate.equals(unit.stored().plate())) {
            requireADigit(plate);
            String reason = updateFleetUnitCommand.plateChangeReason();
            if (reason == null || reason.length() < MIN_REASON_LENGTH) {
                throw FleetError.PLATE_CHANGE_REASON_REQUIRED.toException();
            }
            trail.add(trailRow(kind, id, FleetUnitAuditChangeType.PLATE_CHANGED, FleetUnitAuditField.PLATE,
                unit.stored().plate(), plate, reason, actorId));
        }
        FleetUnitData wanted = new FleetUnitData(plate, updateFleetUnitCommand.brand(), updateFleetUnitCommand.model(),
            updateFleetUnitCommand.year(), family, updateFleetUnitCommand.detail());
        addFieldEdits(trail, kind, id, unit.stored(), wanted, actorId);
        if (trail.isEmpty()) {
            return getFleetUnit(kind, id);
        }
        fleetUnitWriteLock.writeTranslatingConflicts(() -> {
            unit.writer().accept(wanted, actorId);
            trail.forEach(fleetUnitAuditLogRepository::persist);
        });
        return getFleetUnit(kind, id);
    }

    @Transactional
    public FleetUnitDetailResponse deactivateFleetUnit(DeactivateFleetUnitCommand deactivateFleetUnitCommand) {
        FleetUnitKind kind = deactivateFleetUnitCommand.kind();
        Integer id = deactivateFleetUnitCommand.id();
        String reason = deactivateFleetUnitCommand.reason();
        if (reason == null || reason.length() < MIN_REASON_LENGTH) {
            throw FleetError.DEACTIVATION_REASON_REQUIRED.toException();
        }
        if (!exists(kind, id)) {
            throw FleetError.NOT_FOUND.toException();
        }
        rejectDisabledWriter();
        LockedActivation unit = lockThenFindActivation(kind, id);
        if (!unit.active()) {
            return getFleetUnit(kind, id);
        }

        Integer actorId = currentUser.requireId();
        fleetUnitWriteLock.writeTranslatingConflicts(() -> {
            unit.deactivation().accept(reason, actorId);
            fleetUnitAuditLogRepository.persist(trailRow(kind, id, FleetUnitAuditChangeType.DEACTIVATED,
                FleetUnitAuditField.IS_ACTIVE, "true", "false", reason, actorId));
        });
        return getFleetUnit(kind, id);
    }

    @Transactional
    public FleetUnitDetailResponse reactivateFleetUnit(FleetUnitKind kind, Integer id) {
        if (!exists(kind, id)) {
            throw FleetError.NOT_FOUND.toException();
        }
        rejectDisabledWriter();
        LockedActivation unit = lockThenFindActivation(kind, id);
        if (unit.active()) {
            return getFleetUnit(kind, id);
        }

        Integer actorId = currentUser.requireId();
        fleetUnitWriteLock.writeTranslatingConflicts(() -> {
            unit.reactivation().accept(actorId);
            fleetUnitAuditLogRepository.persist(trailRow(kind, id, FleetUnitAuditChangeType.REACTIVATED,
                FleetUnitAuditField.IS_ACTIVE, "false", "true", null, actorId));
        });
        return getFleetUnit(kind, id);
    }

    private static String requireShapedPlate(String rawPlate) {
        return FleetPlates.normalize(rawPlate)
            .orElseThrow(() -> CommonError.VALIDATION_FAILED.toException(
                "La placa tiene que quedar en 6 letras o números, sin contar espacios ni el guion"));
    }

    private static void requireADigit(String plate) {
        if (!FleetPlates.hasOfficialPlate(plate)) {
            throw CommonError.VALIDATION_FAILED.toException("La placa tiene que llevar al menos un número");
        }
    }

    private static void requireOnlyTheFieldsOfItsKind(FleetUnitKind kind, String model, Integer year,
            String trailerFamily) {
        if (kind == FleetUnitKind.TRAILER) {
            if (model != null || year != null) {
                throw CommonError.VALIDATION_FAILED.toException("Una carreta no lleva modelo ni año");
            }
            if (trailerFamily == null) {
                throw CommonError.VALIDATION_FAILED.toException("Una carreta lleva su tipo");
            }
        } else if (trailerFamily != null) {
            throw CommonError.VALIDATION_FAILED.toException("Solo una carreta lleva tipo de carreta");
        }
    }

    private static void requireYearInRange(Integer year) {
        if (year != null && year > Year.now(DateUtils.LIMA).getValue() + 1) {
            throw CommonError.VALIDATION_FAILED.toException("El año tiene que estar entre 1950 y el año que viene");
        }
    }

    private static String requireKnownFamily(String trailerFamily) {
        if (trailerFamily == null) {
            return null;
        }
        return Arrays.stream(TrailerFamily.values()).map(Enum::name)
            .filter(trailerFamily::equals)
            .findFirst()
            .orElseThrow(FleetError.TRAILER_FAMILY_UNKNOWN::toException);
    }

    /** Antes de escribir y sin cargar nada: el token puede traer un cargo viejo o una cuenta apagada. */
    void rejectDisabledWriter() {
        if (!userRepository.isEnabledToWrite(currentUser.requireId(), WRITE_ROLES)) {
            throw CommonError.FORBIDDEN.toException();
        }
    }

    boolean exists(FleetUnitKind kind, Integer id) {
        return switch (kind) {
            case TRACTOR -> tractorRepository.count("id", id) > 0;
            case TRAILER -> trailerRepository.count("id", id) > 0;
            case ESCORT -> escortVehicleRepository.count("id", id) > 0;
        };
    }

    private record FleetUnitData(String plate, String brand, String model, Integer year, String family,
        String detail) {}

    private record LockedUnit(FleetUnitData stored, BiConsumer<FleetUnitData, Integer> writer) {}

    private LockedUnit lockThenFind(FleetUnitKind kind, Integer id) {
        switch (kind) {
            case TRACTOR -> {
                Tractor tractor = fleetUnitWriteLock.lockThenFind(Tractor.class, id)
                    .orElseThrow(FleetError.NOT_FOUND::toException);
                return new LockedUnit(new FleetUnitData(tractor.plate, tractor.brand, tractor.model, tractor.year, null,
                    tractor.detail), (wanted, actorId) -> {
                        tractor.plate = wanted.plate();
                        tractor.brand = wanted.brand();
                        tractor.model = wanted.model();
                        tractor.year = wanted.year();
                        tractor.detail = wanted.detail();
                        tractor.updatedBy = actorId;
                    });
            }
            case TRAILER -> {
                Trailer trailer = fleetUnitWriteLock.lockThenFind(Trailer.class, id)
                    .orElseThrow(FleetError.NOT_FOUND::toException);
                return new LockedUnit(new FleetUnitData(trailer.plate, trailer.brand, null, null, trailer.family,
                    trailer.detail), (wanted, actorId) -> {
                        trailer.plate = wanted.plate();
                        trailer.family = wanted.family();
                        trailer.brand = wanted.brand();
                        trailer.detail = wanted.detail();
                        trailer.updatedBy = actorId;
                    });
            }
            case ESCORT -> {
                EscortVehicle escort = fleetUnitWriteLock.lockThenFind(EscortVehicle.class, id)
                    .orElseThrow(FleetError.NOT_FOUND::toException);
                return new LockedUnit(new FleetUnitData(escort.plate, escort.brand, escort.model, escort.year, null,
                    escort.detail), (wanted, actorId) -> {
                        escort.plate = wanted.plate();
                        escort.brand = wanted.brand();
                        escort.model = wanted.model();
                        escort.year = wanted.year();
                        escort.detail = wanted.detail();
                        escort.updatedBy = actorId;
                    });
            }
            default -> throw new IllegalArgumentException("Tipo de unidad sin tabla: " + kind);
        }
    }

    private record LockedActivation(boolean active, BiConsumer<String, Integer> deactivation,
        Consumer<Integer> reactivation) {}

    private LockedActivation lockThenFindActivation(FleetUnitKind kind, Integer id) {
        switch (kind) {
            case TRACTOR -> {
                Tractor tractor = fleetUnitWriteLock.lockThenFind(Tractor.class, id)
                    .orElseThrow(FleetError.NOT_FOUND::toException);
                return new LockedActivation(Boolean.TRUE.equals(tractor.isActive), (reason, actorId) -> {
                    tractor.isActive = false;
                    tractor.deactivationReason = reason;
                    tractor.deactivatedAt = DateUtils.nowUtcMicros();
                    tractor.deactivatedBy = actorId;
                    tractor.updatedBy = actorId;
                }, actorId -> {
                    tractor.isActive = true;
                    tractor.deactivationReason = null;
                    tractor.deactivatedAt = null;
                    tractor.deactivatedBy = null;
                    tractor.updatedBy = actorId;
                });
            }
            case TRAILER -> {
                Trailer trailer = fleetUnitWriteLock.lockThenFind(Trailer.class, id)
                    .orElseThrow(FleetError.NOT_FOUND::toException);
                return new LockedActivation(Boolean.TRUE.equals(trailer.isActive), (reason, actorId) -> {
                    trailer.isActive = false;
                    trailer.deactivationReason = reason;
                    trailer.deactivatedAt = DateUtils.nowUtcMicros();
                    trailer.deactivatedBy = actorId;
                    trailer.updatedBy = actorId;
                }, actorId -> {
                    trailer.isActive = true;
                    trailer.deactivationReason = null;
                    trailer.deactivatedAt = null;
                    trailer.deactivatedBy = null;
                    trailer.updatedBy = actorId;
                });
            }
            case ESCORT -> {
                EscortVehicle escort = fleetUnitWriteLock.lockThenFind(EscortVehicle.class, id)
                    .orElseThrow(FleetError.NOT_FOUND::toException);
                return new LockedActivation(Boolean.TRUE.equals(escort.isActive), (reason, actorId) -> {
                    escort.isActive = false;
                    escort.deactivationReason = reason;
                    escort.deactivatedAt = DateUtils.nowUtcMicros();
                    escort.deactivatedBy = actorId;
                    escort.updatedBy = actorId;
                }, actorId -> {
                    escort.isActive = true;
                    escort.deactivationReason = null;
                    escort.deactivatedAt = null;
                    escort.deactivatedBy = null;
                    escort.updatedBy = actorId;
                });
            }
            default -> throw new IllegalArgumentException("Tipo de unidad sin tabla: " + kind);
        }
    }

    private static void addFieldEdits(List<FleetUnitAuditLog> trail, FleetUnitKind kind, Integer id,
            FleetUnitData stored, FleetUnitData wanted, Integer actorId) {
        addFieldEdit(trail, kind, id, FleetUnitAuditField.BRAND, stored.brand(), wanted.brand(), actorId);
        addFieldEdit(trail, kind, id, FleetUnitAuditField.MODEL, stored.model(), wanted.model(), actorId);
        addFieldEdit(trail, kind, id, FleetUnitAuditField.YEAR, Objects.toString(stored.year(), null),
            Objects.toString(wanted.year(), null), actorId);
        addFieldEdit(trail, kind, id, FleetUnitAuditField.FAMILY, stored.family(), wanted.family(), actorId);
        addFieldEdit(trail, kind, id, FleetUnitAuditField.DETAIL, stored.detail(), wanted.detail(), actorId);
    }

    private static void addFieldEdit(List<FleetUnitAuditLog> trail, FleetUnitKind kind, Integer id,
            FleetUnitAuditField field, String oldValue, String newValue, Integer actorId) {
        if (!Objects.equals(oldValue, newValue)) {
            trail.add(trailRow(kind, id, FleetUnitAuditChangeType.FIELD_EDIT, field, oldValue, newValue, null,
                actorId));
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
        return trailRow(kind, unitId, FleetUnitAuditChangeType.CREATED, FleetUnitAuditField.PLATE, null, plate, null,
            actorId);
    }

    static FleetUnitAuditLog documentCorrected(FleetUnitKind kind, Integer unitId, FleetDocumentType type,
            LocalDate oldExpiry, LocalDate newExpiry, Integer actorId) {
        return trailRow(kind, unitId, FleetUnitAuditChangeType.DOCUMENT_CORRECTED, type.name(), type.label(),
            oldExpiry.toString(), newExpiry.toString(), null, actorId);
    }

    private static FleetUnitAuditLog trailRow(FleetUnitKind kind, Integer unitId, FleetUnitAuditChangeType changeType,
            FleetUnitAuditField field, String oldValue, String newValue, String reason, Integer actorId) {
        return trailRow(kind, unitId, changeType, field.fieldName(), field.label(), oldValue, newValue, reason,
            actorId);
    }

    private static FleetUnitAuditLog trailRow(FleetUnitKind kind, Integer unitId, FleetUnitAuditChangeType changeType,
            String fieldName, String fieldLabel, String oldValue, String newValue, String reason, Integer actorId) {
        FleetUnitAuditLog log = new FleetUnitAuditLog();
        switch (kind) {
            case TRACTOR -> log.tractorId = unitId;
            case TRAILER -> log.trailerId = unitId;
            case ESCORT -> log.escortVehicleId = unitId;
            default -> throw new IllegalArgumentException("Tipo de unidad sin columna en el rastro: " + kind);
        }
        log.changeType = changeType.name();
        log.fieldName = fieldName;
        log.fieldLabel = fieldLabel;
        log.oldValue = oldValue;
        log.newValue = newValue;
        log.reason = reason;
        log.changedBy = actorId;
        return log;
    }
}
