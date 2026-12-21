package com.scaramutti.tms.shared.entity;

import com.scaramutti.tms.shared.exception.ConstraintViolations;
import com.scaramutti.tms.shared.repository.EscortVehicleRepository;
import com.scaramutti.tms.shared.repository.FleetDocumentRepository;
import com.scaramutti.tms.shared.repository.FleetUnitAuditLogRepository;
import com.scaramutti.tms.shared.repository.ResourceStatusRepository;
import com.scaramutti.tms.shared.repository.TractorRepository;
import com.scaramutti.tms.shared.repository.TrailerRepository;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import jakarta.persistence.Column;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Las entidades de la flota, la de su rastro y la de sus documentos escriben todas las columnas de
 * sus tablas. Las placas de estos casos empiezan con {@code ZM} y nunca se confirman.
 */
@QuarkusTest
class FleetUnitEntitiesTest {

    private static final OffsetDateTime LOADED_AT = OffsetDateTime.parse("2024-01-01T00:00:00Z");
    private static final OffsetDateTime CHANGED_AT = OffsetDateTime.parse("2024-06-07T08:09:10Z");
    private static final OffsetDateTime DEACTIVATED_AT = OffsetDateTime.parse("2025-03-04T05:06:07.123456Z");
    private static final OffsetDateTime CORRECTED_AT = OffsetDateTime.parse("2025-08-09T10:11:12.654321Z");
    private static final String DOCUMENT_COLUMNS = ", doc_type, expires_on, registered_by, registered_at ="
        + " TIMESTAMPTZ '2024-01-01 00:00:00+00', corrected_by, corrected_at = TIMESTAMPTZ '2025-08-09"
        + " 10:11:12.654321+00'";
    private static final String AUTHORSHIP = ", created_by, updated_by, created_at = TIMESTAMPTZ '2024-01-01"
        + " 00:00:00+00', updated_at = TIMESTAMPTZ '2024-06-07 08:09:10+00', deactivation_reason,"
        + " deactivated_at = TIMESTAMPTZ '2025-03-04 05:06:07.123456+00', deactivated_by";

    @Inject EntityManager entityManager;
    @Inject TractorRepository tractorRepository;
    @Inject TrailerRepository trailerRepository;
    @Inject EscortVehicleRepository escortVehicleRepository;
    @Inject FleetUnitAuditLogRepository fleetUnitAuditLogRepository;
    @Inject FleetDocumentRepository fleetDocumentRepository;
    @Inject ResourceStatusRepository resourceStatusRepository;

    /** Cada columna tiene su campo, con su mismo nombre: una columna nueva sin mapear lo pone en rojo. */
    @ParameterizedTest
    @ValueSource(classes = {Tractor.class, Trailer.class, EscortVehicle.class, FleetUnitAuditLog.class,
        FleetDocument.class})
    void theEntity_mapsEveryColumnOfItsTable_eachUnderItsOwnName(Class<?> entity) {
        Set<String> mapped = new TreeSet<>();
        for (Field field : entity.getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers()) || field.getName().startsWith("$$")
                    || field.isAnnotationPresent(Transient.class)) {
                continue;
            }
            Column column = field.getAnnotation(Column.class);
            String name = column == null || column.name().isEmpty() ? field.getName() : column.name();
            assertEquals(field.getName().replaceAll("([A-Z])", "_$1").toLowerCase(), name);
            mapped.add(name);
        }

        assertEquals(new TreeSet<>(entityManager.createNativeQuery("SELECT column_name::text"
                + " FROM information_schema.columns WHERE table_schema = 'public' AND table_name = ?1")
            .setParameter(1, entity.getAnnotation(Table.class).name()).getResultList()), mapped);
    }

    @Test
    void aTractor_isWrittenWithEveryField() {
        inRollback(() -> {
            Tractor tractor = tractor("ZM0011");
            tractor.brand = "ZBRAND";
            tractor.model = "ZMODEL";
            tractor.year = 2015;
            tractor.detail = "con brazo grua";
            tractor.isActive = false;
            tractor.createdBy = anyAccountId();
            tractor.updatedBy = tractor.createdBy;
            tractor.createdAt = LOADED_AT;
            tractor.updatedAt = CHANGED_AT;
            tractor.deactivationReason = "ZREASON";
            tractor.deactivatedAt = DEACTIVATED_AT;
            tractor.deactivatedBy = tractor.createdBy;
            tractorRepository.persistAndFlush(tractor);

            assertEquals(
                "ZM0011|ZBRAND|ZMODEL|2015|con brazo grua|" + availableId() + "|f|" + signedBy(tractor.createdBy),
                rowOf("tractors", tractor.id, "plate, brand, model, year, detail, status_id, is_active" + AUTHORSHIP));
        });
    }

    @Test
    void aTrailer_isWrittenWithEveryField() {
        inRollback(() -> {
            Trailer trailer = trailer("ZM0012");
            trailer.type = "ZTYPE";
            trailer.family = "CAMACUNA";
            trailer.brand = "ZBRAND";
            trailer.detail = "con motor";
            trailer.isActive = false;
            trailer.createdBy = anyAccountId();
            trailer.updatedBy = trailer.createdBy;
            trailer.createdAt = LOADED_AT;
            trailer.updatedAt = CHANGED_AT;
            trailer.deactivationReason = "ZREASON";
            trailer.deactivatedAt = DEACTIVATED_AT;
            trailer.deactivatedBy = trailer.createdBy;
            trailerRepository.persistAndFlush(trailer);

            assertEquals(
                "ZM0012|ZTYPE|CAMACUNA|ZBRAND|con motor|" + availableId() + "|f|" + signedBy(trailer.createdBy),
                rowOf("trailers", trailer.id, "plate, type, family, brand, detail, status_id, is_active" + AUTHORSHIP));
        });
    }

    @Test
    void anEscortVehicle_isWrittenWithEveryField() {
        inRollback(() -> {
            EscortVehicle escort = escortVehicle("ZM0013");
            escort.brand = "ZBRAND";
            escort.model = "ZMODEL";
            escort.year = 2020;
            escort.detail = "con baliza";
            escort.isActive = false;
            escort.createdBy = anyAccountId();
            escort.updatedBy = escort.createdBy;
            escort.createdAt = LOADED_AT;
            escort.updatedAt = CHANGED_AT;
            escort.deactivationReason = "ZREASON";
            escort.deactivatedAt = DEACTIVATED_AT;
            escort.deactivatedBy = escort.createdBy;
            escortVehicleRepository.persistAndFlush(escort);

            assertEquals("ZM0013|ZBRAND|ZMODEL|2020|con baliza|" + availableId() + "|f|" + signedBy(escort.createdBy),
                rowOf("escort_vehicles", escort.id,
                    "plate, brand, model, year, detail, status_id, is_active" + AUTHORSHIP));
        });
    }

    /** Sin marcas puestas a mano, la unidad nace con las dos, iguales y truncadas a microsegundos. */
    @Test
    void aUnit_isBornWithBothMarksEqual() {
        inRollback(() -> {
            Tractor tractor = tractor("ZM0014");
            Trailer trailer = trailer("ZM0015");
            EscortVehicle escort = escortVehicle("ZM0016");
            tractorRepository.persistAndFlush(tractor);
            trailerRepository.persistAndFlush(trailer);
            escortVehicleRepository.persistAndFlush(escort);

            for (OffsetDateTime[] marks : List.of(new OffsetDateTime[] {tractor.createdAt, tractor.updatedAt},
                new OffsetDateTime[] {trailer.createdAt, trailer.updatedAt},
                new OffsetDateTime[] {escort.createdAt, escort.updatedAt})) {
                assertNotNull(marks[0]);
                assertEquals(marks[0], marks[1]);
                assertEquals(0, marks[0].getNano() % 1000, "la marca no esta truncada a microsegundos");
            }
        });
    }

    @Test
    void aChange_movesTheChangeMark_andNotTheOneOfTheCreation() {
        inRollback(() -> {
            Tractor tractor = tractor("ZM0017");
            Trailer trailer = trailer("ZM0018");
            EscortVehicle escort = escortVehicle("ZM0019");
            tractor.createdAt = tractor.updatedAt = LOADED_AT;
            trailer.createdAt = trailer.updatedAt = LOADED_AT;
            escort.createdAt = escort.updatedAt = LOADED_AT;
            tractorRepository.persistAndFlush(tractor);
            trailerRepository.persistAndFlush(trailer);
            escortVehicleRepository.persistAndFlush(escort);

            tractor.detail = "ZDETAIL";
            trailer.detail = "ZDETAIL";
            escort.detail = "ZDETAIL";
            entityManager.flush();

            String marks = "detail, created_at = TIMESTAMPTZ '2024-01-01 00:00:00+00', updated_at > created_at";
            assertEquals("ZDETAIL|t|t", rowOf("tractors", tractor.id, marks));
            assertEquals("ZDETAIL|t|t", rowOf("trailers", trailer.id, marks));
            assertEquals("ZDETAIL|t|t", rowOf("escort_vehicles", escort.id, marks));
            for (OffsetDateTime changedAt : List.of(tractor.updatedAt, trailer.updatedAt, escort.updatedAt)) {
                assertTrue(changedAt.isAfter(LOADED_AT), "la marca en memoria no se movio");
                assertEquals(0, changedAt.getNano() % 1000, "la marca no esta truncada a microsegundos");
            }
            assertEquals(LOADED_AT, tractor.createdAt);
        });
    }

    /** Una fila por cada tipo de unidad: cada una escribe su columna y deja nulas las otras dos. */
    @Test
    void aTrailRow_isWrittenWithEveryField_forEachKindOfUnit() {
        inRollback(() -> {
            Tractor tractor = tractor("ZM0020");
            Trailer trailer = trailer("ZM0021");
            EscortVehicle escort = escortVehicle("ZM0022");
            tractorRepository.persistAndFlush(tractor);
            trailerRepository.persistAndFlush(trailer);
            escortVehicleRepository.persistAndFlush(escort);

            FleetUnitAuditLog ofTheTractor = trailRow();
            ofTheTractor.tractorId = tractor.id;
            FleetUnitAuditLog ofTheTrailer = trailRow();
            ofTheTrailer.trailerId = trailer.id;
            FleetUnitAuditLog ofTheEscort = trailRow();
            ofTheEscort.escortVehicleId = escort.id;
            ofTheEscort.loggedAt = LOADED_AT;
            fleetUnitAuditLogRepository.persist(ofTheTractor, ofTheTrailer, ofTheEscort);
            fleetUnitAuditLogRepository.flush();

            String written = "|PLATE_CHANGED|plate|Placa|ZM0010|ZM0020|ZREASON|" + ofTheTractor.changedBy;
            String columns = ", change_type, field_name, field_label, old_value, new_value, reason, changed_by";
            assertEquals(tractor.id + "|-|-" + written, rowOf("fleet_unit_audit_logs", ofTheTractor.id,
                "tractor_id, coalesce(trailer_id::text, '-'), coalesce(escort_vehicle_id::text, '-')" + columns));
            assertEquals("-|" + trailer.id + "|-" + written, rowOf("fleet_unit_audit_logs", ofTheTrailer.id,
                "coalesce(tractor_id::text, '-'), trailer_id, coalesce(escort_vehicle_id::text, '-')" + columns));
            assertEquals("-|-|" + escort.id + written, rowOf("fleet_unit_audit_logs", ofTheEscort.id,
                "coalesce(tractor_id::text, '-'), coalesce(trailer_id::text, '-'), escort_vehicle_id" + columns));
        });
    }

    /** La marca del rastro nace truncada a microsegundos, y una ya puesta se conserva. */
    @Test
    void aTrailRow_isBornWithItsMark_andKeepsTheOneItWasGiven() {
        inRollback(() -> {
            Tractor tractor = tractor("ZM0023");
            tractorRepository.persistAndFlush(tractor);
            FleetUnitAuditLog born = trailRow();
            born.tractorId = tractor.id;
            FleetUnitAuditLog loaded = trailRow();
            loaded.tractorId = tractor.id;
            loaded.loggedAt = LOADED_AT;
            fleetUnitAuditLogRepository.persist(born, loaded);
            fleetUnitAuditLogRepository.flush();

            assertNotNull(born.loggedAt);
            assertEquals(0, born.loggedAt.getNano() % 1000, "la marca no esta truncada a microsegundos");
            assertEquals("t", rowOf("fleet_unit_audit_logs", born.id,
                "logged_at = TIMESTAMPTZ '" + born.loggedAt + "'"));
            assertEquals("t", rowOf("fleet_unit_audit_logs", loaded.id,
                "logged_at = TIMESTAMPTZ '2024-01-01 00:00:00+00'"));
        });
    }

    /** Un documento por cada tipo de unidad: cada uno escribe su columna y deja nulas las otras dos. */
    @Test
    void aDocument_isWrittenWithEveryField_forEachKindOfUnit() {
        inRollback(() -> {
            Tractor tractor = tractor("ZM0025");
            Trailer trailer = trailer("ZM0026");
            EscortVehicle escort = escortVehicle("ZM0027");
            tractorRepository.persistAndFlush(tractor);
            trailerRepository.persistAndFlush(trailer);
            escortVehicleRepository.persistAndFlush(escort);
            int registeredBy = anyAccountId();
            int correctedBy = anotherAccountId();
            assertNotEquals(registeredBy, correctedBy, "el caso pide dos cuentas para distinguir las dos columnas");

            FleetDocument ofTheTractor = registeredDocument(registeredBy);
            ofTheTractor.tractorId = tractor.id;
            FleetDocument ofTheTrailer = registeredDocument(registeredBy);
            ofTheTrailer.trailerId = trailer.id;
            FleetDocument ofTheEscort = registeredDocument(registeredBy);
            ofTheEscort.escortVehicleId = escort.id;
            for (FleetDocument document : List.of(ofTheTractor, ofTheTrailer, ofTheEscort)) {
                document.correctedBy = correctedBy;
                document.correctedAt = CORRECTED_AT;
            }
            fleetDocumentRepository.persist(ofTheTractor, ofTheTrailer, ofTheEscort);
            fleetDocumentRepository.flush();

            String written = "|TECHNICAL_INSPECTION|2031-02-03|" + registeredBy + "|t|" + correctedBy + "|t";
            assertEquals(tractor.id + "|-|-" + written, rowOf("fleet_documents", ofTheTractor.id,
                "tractor_id, coalesce(trailer_id::text, '-'), coalesce(escort_vehicle_id::text, '-')"
                    + DOCUMENT_COLUMNS));
            assertEquals("-|" + trailer.id + "|-" + written, rowOf("fleet_documents", ofTheTrailer.id,
                "coalesce(tractor_id::text, '-'), trailer_id, coalesce(escort_vehicle_id::text, '-')"
                    + DOCUMENT_COLUMNS));
            assertEquals("-|-|" + escort.id + written, rowOf("fleet_documents", ofTheEscort.id,
                "coalesce(tractor_id::text, '-'), coalesce(trailer_id::text, '-'), escort_vehicle_id"
                    + DOCUMENT_COLUMNS));
        });
    }

    /** Sin corregir, el documento nace con su marca truncada a microsegundos y sin datos de correccion. */
    @Test
    void aDocument_isBornWithItsMark_andWithoutCorrection() {
        inRollback(() -> {
            Tractor tractor = tractor("ZM0028");
            tractorRepository.persistAndFlush(tractor);
            FleetDocument born = new FleetDocument();
            born.tractorId = tractor.id;
            born.docType = "SOAT";
            born.expiresOn = LocalDate.parse("2031-02-03");
            born.registeredBy = anyAccountId();
            fleetDocumentRepository.persistAndFlush(born);

            assertNotNull(born.registeredAt);
            assertEquals(0, born.registeredAt.getNano() % 1000, "la marca no esta truncada a microsegundos");
            assertEquals("t|-|-", rowOf("fleet_documents", born.id, "registered_at = TIMESTAMPTZ '"
                + born.registeredAt + "', coalesce(corrected_by::text, '-'), coalesce(corrected_at::text, '-')"));
        });
    }

    /**
     * Cada documento pasa a otra unidad de su mismo tipo, con otro tipo de documento y otro registro,
     * todos valores que la tabla aceptaria: si quedan los del alta es porque la entidad no los escribe.
     */
    @Test
    void aCorrection_writesTheDateItsAuthorAndItsMoment_andTheEntityLeavesTheUnitTheTypeAndTheRegistration() {
        inRollback(() -> {
            Tractor tractor = tractor("ZM0029");
            Tractor otherTractor = tractor("ZM0030");
            Trailer trailer = trailer("ZM0031");
            Trailer otherTrailer = trailer("ZM0032");
            EscortVehicle escort = escortVehicle("ZM0033");
            EscortVehicle otherEscort = escortVehicle("ZM0034");
            tractorRepository.persist(tractor, otherTractor);
            trailerRepository.persist(trailer, otherTrailer);
            escortVehicleRepository.persist(escort, otherEscort);
            entityManager.flush();
            int registeredBy = anyAccountId();
            int correctedBy = anotherAccountId();
            assertNotEquals(registeredBy, correctedBy, "el caso pide dos cuentas para distinguir las dos columnas");
            FleetDocument ofTheTractor = registeredDocument(registeredBy);
            ofTheTractor.tractorId = tractor.id;
            FleetDocument ofTheTrailer = registeredDocument(registeredBy);
            ofTheTrailer.trailerId = trailer.id;
            FleetDocument ofTheEscort = registeredDocument(registeredBy);
            ofTheEscort.escortVehicleId = escort.id;
            fleetDocumentRepository.persist(ofTheTractor, ofTheTrailer, ofTheEscort);
            fleetDocumentRepository.flush();

            for (FleetDocument document : List.of(ofTheTractor, ofTheTrailer, ofTheEscort)) {
                document.expiresOn = LocalDate.parse("2032-04-05");
                document.correctedBy = correctedBy;
                document.correctedAt = CORRECTED_AT;
                document.docType = "CIRCULATION_CARD";
                document.registeredBy = correctedBy;
                document.registeredAt = CHANGED_AT;
            }
            ofTheTractor.tractorId = otherTractor.id;
            ofTheTrailer.trailerId = otherTrailer.id;
            ofTheEscort.escortVehicleId = otherEscort.id;
            entityManager.flush();

            String corrected = "|TECHNICAL_INSPECTION|2032-04-05|" + registeredBy + "|t|" + correctedBy + "|t";
            assertEquals(tractor.id + "|-|-" + corrected, rowOf("fleet_documents", ofTheTractor.id,
                "tractor_id, coalesce(trailer_id::text, '-'), coalesce(escort_vehicle_id::text, '-')"
                    + DOCUMENT_COLUMNS));
            assertEquals("-|" + trailer.id + "|-" + corrected, rowOf("fleet_documents", ofTheTrailer.id,
                "coalesce(tractor_id::text, '-'), trailer_id, coalesce(escort_vehicle_id::text, '-')"
                    + DOCUMENT_COLUMNS));
            assertEquals("-|-|" + escort.id + corrected, rowOf("fleet_documents", ofTheEscort.id,
                "coalesce(tractor_id::text, '-'), coalesce(trailer_id::text, '-'), escort_vehicle_id"
                    + DOCUMENT_COLUMNS));
        });
    }

    /** La placa que ya esta en otra tabla llega al codigo como una violacion con su nombre. */
    @Test
    void aPlateOfAnotherTable_reachesTheCodeAsANamedConstraintViolation() {
        inRollback(() -> {
            tractorRepository.persistAndFlush(tractor("ZM0024"));

            ConstraintViolationException rejected = assertThrows(ConstraintViolationException.class,
                () -> trailerRepository.persistAndFlush(trailer("ZM0024")));
            assertEquals("fleet_units_plate_key", ConstraintViolations.nameOf(rejected));
        });
    }

    // ---------- fixtures ----------------------------------------------------------------

    private void inRollback(Runnable block) {
        QuarkusTransaction.begin();
        try {
            block.run();
        } finally {
            QuarkusTransaction.rollback();
        }
    }

    private Tractor tractor(String plate) {
        Tractor tractor = new Tractor();
        tractor.plate = plate;
        tractor.statusId = availableId();
        tractor.isActive = true;
        return tractor;
    }

    private Trailer trailer(String plate) {
        Trailer trailer = new Trailer();
        trailer.plate = plate;
        trailer.family = "PLATAFORMA";
        trailer.statusId = availableId();
        trailer.isActive = true;
        return trailer;
    }

    private EscortVehicle escortVehicle(String plate) {
        EscortVehicle escort = new EscortVehicle();
        escort.plate = plate;
        escort.statusId = availableId();
        escort.isActive = true;
        return escort;
    }

    private FleetUnitAuditLog trailRow() {
        FleetUnitAuditLog row = new FleetUnitAuditLog();
        row.changeType = "PLATE_CHANGED";
        row.fieldName = "plate";
        row.fieldLabel = "Placa";
        row.oldValue = "ZM0010";
        row.newValue = "ZM0020";
        row.reason = "ZREASON";
        row.changedBy = anyAccountId();
        return row;
    }

    private FleetDocument registeredDocument(int registeredBy) {
        FleetDocument document = new FleetDocument();
        document.docType = "TECHNICAL_INSPECTION";
        document.expiresOn = LocalDate.parse("2031-02-03");
        document.registeredBy = registeredBy;
        document.registeredAt = LOADED_AT;
        return document;
    }

    private int availableId() {
        return resourceStatusRepository.findByNameIgnoringCase("available").orElseThrow().id;
    }

    private int anyAccountId() {
        return ((Number) entityManager.createNativeQuery("SELECT min(id) FROM public.users").getSingleResult())
            .intValue();
    }

    private int anotherAccountId() {
        return ((Number) entityManager.createNativeQuery("SELECT max(id) FROM public.users").getSingleResult())
            .intValue();
    }

    private static String signedBy(int userId) {
        return userId + "|" + userId + "|t|t|ZREASON|t|" + userId;
    }

    /** La fila como la dejo la entidad, leida por SQL. */
    private String rowOf(String table, Number id, String columns) {
        return (String) entityManager.createNativeQuery("SELECT concat_ws('|', " + columns + ") FROM public."
            + table + " WHERE id = ?1").setParameter(1, id).getSingleResult();
    }
}
