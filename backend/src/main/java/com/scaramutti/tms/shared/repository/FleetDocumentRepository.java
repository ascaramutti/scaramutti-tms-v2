package com.scaramutti.tms.shared.repository;

import com.scaramutti.tms.fleet.model.FleetUnitKind;
import com.scaramutti.tms.shared.entity.FleetDocument;
import com.scaramutti.tms.shared.repository.WorkerRepository.UserRefRow;
import com.scaramutti.tms.shared.util.DateUtils;
import io.quarkus.hibernate.orm.panache.PanacheRepositoryBase;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import jakarta.persistence.Tuple;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

@ApplicationScoped
public class FleetDocumentRepository implements PanacheRepositoryBase<FleetDocument, Long> {

    @Inject
    EntityManager entityManager;

    public List<FleetDocumentRow> listOfUnitNewestFirstByType(FleetUnitKind kind, Integer unitId) {
        String unitColumn = switch (kind) {
            case TRACTOR -> "tractor_id";
            case TRAILER -> "trailer_id";
            case ESCORT -> "escort_vehicle_id";
        };
        String sql = "SELECT document.id, document.doc_type, document.expires_on, document.registered_at, "
            + "document.corrected_at, "
            + FleetUnitRepository.authorColumns("registered_by") + ", "
            + FleetUnitRepository.authorColumns("corrected_by")
            + " FROM public.fleet_documents document"
            + FleetUnitRepository.authorJoins("document", "registered_by")
            + FleetUnitRepository.authorJoins("document", "corrected_by")
            + " WHERE document." + unitColumn + " = :unitId"
            + " ORDER BY document.doc_type ASC, document.id DESC";

        Query query = entityManager.createNativeQuery(sql, Tuple.class);
        query.setParameter("unitId", unitId);

        @SuppressWarnings("unchecked")
        List<Tuple> rows = query.getResultList();
        return rows.stream().map(FleetDocumentRepository::toFleetDocumentRow).toList();
    }

    public boolean existsInUnit(FleetUnitKind kind, Integer unitId, Long documentId) {
        return count(unitAttributeOf(kind) + " = ?1 and id = ?2", unitId, documentId) > 0;
    }

    public boolean hasNewerOfItsType(FleetUnitKind kind, Integer unitId, FleetDocument document) {
        return count(unitAttributeOf(kind) + " = ?1 and docType = ?2 and id > ?3", unitId, document.docType,
            document.id) > 0;
    }

    private static String unitAttributeOf(FleetUnitKind kind) {
        return switch (kind) {
            case TRACTOR -> "tractorId";
            case TRAILER -> "trailerId";
            case ESCORT -> "escortVehicleId";
        };
    }

    private static FleetDocumentRow toFleetDocumentRow(Tuple row) {
        Object correctedAt = row.get("corrected_at");
        return new FleetDocumentRow(
            ((Number) row.get("id")).longValue(),
            (String) row.get("doc_type"),
            DateUtils.toLocalDate(row.get("expires_on")),
            WorkerRepository.userRefOf(row, "registered_by"),
            DateUtils.toOffsetDateTime(row.get("registered_at")),
            WorkerRepository.userRefOf(row, "corrected_by"),
            correctedAt == null ? null : DateUtils.toOffsetDateTime(correctedAt));
    }

    public record FleetDocumentRow(
        Long id,
        String docType,
        LocalDate expiresOn,
        UserRefRow registeredBy,
        OffsetDateTime registeredAt,
        UserRefRow correctedBy,
        OffsetDateTime correctedAt
    ) {}
}
