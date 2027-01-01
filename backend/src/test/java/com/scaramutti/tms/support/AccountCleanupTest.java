package com.scaramutti.tms.support;

import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * La limpieza compartida suelta el rastro, las firmas y los documentos de flota de las cuentas de prueba
 * antes de borrarlas, y nada mas: una fila del rastro de una cuenta de prueba o firmada por una, o una
 * cuenta que no se borra y que una de prueba firmo, trabaria el borrado; lo que no las toca queda.
 * Las cuentas que no se borran son dos propias del caso, fuera de los prefijos de la limpieza: las
 * borra esta clase antes y despues, asi una corrida cortada no deja una firma ajena en una sembrada.
 */
@QuarkusTest
class AccountCleanupTest {

    private static final String[] KEEPERS = {"zlimpiaqueda1", "zlimpiaqueda2"};
    private static final String[] KEEPER_DOCUMENTS = {"ZLIMPQ001", "ZLIMPQ002"};
    private static final String GENERATED = "zlimpiagenerada";
    private static final String FLEET_SIGNER = "zlimpiaflota";
    private static final List<String> OWN_PLATES = List.of("ZF0291", "ZF0292", "ZF0293", "ZF0294", "ZF0295", "ZF0296");

    @Inject WarehouseTestData fixtures;
    @Inject EntityManager entityManager;

    @BeforeEach
    @AfterEach
    void cleanupFixtures() {
        QuarkusTransaction.requiringNew().run(this::deleteOwnFleet);
        QuarkusTransaction.requiringNew().run(this::deleteGenerated);
        fixtures.deleteTestWorkerDependents();
        QuarkusTransaction.requiringNew().run(() -> fixtures.deleteTestWorkers());
        QuarkusTransaction.requiringNew().run(this::deleteKeepers);
    }

    @Test
    void theCleanup_releasesTheTrailAndTheSignaturesOfTheTestAccounts_andNothingElse() {
        int adminId = fixtures.adminId();
        int workerId = fixtures.seedWorker("ZTESTLIM1", "Limpia", "Prueba", "sales", true);
        int testAccount = fixtures.seedUserFor(workerId, "ztestuserlimpia1", "sales");
        int firstKeeper = seedKeeper(0);
        int secondKeeper = seedKeeper(1);
        QuarkusTransaction.requiringNew().run(() -> {
            signAccount(firstKeeper, adminId, testAccount);
            signAccount(secondKeeper, testAccount, adminId);
        });
        long ownRow = trailRow(testAccount, "PASSWORD_CHANGED", testAccount);
        long signedByTheTest = trailRow(firstKeeper, "PASSWORD_RESET", testAccount);
        long ofTheTest = trailRow(testAccount, "PASSWORD_RESET", firstKeeper);
        long foreign = trailRow(firstKeeper, "REACTIVATED", adminId);

        assertDoesNotThrow(() -> fixtures.deleteTestWorkerDependents());

        assertEquals(0, countOf("SELECT count(*) FROM public.users WHERE id = ?1", testAccount));
        assertEquals("se fue|se fue|se fue|queda", stateOf(ownRow) + "|" + stateOf(signedByTheTest) + "|"
            + stateOf(ofTheTest) + "|" + stateOf(foreign), "las filas de la cuenta de prueba o firmadas por ella");
        var first = fixtures.userAuthorshipOf(firstKeeper);
        var second = fixtures.userAuthorshipOf(secondKeeper);
        assertEquals(adminId + "|null", first.createdBy() + "|" + first.updatedBy(),
            "se suelta solo la firma de la de prueba");
        assertEquals("null|" + adminId, second.createdBy() + "|" + second.updatedBy(), "en las dos columnas");
    }

    /** Una unidad o un rastro que una corrida cortada dejo firmados por una cuenta de prueba no traban su borrado. */
    @Test
    void theCleanup_releasesTheFleetSignaturesOfTheTestAccounts_andNothingElse() {
        int adminId = fixtures.adminId();
        int workerId = fixtures.seedWorker("ZTESTLIM3", "Limpia", "Flota", "sales", true);
        int testAccount = fixtures.seedUserFor(workerId, "ztestuserlimpia3", "sales");
        int outsideThePrefix = seedAccountOutsideThePrefix("ZTESTLIM4", FLEET_SIGNER);
        int tractor = fixtures.seedTractor("ZF0291", null, null, null, null);
        int trailer = fixtures.seedTrailer("ZF0292", "PLATAFORMA", null, null);
        int escort = fixtures.seedEscortVehicle("ZF0293", null, null, null, null);
        QuarkusTransaction.requiringNew().run(() -> {
            deactivate("public.tractors", tractor);
            signUnit("public.tractors", tractor, testAccount, adminId, adminId);
            signUnit("public.trailers", trailer, adminId, outsideThePrefix, null);
            deactivate("public.escort_vehicles", escort);
            signUnit("public.escort_vehicles", escort, adminId, adminId, testAccount);
        });
        long signedByTheTest = fleetTrailRow("tractor_id", tractor, testAccount);
        long signedOutsideThePrefix = fleetTrailRow("escort_vehicle_id", escort, outsideThePrefix);
        long foreign = fleetTrailRow("trailer_id", trailer, adminId);

        assertDoesNotThrow(() -> fixtures.deleteTestWorkerDependents());

        assertEquals(0, countOf("SELECT count(*) FROM public.users WHERE id = ?1", testAccount));
        assertEquals("null|" + adminId + "|" + adminId, signaturesOf("public.tractors", tractor));
        assertEquals(adminId + "|null|null", signaturesOf("public.trailers", trailer));
        assertEquals(adminId + "|" + adminId + "|null", signaturesOf("public.escort_vehicles", escort));
        assertEquals("se fue|se fue|queda", fleetTrailStateOf(signedByTheTest) + "|"
            + fleetTrailStateOf(signedOutsideThePrefix) + "|" + fleetTrailStateOf(foreign));
    }

    /** Un documento que una corrida cortada dejo registrado o corregido por una cuenta de prueba no la traba. */
    @Test
    void theCleanup_removesTheFleetDocumentsSignedByTheTestAccounts_andNothingElse() {
        int adminId = fixtures.adminId();
        int workerId = fixtures.seedWorker("ZTESTLIM5", "Limpia", "Documentos", "sales", true);
        int testAccount = fixtures.seedUserFor(workerId, "ztestuserlimpia5", "sales");
        int outsideThePrefix = seedAccountOutsideThePrefix("ZTESTLIM6", FLEET_SIGNER);
        int tractor = fixtures.seedTractor("ZF0294", null, null, null, null);
        int trailer = fixtures.seedTrailer("ZF0295", "PLATAFORMA", null, null);
        int escort = fixtures.seedEscortVehicle("ZF0296", null, null, null, null);
        LocalDate expiresOn = LocalDate.of(2091, 1, 1);
        long registeredByTheTest = fixtures.seedFleetDocument("tractor_id", tractor, "SOAT", expiresOn, testAccount);
        long correctedByTheTest = fixtures.seedFleetDocument("trailer_id", trailer, "CIRCULATION_CARD", expiresOn,
            adminId);
        long registeredOutsideThePrefix = fixtures.seedFleetDocument("escort_vehicle_id", escort, "SOAT", expiresOn,
            outsideThePrefix);
        long foreign = fixtures.seedFleetDocument("tractor_id", tractor, "TECHNICAL_INSPECTION", expiresOn, adminId);
        QuarkusTransaction.requiringNew().run(() -> {
            correctDocument(correctedByTheTest, testAccount);
            correctDocument(foreign, adminId);
        });

        assertDoesNotThrow(() -> fixtures.deleteTestWorkerDependents());

        assertEquals(0, countOf("SELECT count(*) FROM public.users WHERE id = ?1", testAccount));
        assertEquals("se fue|se fue|se fue|queda", fleetDocumentStateOf(registeredByTheTest) + "|"
            + fleetDocumentStateOf(correctedByTheTest) + "|" + fleetDocumentStateOf(registeredOutsideThePrefix) + "|"
            + fleetDocumentStateOf(foreign));
    }

    /** El alta pone el nombre generado: la cuenta de un trabajador de prueba se va igual. */
    @Test
    void theCleanup_alsoRemovesAnAccountOutsideThePrefix_onATestWorker() {
        int adminId = fixtures.adminId();
        int workerId = fixtures.seedWorker("ZTESTLIM2", "Limpia", "Generada", "sales", true);
        int generated = QuarkusTransaction.requiringNew().call(() -> ((Number) entityManager.createNativeQuery(
                "INSERT INTO public.users (username, password_hash, worker_id, is_active, created_at) "
                    + "VALUES (?1, 'ztest-no-login', ?2, true, CURRENT_TIMESTAMP) RETURNING id")
            .setParameter(1, GENERATED).setParameter(2, workerId).getSingleResult()).intValue());
        int keeper = seedKeeper(0);
        QuarkusTransaction.requiringNew().run(() -> signAccount(keeper, generated, generated));
        long created = trailRow(generated, "CREATED", adminId);
        long signed = trailRow(keeper, "PASSWORD_RESET", generated);
        int product = fixtures.seedProduct(WarehouseTestData.PREFIX + "limpiagenerada");
        QuarkusTransaction.requiringNew().run(() -> {
            entityManager.createNativeQuery("UPDATE almacen.products SET created_by = ?1 WHERE id = ?2")
                .setParameter(1, generated).setParameter(2, product).executeUpdate();
            entityManager.createNativeQuery(
                    "INSERT INTO public.worker_audit_logs (worker_id, change_type, changed_by) "
                        + "SELECT worker_id, 'FIELD_EDIT', ?1 FROM public.users WHERE id = ?2")
                .setParameter(1, generated).setParameter(2, keeper).executeUpdate();
        });

        assertDoesNotThrow(() -> fixtures.deleteTestWorkerDependents());

        assertEquals(0, countOf("SELECT count(*) FROM public.users WHERE id = ?1", generated));
        assertEquals("se fue|se fue", stateOf(created) + "|" + stateOf(signed));
        assertEquals(0, countOf("SELECT count(*) FROM almacen.products WHERE id = ?1", product));
        assertEquals(0, countOf("SELECT count(*) FROM public.worker_audit_logs WHERE changed_by = ?1", generated));
        var authorship = fixtures.userAuthorshipOf(keeper);
        assertEquals("null|null", authorship.createdBy() + "|" + authorship.updatedBy());
    }

    // ---------- fixtures ----------------------------------------------------------

    /** Una cuenta apagada y sin clave usable, con su trabajador, fuera de los prefijos de la limpieza. */
    private int seedKeeper(int index) {
        int workerId = fixtures.seedWorker(KEEPER_DOCUMENTS[index], "Queda", "Limpieza", "sales", false);
        return QuarkusTransaction.requiringNew().call(() -> ((Number) entityManager.createNativeQuery(
                "INSERT INTO public.users (username, password_hash, worker_id, is_active, created_at) "
                    + "VALUES (?1, 'ztest-no-login', ?2, false, CURRENT_TIMESTAMP) RETURNING id")
            .setParameter(1, KEEPERS[index]).setParameter(2, workerId).getSingleResult()).intValue());
    }

    /** Lo que dejo el caso sobre sus dos cuentas, y las cuentas con sus trabajadores, en orden de claves. */
    private void deleteKeepers() {
        String keepers = "(SELECT id FROM public.users WHERE username IN ('" + String.join("', '", KEEPERS) + "'))";
        entityManager.createNativeQuery("DELETE FROM public.user_audit_logs WHERE user_id IN " + keepers
            + " OR changed_by IN " + keepers).executeUpdate();
        entityManager.createNativeQuery("UPDATE public.users SET created_by = NULL WHERE created_by IN " + keepers)
            .executeUpdate();
        entityManager.createNativeQuery("UPDATE public.users SET updated_by = NULL WHERE updated_by IN " + keepers)
            .executeUpdate();
        entityManager.createNativeQuery("DELETE FROM public.users WHERE username IN ('"
            + String.join("', '", KEEPERS) + "')").executeUpdate();
        entityManager.createNativeQuery("DELETE FROM public.workers WHERE document_number IN ('"
            + String.join("', '", KEEPER_DOCUMENTS) + "')").executeUpdate();
    }

    /** Lo que se prueba es la limpieza compartida: si se rompe, esta no deja las cuentas para la clase siguiente. */
    private void deleteGenerated() {
        String names = "('" + GENERATED + "', '" + FLEET_SIGNER + "')";
        String generated = "(SELECT id FROM public.users WHERE username IN " + names + ")";
        entityManager.createNativeQuery("DELETE FROM public.worker_audit_logs WHERE changed_by IN " + generated)
            .executeUpdate();
        entityManager.createNativeQuery("DELETE FROM public.fleet_unit_audit_logs WHERE changed_by IN " + generated)
            .executeUpdate();
        entityManager.createNativeQuery("DELETE FROM almacen.products WHERE created_by IN " + generated)
            .executeUpdate();
        entityManager.createNativeQuery("DELETE FROM public.user_audit_logs WHERE user_id IN " + generated
            + " OR changed_by IN " + generated).executeUpdate();
        entityManager.createNativeQuery("UPDATE public.users SET created_by = NULL WHERE created_by IN " + generated)
            .executeUpdate();
        entityManager.createNativeQuery("UPDATE public.users SET updated_by = NULL WHERE updated_by IN " + generated)
            .executeUpdate();
        entityManager.createNativeQuery("DELETE FROM public.users WHERE username IN " + names).executeUpdate();
    }

    /** Los dos son enteros de una fila sembrada, o nulos; en el texto, un nulo queda NULL. */
    private void signAccount(int accountId, Integer createdBy, Integer updatedBy) {
        entityManager.createNativeQuery("UPDATE public.users SET created_by = " + createdBy + ", updated_by = "
            + updatedBy + " WHERE id = ?1").setParameter(1, accountId).executeUpdate();
    }

    private void deactivate(String table, int unitId) {
        entityManager.createNativeQuery("UPDATE " + table + " SET is_active = false, deactivation_reason = 'vendida', "
                + "deactivated_at = CURRENT_TIMESTAMP WHERE id = ?1")
            .setParameter(1, unitId).executeUpdate();
    }

    /** Como la cuenta que el alta crea con el nombre generado: de prueba por su trabajador, no por su nombre. */
    private int seedAccountOutsideThePrefix(String document, String username) {
        int workerId = fixtures.seedWorker(document, "Limpia", "Generada", "sales", true);
        return QuarkusTransaction.requiringNew().call(() -> ((Number) entityManager.createNativeQuery(
                "INSERT INTO public.users (username, password_hash, worker_id, is_active, created_at) "
                    + "VALUES (?1, 'ztest-no-login', ?2, true, CURRENT_TIMESTAMP) RETURNING id")
            .setParameter(1, username).setParameter(2, workerId).getSingleResult()).intValue());
    }

    /**
     * Solo las unidades de esta clase, por su placa: el barrido de la flota de prueba chocaria con el
     * viaje que una corrida cortada de otra clase dejo sobre una de sus unidades.
     */
    private void deleteOwnFleet() {
        for (String[] tableAndTrail : List.of(new String[] {"public.tractors", "tractor_id"},
                new String[] {"public.trailers", "trailer_id"},
                new String[] {"public.escort_vehicles", "escort_vehicle_id"})) {
            for (String dependent : List.of("public.fleet_unit_audit_logs", "public.fleet_documents")) {
                entityManager.createNativeQuery("DELETE FROM " + dependent + " WHERE " + tableAndTrail[1]
                        + " IN (SELECT id FROM " + tableAndTrail[0] + " WHERE plate IN (?1))")
                    .setParameter(1, OWN_PLATES).executeUpdate();
            }
            entityManager.createNativeQuery("DELETE FROM " + tableAndTrail[0] + " WHERE plate IN (?1)")
                .setParameter(1, OWN_PLATES).executeUpdate();
        }
    }

    private void signUnit(String table, int unitId, Integer createdBy, Integer updatedBy, Integer deactivatedBy) {
        entityManager.createNativeQuery("UPDATE " + table + " SET created_by = CAST(?1 AS INTEGER), "
                + "updated_by = CAST(?2 AS INTEGER), deactivated_by = CAST(?3 AS INTEGER) WHERE id = ?4")
            .setParameter(1, createdBy).setParameter(2, updatedBy).setParameter(3, deactivatedBy)
            .setParameter(4, unitId).executeUpdate();
    }

    private String signaturesOf(String table, int unitId) {
        Object[] row = (Object[]) entityManager.createNativeQuery(
                "SELECT created_by, updated_by, deactivated_by FROM " + table + " WHERE id = ?1")
            .setParameter(1, unitId).getSingleResult();
        return row[0] + "|" + row[1] + "|" + row[2];
    }

    private long trailRow(int accountId, String changeType, int changedBy) {
        return QuarkusTransaction.requiringNew().call(() -> ((Number) entityManager.createNativeQuery(
                "INSERT INTO public.user_audit_logs (user_id, change_type, changed_by) VALUES (?1, ?2, ?3)"
                    + " RETURNING id")
            .setParameter(1, accountId).setParameter(2, changeType).setParameter(3, changedBy)
            .getSingleResult()).longValue());
    }

    private long fleetTrailRow(String unitColumn, int unitId, int changedBy) {
        return QuarkusTransaction.requiringNew().call(() -> ((Number) entityManager.createNativeQuery(
                "INSERT INTO public.fleet_unit_audit_logs (" + unitColumn + ", change_type, changed_by) "
                    + "VALUES (?1, 'CREATED', ?2) RETURNING id")
            .setParameter(1, unitId).setParameter(2, changedBy).getSingleResult()).longValue());
    }

    private void correctDocument(long document, int correctedBy) {
        entityManager.createNativeQuery("UPDATE public.fleet_documents SET corrected_by = ?1, "
                + "corrected_at = CURRENT_TIMESTAMP WHERE id = ?2")
            .setParameter(1, correctedBy).setParameter(2, document).executeUpdate();
    }

    private String fleetDocumentStateOf(long row) {
        return countOf("SELECT count(*) FROM public.fleet_documents WHERE id = ?1", row) == 1 ? "queda" : "se fue";
    }

    private String fleetTrailStateOf(long row) {
        return countOf("SELECT count(*) FROM public.fleet_unit_audit_logs WHERE id = ?1", row) == 1 ? "queda" : "se fue";
    }

    private String stateOf(long row) {
        return countOf("SELECT count(*) FROM public.user_audit_logs WHERE id = ?1", row) == 1 ? "queda" : "se fue";
    }

    private int countOf(String sql, long id) {
        return QuarkusTransaction.requiringNew().call(() -> ((Number) entityManager.createNativeQuery(sql)
            .setParameter(1, id).getSingleResult()).intValue());
    }
}
