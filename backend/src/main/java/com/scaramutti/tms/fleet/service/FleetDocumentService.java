package com.scaramutti.tms.fleet.service;

import com.scaramutti.tms.fleet.FleetError;
import com.scaramutti.tms.fleet.dto.FleetUnitDocumentTypeStatus;
import com.scaramutti.tms.fleet.dto.FleetUnitDocumentsResponse;
import com.scaramutti.tms.fleet.mapper.FleetUnitServiceMapper;
import com.scaramutti.tms.fleet.model.FleetDocumentRequirement;
import com.scaramutti.tms.fleet.model.FleetDocumentStatus;
import com.scaramutti.tms.fleet.model.FleetDocumentType;
import com.scaramutti.tms.fleet.model.FleetUnitKind;
import com.scaramutti.tms.shared.repository.FleetDocumentRepository;
import com.scaramutti.tms.shared.repository.FleetDocumentRepository.FleetDocumentRow;
import com.scaramutti.tms.shared.repository.FleetUnitRepository;
import com.scaramutti.tms.shared.repository.FleetUnitRepository.FleetUnitDetailRow;
import com.scaramutti.tms.shared.util.DateUtils;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

@ApplicationScoped
public class FleetDocumentService {

    @Inject FleetUnitRepository fleetUnitRepository;
    @Inject FleetDocumentRepository fleetDocumentRepository;
    @Inject FleetUnitServiceMapper fleetUnitServiceMapper;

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
}
