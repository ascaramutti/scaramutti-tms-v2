package com.scaramutti.tms.warehouse.withdrawal;

import com.scaramutti.tms.support.WarehouseTestData;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.http.ContentType;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.List;
import java.util.Map;

import static com.scaramutti.tms.support.TestAuth.login;
import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;

@QuarkusTest
class WarehouseWithdrawalEditDeactivatedResourceTest {

    @Inject WarehouseTestData fixtures;
    @Inject EntityManager entityManager;

    enum Kind {
        TRACTOR("tractorId", "public.tractors", "ZT35"),
        TRAILER("trailerId", "public.trailers", "ZT36"),
        ESCORT("escortVehicleId", "public.escort_vehicles", "ZT37");

        final String field;
        final String table;
        final String platePrefix;

        Kind(String field, String table, String platePrefix) {
            this.field = field;
            this.table = table;
            this.platePrefix = platePrefix;
        }

        Kind next() {
            return values()[(ordinal() + 1) % values().length];
        }
    }

    private static final int MISSING_ID = Integer.MAX_VALUE;

    /**
     * Ids de mas de 127: con los ids chicos de una base recien creada, comparar con == en vez de equals da lo
     * mismo por la cache de Integer, y los casos de conservar no lo verian.
     */
    @BeforeEach
    void idsAboveTheIntegerCache() {
        QuarkusTransaction.requiringNew().run(() -> {
            for (String table : List.of("public.workers", "public.tractors", "public.trailers", "public.escort_vehicles")) {
                String sequence = (String) entityManager.createNativeQuery("SELECT pg_get_serial_sequence(?1, 'id')")
                    .setParameter(1, table).getSingleResult();
                entityManager.createNativeQuery("SELECT setval(?1, GREATEST((SELECT last_value FROM " + sequence
                        + "), 1000))").setParameter(1, sequence).getSingleResult();
            }
        });
    }

    @AfterEach
    void cleanupFixtures() {
        QuarkusTransaction.requiringNew().run(() -> {
            entityManager.createNativeQuery(
                "DELETE FROM almacen.audit_logs WHERE entity_type = 'WITHDRAWAL' AND entity_id IN "
                    + "(SELECT id FROM almacen.withdrawals WHERE product_id IN "
                    + "(SELECT id FROM almacen.products WHERE name LIKE 'ZTEST_%'))")
                .executeUpdate();
            fixtures.deleteWarehouseTestData();
            fixtures.deleteTestFleet();
            fixtures.deleteTestWorkers();
        });
    }

    // ---------- se conserva lo que se dio de baja --------------------------------

    @ParameterizedTest
    @EnumSource(Kind.class)
    void keepingItsDeactivatedUnit_theRestOfTheWithdrawalIsEdited(Kind kind) {
        String token = login("admin", "Admin1234");
        int productId = productWithStock("ZTEST_WDB KeepUnit " + kind, token);
        int workerId = fixtures.seedWorker("ZTESTD501");
        int unitId = seedUnit(kind, "01", true);
        int id = createWithdrawal(productId, "2", workerId, kind.field, unitId, token);
        deactivateUnit(kind, unitId);
        String etag = etagOf(id, token);

        given().header("Authorization", "Bearer " + token).header("If-Match", etag)
            .contentType(ContentType.JSON)
            .body(editBody("3", workerId, kind.field, unitId, "Se corrige la cantidad"))
        .when().put("/warehouse/withdrawals/" + id)
        .then().statusCode(200)
            .body("quantity", equalTo(3))
            .body("observations", equalTo("Se corrige la cantidad"))
            .body("fleetUnit.kind", equalTo(kind.name()))
            .body("fleetUnit.id", equalTo(unitId));

        assertEquals(List.of("observations", "quantity"), editedFields(id));
        fixtures.assertStock(productId, "7", token);
    }

    @Test
    void keepingItsDeactivatedReceiver_theRestOfTheWithdrawalIsEdited() {
        String token = login("admin", "Admin1234");
        int productId = productWithStock("ZTEST_WDB KeepWorker", token);
        int workerId = fixtures.seedWorker("ZTESTD502");
        int id = createWithdrawal(productId, "2", workerId, null, null, token);
        deactivateWorker(workerId);
        String etag = etagOf(id, token);

        given().header("Authorization", "Bearer " + token).header("If-Match", etag)
            .contentType(ContentType.JSON)
            .body(editBody("1", workerId, null, null, "Se devolvio uno"))
        .when().put("/warehouse/withdrawals/" + id)
        .then().statusCode(200)
            .body("quantity", equalTo(1))
            .body("receivedBy.id", equalTo(workerId));

        assertEquals(List.of("observations", "quantity"), editedFields(id));
        fixtures.assertStock(productId, "9", token);
    }

    @Test
    void keepingBothItsDeactivatedReceiverAndUnit_theQuantityIsEdited() {
        String token = login("admin", "Admin1234");
        int productId = productWithStock("ZTEST_WDB KeepBoth", token);
        int workerId = fixtures.seedWorker("ZTESTD503");
        int unitId = seedUnit(Kind.TRAILER, "03", true);
        int id = createWithdrawal(productId, "4", workerId, Kind.TRAILER.field, unitId, token);
        deactivateWorker(workerId);
        deactivateUnit(Kind.TRAILER, unitId);
        String etag = etagOf(id, token);

        given().header("Authorization", "Bearer " + token).header("If-Match", etag)
            .contentType(ContentType.JSON)
            .body(editBody("2", workerId, Kind.TRAILER.field, unitId, null))
        .when().put("/warehouse/withdrawals/" + id)
        .then().statusCode(200)
            .body("quantity", equalTo(2))
            .body("receivedBy.id", equalTo(workerId))
            .body("fleetUnit.id", equalTo(unitId));

        assertEquals(List.of("quantity"), editedFields(id));
        fixtures.assertStock(productId, "8", token);
    }

    @ParameterizedTest
    @EnumSource(Kind.class)
    void removingItsDeactivatedUnit_isAChange_andIsRecorded(Kind kind) {
        String token = login("admin", "Admin1234");
        int productId = productWithStock("ZTEST_WDB RemoveUnit " + kind, token);
        int workerId = fixtures.seedWorker("ZTESTD513");
        int unitId = seedUnit(kind, "13", true);
        int id = createWithdrawal(productId, "2", workerId, kind.field, unitId, token);
        deactivateUnit(kind, unitId);
        String etag = etagOf(id, token);

        given().header("Authorization", "Bearer " + token).header("If-Match", etag)
            .contentType(ContentType.JSON)
            .body(editBody("2", workerId, null, null, null))
        .when().put("/warehouse/withdrawals/" + id)
        .then().statusCode(200).body("fleetUnit", nullValue());

        assertEquals(List.of("fleetUnit"), editedFields(id));
    }

    // ---------- lo que cambia tiene que estar activo -----------------------------

    @ParameterizedTest
    @EnumSource(Kind.class)
    void fromNoUnitToADeactivatedOne_isRejectedWithWh004_andWritesNothing(Kind kind) {
        String token = login("admin", "Admin1234");
        int productId = productWithStock("ZTEST_WDB FromNoUnit " + kind, token);
        int workerId = fixtures.seedWorker("ZTESTD514");
        int deactivatedId = seedUnit(kind, "14", false);
        int id = createWithdrawal(productId, "2", workerId, null, null, token);
        String etag = etagOf(id, token);

        given().header("Authorization", "Bearer " + token).header("If-Match", etag)
            .contentType(ContentType.JSON)
            .body(editBody("3", workerId, kind.field, deactivatedId, "Se carga a una unidad de baja"))
        .when().put("/warehouse/withdrawals/" + id)
        .then().statusCode(400).body("code", equalTo("WH-004"));

        assertUntouched(id, etag, productId, "8", token);
    }

    @ParameterizedTest
    @EnumSource(Kind.class)
    void changingToAUnitThatDoesNotExist_isRejectedWithWh004_andWritesNothing(Kind kind) {
        String token = login("admin", "Admin1234");
        int productId = productWithStock("ZTEST_WDB ToMissingUnit " + kind, token);
        int workerId = fixtures.seedWorker("ZTESTD515");
        int unitId = seedUnit(kind, "15", true);
        int id = createWithdrawal(productId, "2", workerId, kind.field, unitId, token);
        deactivateUnit(kind, unitId);
        String etag = etagOf(id, token);

        given().header("Authorization", "Bearer " + token).header("If-Match", etag)
            .contentType(ContentType.JSON)
            .body(editBody("3", workerId, kind.field, MISSING_ID, "Se carga a una unidad que no existe"))
        .when().put("/warehouse/withdrawals/" + id)
        .then().statusCode(400).body("code", equalTo("WH-004"));

        assertUntouched(id, etag, productId, "8", token);
    }

    @Test
    void changingToAReceiverThatDoesNotExist_isRejectedWithWh004_andWritesNothing() {
        String token = login("admin", "Admin1234");
        int productId = productWithStock("ZTEST_WDB ToMissingWorker", token);
        int workerId = fixtures.seedWorker("ZTESTD516");
        int id = createWithdrawal(productId, "2", workerId, null, null, token);
        deactivateWorker(workerId);
        String etag = etagOf(id, token);

        given().header("Authorization", "Bearer " + token).header("If-Match", etag)
            .contentType(ContentType.JSON)
            .body(editBody("3", MISSING_ID, null, null, "Lo recibio alguien que no existe"))
        .when().put("/warehouse/withdrawals/" + id)
        .then().statusCode(400).body("code", equalTo("WH-004"));

        assertUntouched(id, etag, productId, "8", token);
    }

    @ParameterizedTest
    @EnumSource(Kind.class)
    void changingToADeactivatedUnit_isRejectedWithWh004_andWritesNothing(Kind kind) {
        String token = login("admin", "Admin1234");
        int productId = productWithStock("ZTEST_WDB ToDeactivatedUnit " + kind, token);
        int workerId = fixtures.seedWorker("ZTESTD504");
        int unitId = seedUnit(kind, "04", true);
        int deactivatedId = seedUnit(kind, "05", false);
        int id = createWithdrawal(productId, "2", workerId, kind.field, unitId, token);
        deactivateUnit(kind, unitId);
        String etag = etagOf(id, token);

        given().header("Authorization", "Bearer " + token).header("If-Match", etag)
            .contentType(ContentType.JSON)
            .body(editBody("3", workerId, kind.field, deactivatedId, "Se mueve a otra unidad de baja"))
        .when().put("/warehouse/withdrawals/" + id)
        .then().statusCode(400).body("code", equalTo("WH-004"));

        assertUntouched(id, etag, productId, "8", token);
    }

    @ParameterizedTest
    @EnumSource(Kind.class)
    void changingToAnActiveUnit_isAccepted_whileTheOldOneIsDeactivated(Kind kind) {
        String token = login("admin", "Admin1234");
        int productId = productWithStock("ZTEST_WDB ToActiveUnit " + kind, token);
        int workerId = fixtures.seedWorker("ZTESTD505");
        int unitId = seedUnit(kind, "06", true);
        int activeId = seedUnit(kind, "07", true);
        int id = createWithdrawal(productId, "2", workerId, kind.field, unitId, token);
        deactivateUnit(kind, unitId);
        String etag = etagOf(id, token);

        given().header("Authorization", "Bearer " + token).header("If-Match", etag)
            .contentType(ContentType.JSON)
            .body(editBody("2", workerId, kind.field, activeId, null))
        .when().put("/warehouse/withdrawals/" + id)
        .then().statusCode(200)
            .body("fleetUnit.kind", equalTo(kind.name()))
            .body("fleetUnit.id", equalTo(activeId));

        assertEquals(List.of("fleetUnit"), editedFields(id));
    }

    @ParameterizedTest
    @EnumSource(Kind.class)
    void aUnitOfAnotherKindWithTheSameId_isAChange_andHasToBeActive(Kind kind) {
        String token = login("admin", "Admin1234");
        int productId = productWithStock("ZTEST_WDB SameIdOtherKind " + kind, token);
        int workerId = fixtures.seedWorker("ZTESTD506");
        Kind other = kind.next();
        Map<Kind, Integer> sameId = seedTwoUnitsWithTheSameId(kind, other);
        int id = createWithdrawal(productId, "2", workerId, kind.field, sameId.get(kind), token);
        deactivateUnit(kind, sameId.get(kind));
        String etag = etagOf(id, token);

        given().header("Authorization", "Bearer " + token).header("If-Match", etag)
            .contentType(ContentType.JSON)
            .body(editBody("3", workerId, other.field, sameId.get(other), "La unidad era de otro tipo"))
        .when().put("/warehouse/withdrawals/" + id)
        .then().statusCode(400).body("code", equalTo("WH-004"));

        assertUntouched(id, etag, productId, "8", token);
    }

    @Test
    void changingToADeactivatedReceiver_isRejectedWithWh004_andWritesNothing() {
        String token = login("admin", "Admin1234");
        int productId = productWithStock("ZTEST_WDB ToDeactivatedWorker", token);
        int workerId = fixtures.seedWorker("ZTESTD507");
        int deactivatedId = fixtures.seedWorker("ZTESTD508", false);
        int id = createWithdrawal(productId, "2", workerId, null, null, token);
        deactivateWorker(workerId);
        String etag = etagOf(id, token);

        given().header("Authorization", "Bearer " + token).header("If-Match", etag)
            .contentType(ContentType.JSON)
            .body(editBody("3", deactivatedId, null, null, "Lo recibio otro"))
        .when().put("/warehouse/withdrawals/" + id)
        .then().statusCode(400).body("code", equalTo("WH-004"));

        assertUntouched(id, etag, productId, "8", token);
    }

    @Test
    void changingToAnActiveReceiver_isAccepted_whileTheOldOneIsDeactivated() {
        String token = login("admin", "Admin1234");
        int productId = productWithStock("ZTEST_WDB ToActiveWorker", token);
        int workerId = fixtures.seedWorker("ZTESTD509");
        int activeId = fixtures.seedWorker("ZTESTD510");
        int id = createWithdrawal(productId, "2", workerId, null, null, token);
        deactivateWorker(workerId);
        String etag = etagOf(id, token);

        given().header("Authorization", "Bearer " + token).header("If-Match", etag)
            .contentType(ContentType.JSON)
            .body(editBody("2", activeId, null, null, null))
        .when().put("/warehouse/withdrawals/" + id)
        .then().statusCode(200).body("receivedBy.id", equalTo(activeId));

        assertEquals(List.of("receivedBy"), editedFields(id));
    }

    // ---------- el alta no cambia ------------------------------------------------

    @ParameterizedTest
    @EnumSource(Kind.class)
    void creatingWithADeactivatedUnit_staysRejectedWithWh004(Kind kind) {
        String token = login("admin", "Admin1234");
        int productId = productWithStock("ZTEST_WDB CreateUnit " + kind, token);
        int workerId = fixtures.seedWorker("ZTESTD511");
        int deactivatedId = seedUnit(kind, "11", false);

        given().header("Authorization", "Bearer " + token).contentType(ContentType.JSON)
            .body("{\"productId\":" + productId + ",\"quantity\":2,\"receivedByWorkerId\":" + workerId
                + ",\"" + kind.field + "\":" + deactivatedId + "}")
        .when().post("/warehouse/withdrawals")
        .then().statusCode(400).body("code", equalTo("WH-004"));

        fixtures.assertStock(productId, "10", token);
    }

    @Test
    void creatingWithADeactivatedReceiver_staysRejectedWithWh004() {
        String token = login("admin", "Admin1234");
        int productId = productWithStock("ZTEST_WDB CreateWorker", token);
        int deactivatedId = fixtures.seedWorker("ZTESTD512", false);

        given().header("Authorization", "Bearer " + token).contentType(ContentType.JSON)
            .body("{\"productId\":" + productId + ",\"quantity\":2,\"receivedByWorkerId\":" + deactivatedId + "}")
        .when().post("/warehouse/withdrawals")
        .then().statusCode(400).body("code", equalTo("WH-004"));

        fixtures.assertStock(productId, "10", token);
    }

    // ---------- soporte ------------------------------------------------------------

    private int productWithStock(String name, String token) {
        int productId = fixtures.seedProduct(name);
        fixtures.seedOpeningBalance(productId, "10", token);
        return productId;
    }

    private int seedUnit(Kind kind, String suffix, boolean active) {
        String plate = kind.platePrefix + suffix;
        return switch (kind) {
            case TRACTOR -> fixtures.seedTractor(plate, active);
            case TRAILER -> fixtures.seedTrailer(plate, active);
            case ESCORT -> fixtures.seedEscortVehicle(plate, active);
        };
    }

    /**
     * Las dos secuencias se llevan al mismo punto antes de sembrar, para que la coincidencia no dependa de
     * la base. Solo avanzan: ningun id ya entregado se vuelve a entregar.
     */
    private Map<Kind, Integer> seedTwoUnitsWithTheSameId(Kind first, Kind second) {
        QuarkusTransaction.requiringNew().run(() -> {
            long target = ((Number) entityManager.createNativeQuery(
                "SELECT GREATEST((SELECT last_value FROM " + sequenceOf(first) + "), "
                    + "(SELECT last_value FROM " + sequenceOf(second) + "))")
                .getSingleResult()).longValue();
            for (Kind kind : List.of(first, second)) {
                entityManager.createNativeQuery("SELECT setval(pg_get_serial_sequence(?1, 'id'), ?2)")
                    .setParameter(1, kind.table).setParameter(2, target).getSingleResult();
            }
        });
        int firstId = seedUnit(first, "21", true);
        int secondId = seedUnit(second, "22", false);
        assertEquals(firstId, secondId, "la siembra no dio el mismo id a las dos unidades");
        return Map.of(first, firstId, second, secondId);
    }

    private String sequenceOf(Kind kind) {
        return (String) entityManager.createNativeQuery("SELECT pg_get_serial_sequence(?1, 'id')")
            .setParameter(1, kind.table).getSingleResult();
    }

    private void deactivateUnit(Kind kind, int unitId) {
        QuarkusTransaction.requiringNew().run(() -> assertEquals(1, entityManager.createNativeQuery(
            "UPDATE " + kind.table + " SET is_active = false WHERE id = ?1").setParameter(1, unitId).executeUpdate()));
    }

    private void deactivateWorker(int workerId) {
        QuarkusTransaction.requiringNew().run(() -> assertEquals(1, entityManager.createNativeQuery(
            "UPDATE public.workers SET is_active = false WHERE id = ?1").setParameter(1, workerId).executeUpdate()));
    }

    private int createWithdrawal(int productId, String quantity, int workerId, String unitField, Integer unitId,
            String token) {
        String unit = unitField == null ? "" : ",\"" + unitField + "\":" + unitId;
        return given().header("Authorization", "Bearer " + token).contentType(ContentType.JSON)
            .body("{\"productId\":" + productId + ",\"quantity\":" + quantity + ",\"receivedByWorkerId\":" + workerId
                + unit + "}")
        .when().post("/warehouse/withdrawals")
        .then().statusCode(201).extract().jsonPath().getInt("id");
    }

    private String editBody(String quantity, int workerId, String unitField, Integer unitId, String observations) {
        String unit = unitField == null ? "" : ",\"" + unitField + "\":" + unitId;
        String notes = observations == null ? "" : ",\"observations\":\"" + observations + "\"";
        return "{\"quantity\":" + quantity + ",\"receivedByWorkerId\":" + workerId + unit + notes
            + ",\"reason\":\"Correccion del retiro con datos de baja\"}";
    }

    private String etagOf(int id, String token) {
        return given().header("Authorization", "Bearer " + token)
        .when().get("/warehouse/withdrawals/" + id)
        .then().statusCode(200).extract().header("ETag");
    }

    @SuppressWarnings("unchecked")
    private List<String> editedFields(int withdrawalId) {
        return QuarkusTransaction.requiringNew().call(() -> entityManager.createNativeQuery(
            "SELECT field_name FROM almacen.audit_logs WHERE entity_type = 'WITHDRAWAL' AND entity_id = ?1 "
                + "AND change_type = 'FIELD_EDIT' ORDER BY field_name")
            .setParameter(1, withdrawalId).getResultList());
    }

    private void assertUntouched(int id, String etag, int productId, String stock, String token) {
        assertEquals(etag, etagOf(id, token), "el retiro rechazado cambio de version");
        assertEquals(List.of(), editedFields(id), "el retiro rechazado dejo filas de rastro");
        fixtures.assertStock(productId, stock, token);
    }
}
