package com.scaramutti.tms.fleet.service;

import com.scaramutti.tms.auth.security.CurrentUser;
import com.scaramutti.tms.fleet.FleetError;
import com.scaramutti.tms.fleet.dto.FleetUnitDocumentTypeStatus;
import com.scaramutti.tms.fleet.dto.FleetUnitDocumentsResponse;
import com.scaramutti.tms.fleet.mapper.FleetUnitServiceMapper;
import com.scaramutti.tms.fleet.model.FleetDocumentRequirement;
import com.scaramutti.tms.fleet.model.FleetDocumentStatus;
import com.scaramutti.tms.fleet.model.FleetDocumentType;
import com.scaramutti.tms.fleet.model.FleetUnitKind;
import com.scaramutti.tms.fleet.service.cmd.CorrectFleetDocumentCommand;
import com.scaramutti.tms.fleet.service.cmd.RegisterFleetDocumentCommand;
import com.scaramutti.tms.shared.entity.EscortVehicle;
import com.scaramutti.tms.shared.entity.FleetDocument;
import com.scaramutti.tms.shared.entity.FleetUnitAuditLog;
import com.scaramutti.tms.shared.entity.Tractor;
import com.scaramutti.tms.shared.entity.Trailer;
import com.scaramutti.tms.shared.exception.CommonError;
import com.scaramutti.tms.shared.repository.FleetDocumentRepository;
import com.scaramutti.tms.shared.repository.FleetDocumentRepository.FleetDocumentRow;
import com.scaramutti.tms.shared.repository.FleetUnitAuditLogRepository;
import com.scaramutti.tms.shared.repository.FleetUnitRepository;
import com.scaramutti.tms.shared.repository.FleetUnitRepository.FleetUnitDetailRow;
import com.scaramutti.tms.shared.util.DateUtils;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

@ApplicationScoped
public class FleetDocumentService {

    static final LocalDate EARLIEST_EXPIRY = LocalDate.of(2000, 1, 1);
    static final LocalDate LATEST_EXPIRY = LocalDate.of(2100, 12, 31);

    @Inject FleetUnitRepository fleetUnitRepository;
    @Inject FleetDocumentRepository fleetDocumentRepository;
    @Inject FleetUnitAuditLogRepository fleetUnitAuditLogRepository;
    @Inject FleetUnitService fleetUnitService;
    @Inject FleetUnitWriteLock fleetUnitWriteLock;
    @Inject FleetUnitServiceMapper fleetUnitServiceMapper;
    @Inject CurrentUser currentUser;

    public FleetUnitDocumentsResponse listFleetUnitDocuments(FleetUnitKind kind, Integer id) {
        return listFleetUnitDocumentsAt(kind, id, Instant.now());
    }

    /** El instante entra por parametro: el dia de Lima se prueba a un lado y al otro de la medianoche. */
    FleetUnitDocumentsResponse listFleetUnitDocumentsAt(FleetUnitKind kind, Integer id, Instant instant) {
        FleetUnitDetailRow unit = fleetUnitRepository.findDetail(kind, id)
            .orElseThrow(FleetError.NOT_FOUND::toException);
        LocalDate today = instant.atZone(DateUtils.LIMA).toLocalDate();
        List<FleetDocumentRow> newestFirstByType = fleetDocumentRepository.listOfUnitNewestFirstByType(kind, id);

        List<FleetUnitDocumentTypeStatus> documents = new ArrayList<>();
        for (FleetDocumentType type : FleetDocumentType.values()) {
            FleetDocumentRequirement requirement = type.requirementFor(kind);
            if (requirement == FleetDocumentRequirement.NOT_APPLICABLE) {
                continue;
            }
            List<FleetDocumentRow> newestFirst = newestFirstByType.stream()
                .filter(row -> type.name().equals(row.docType()))
                .toList();
            FleetDocumentRow current = newestFirst.isEmpty() ? null : newestFirst.get(0);
            LocalDate expiresOn = current == null ? null : current.expiresOn();
            documents.add(fleetUnitServiceMapper.toFleetUnitDocumentTypeStatus(type, requirement,
                FleetDocumentStatus.of(requirement, expiresOn, today),
                FleetDocumentStatus.daysUntilExpiry(expiresOn, today),
                current, newestFirst.stream().skip(1).toList()));
        }
        return fleetUnitServiceMapper.toFleetUnitDocumentsResponse(kind, unit, today, documents);
    }

    /** Aunque solo inserta, toma la fila de la unidad: dos renovaciones a la vez quedan en cola, una tras otra. */
    @Transactional
    public FleetUnitDocumentsResponse registerFleetUnitDocument(RegisterFleetDocumentCommand command) {
        FleetUnitKind kind = command.kind();
        Integer id = command.id();
        requireExpiryInRange(command.expiresOn());
        if (command.type().requirementFor(kind) == FleetDocumentRequirement.NOT_APPLICABLE) {
            throw FleetError.DOCUMENT_NOT_APPLICABLE.toException();
        }
        if (!fleetUnitService.exists(kind, id)) {
            throw FleetError.NOT_FOUND.toException();
        }
        fleetUnitService.rejectDisabledWriter();
        takeTheRowOfAnActiveUnit(kind, id);

        FleetDocument document = fleetUnitServiceMapper.toFleetDocumentEntity(command, currentUser.requireId());
        fleetUnitWriteLock.writeTranslatingConflicts(() -> fleetDocumentRepository.persist(document));
        return listFleetUnitDocuments(kind, id);
    }

    /**
     * Si es el vigente se mira con la fila de la unidad ya tomada, la misma que toma el registro: mirado antes de
     * esperar, una renovacion que entra en el medio dejaria corregido un documento del historial.
     */
    @Transactional
    public FleetUnitDocumentsResponse correctFleetUnitDocument(CorrectFleetDocumentCommand command) {
        FleetUnitKind kind = command.kind();
        Integer id = command.id();
        LocalDate expiresOn = command.expiresOn();
        requireExpiryInRange(expiresOn);
        if (!fleetUnitService.exists(kind, id)) {
            throw FleetError.NOT_FOUND.toException();
        }
        if (!fleetDocumentRepository.existsInUnit(kind, id, command.documentId())) {
            throw FleetError.DOCUMENT_NOT_FOUND.toException();
        }
        fleetUnitService.rejectDisabledWriter();
        takeTheRowOfAnActiveUnit(kind, id);

        FleetDocument document = fleetDocumentRepository.findByIdOptional(command.documentId())
            .orElseThrow(FleetError.DOCUMENT_NOT_FOUND::toException);
        if (fleetDocumentRepository.hasNewerOfItsType(kind, id, document)) {
            throw FleetError.DOCUMENT_NOT_CURRENT.toException();
        }
        if (expiresOn.equals(document.expiresOn)) {
            return listFleetUnitDocuments(kind, id);
        }

        Integer actorId = currentUser.requireId();
        FleetUnitAuditLog trail = FleetUnitService.documentCorrected(kind, id,
            FleetDocumentType.valueOf(document.docType), document.expiresOn, expiresOn, actorId);
        fleetUnitWriteLock.writeTranslatingConflicts(() -> {
            document.expiresOn = expiresOn;
            document.correctedBy = actorId;
            document.correctedAt = DateUtils.nowUtcMicros();
            fleetUnitAuditLogRepository.persist(trail);
        });
        return listFleetUnitDocuments(kind, id);
    }

    private static void requireExpiryInRange(LocalDate expiresOn) {
        if (expiresOn.isBefore(EARLIEST_EXPIRY) || expiresOn.isAfter(LATEST_EXPIRY)) {
            throw CommonError.VALIDATION_FAILED.toException(
                "La fecha de vencimiento tiene que estar entre el 01/01/2000 y el 31/12/2100");
        }
    }

    /** El estado sale de la fila ya tomada: mirado antes de esperar, una baja que entra en el medio no se veria. */
    private void takeTheRowOfAnActiveUnit(FleetUnitKind kind, Integer id) {
        Boolean isActive = switch (kind) {
            case TRACTOR -> takeTheRow(Tractor.class, id).isActive;
            case TRAILER -> takeTheRow(Trailer.class, id).isActive;
            case ESCORT -> takeTheRow(EscortVehicle.class, id).isActive;
        };
        if (!isActive) {
            throw FleetError.DOCUMENTS_OF_INACTIVE_UNIT.toException();
        }
    }

    private <T> T takeTheRow(Class<T> unitType, Integer id) {
        return fleetUnitWriteLock.lockThenFind(unitType, id).orElseThrow(FleetError.NOT_FOUND::toException);
    }
}
