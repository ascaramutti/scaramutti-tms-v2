package com.scaramutti.tms.fleet;

import com.scaramutti.tms.support.TestWriters;
import com.scaramutti.tms.support.TestWriters.Writer;
import com.scaramutti.tms.support.WarehouseTestData;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.response.Response;
import io.restassured.response.ValidatableResponse;
import io.restassured.specification.RequestSpecification;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Map;

import static com.scaramutti.tms.support.ResponseHeaders.assertNotSent;
import static com.scaramutti.tms.support.TestAuth.adminToken;
import static com.scaramutti.tms.support.TestAuth.fabricateTokenForUser;
import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

/**
 * POST /fleet-units/{kind}/{id}/reactivate. Hermetico: las placas son del rango de prueba. Donde importa
 * quien escribe, es una cuenta de prueba con un id que no es el de su trabajador.
 */
@QuarkusTest
class FleetUnitReactivateResourceTest {

    @Inject WarehouseTestData fixtures;
    @Inject TestWriters testWriters;
    @Inject EntityManager entityManager;
    @Inject DataSource dataSource;

    @AfterEach
    void cleanupFixtures() {
        QuarkusTransaction.requiringNew().run(() -> fixtures.deleteTestFleet());
        fixtures.deleteTestWorkerDependents();
        QuarkusTransaction.requiringNew().run(() -> fixtures.deleteTestWorkers());
    }

    // ---------- la reactivacion limpia los tres datos y deja su fila ---------------------------

    @ParameterizedTest
    @CsvSource({"TRACTOR, public.tractors, tractor_id", "TRAILER, public.trailers, trailer_id",
        "ESCORT, public.escort_vehicles, escort_vehicle_id"})
    void reactivate_clearsTheThreeDataOfTheDeactivation_andLeavesOneRow(String kind, String table, String column) {
        int id = seed(kind, "ZF0901");
        deactivateBySql(table, id, "Vendida");
        Writer writer = testWriters.writer("operations_manager", "F901");
        String expected = rowExpectedAfterReactivating(table, id, writer.userId());

        reactivate(writer.token(), kind, id).statusCode(200)
            .body("kind", equalTo(kind)).body("id", equalTo(id)).body("isActive", equalTo(true))
            .body("deactivationReason", nullValue()).body("deactivatedAt", nullValue())
            .body("deactivatedBy", nullValue()).body("updatedBy.id", equalTo(writer.userId()));

        assertEquals(expected, wholeRowOf(table, id));
        assertEquals("ZF0901|true|null|null|false|" + writer.userId(), rowOf(table, id));
        assertEquals(List.of("REACTIVATED|isActive|Unidad|false|true|null|" + writer.userId()), trailOf(column, id));
    }

    @Test
    void reactivate_movesTheUpdatedAt() {
        int id = fixtures.seedTractor("ZF0902", null, null, null, null);
        deactivateBySql("public.tractors", id, "Vendida");
        String updatedAt = updatedAtOf("public.tractors", id);

        reactivate(adminToken(), "TRACTOR", id).statusCode(200);

        assertNotEquals(updatedAt, updatedAtOf("public.tractors", id), "la reactivacion mueve updated_at");
    }

    @Test
    void reactivate_theUnitReturnsToTheActiveList_andLeavesTheInactiveOne() {
        int id = fixtures.seedTrailer("ZF0903", "CAMACUNA", null, null);
        deactivateBySql("public.trailers", id, "Vendida");

        reactivate(adminToken(), "TRAILER", id).statusCode(200);

        given().header("Authorization", "Bearer " + adminToken()).when().get("/fleet-units?isActive=true")
            .then().statusCode(200).body("plate", hasItem("ZF0903"));
        given().header("Authorization", "Bearer " + adminToken()).when().get("/fleet-units?isActive=false")
            .then().statusCode(200).body("plate", not(hasItem("ZF0903")));
        given().header("Authorization", "Bearer " + adminToken()).when().get("/fleet-units/TRAILER/" + id)
            .then().statusCode(200).body("isActive", equalTo(true)).body("deactivationReason", nullValue());
    }

    @Test
    void reactivate_aUnitDeactivatedBeforeTheApplication_returns200_andLeavesOneRow() {
        int id = fixtures.seedTractor("ZF0904", false);

        reactivate(adminToken(), "TRACTOR", id).statusCode(200).body("isActive", equalTo(true));

        assertEquals("ZF0904|true|null|null|false|" + fixtures.adminId(), rowOf("public.tractors", id));
        assertEquals(List.of("REACTIVATED|isActive|Unidad|false|true|null|" + fixtures.adminId()),
            trailOf("tractor_id", id));
    }

    @Test
    void deactivate_thenReactivate_leavesBothRows_andTheReasonOnlyInTheFirst() {
        int id = fixtures.seedEscortVehicle("ZF0905", null, null, null, null);
        given().header("Authorization", "Bearer " + adminToken()).contentType("application/json")
            .body(Map.of("reason", "Siniestro")).when().post("/fleet-units/ESCORT/" + id + "/deactivate")
            .then().statusCode(200);

        reactivate(adminToken(), "ESCORT", id).statusCode(200).body("isActive", equalTo(true));

        assertEquals(List.of("DEACTIVATED|isActive|Unidad|true|false|Siniestro|" + fixtures.adminId(),
            "REACTIVATED|isActive|Unidad|false|true|null|" + fixtures.adminId()), trailOf("escort_vehicle_id", id));
    }

    // ---------- la repeticion ----------------------------------------------------------------

    @ParameterizedTest
    @CsvSource({"TRACTOR, public.tractors, tractor_id", "TRAILER, public.trailers, trailer_id",
        "ESCORT, public.escort_vehicles, escort_vehicle_id"})
    void reactivate_again_returns200_withoutANewRow_andWithoutMovingTheAuthorship(String kind, String table,
            String column) {
        int id = seed(kind, "ZF0906");
        deactivateBySql(table, id, "Vendida");
        reactivate(adminToken(), kind, id).statusCode(200);
        String updatedAt = updatedAtOf(table, id);
        Writer writer = testWriters.writer("finance_manager", "F906");

        reactivate(writer.token(), kind, id).statusCode(200)
            .body("isActive", equalTo(true)).body("updatedBy.id", equalTo(fixtures.adminId()));

        assertEquals("ZF0906|true|null|null|false|" + fixtures.adminId(), rowOf(table, id));
        assertEquals(updatedAt, updatedAtOf(table, id));
        assertEquals(List.of("REACTIVATED|isActive|Unidad|false|true|null|" + fixtures.adminId()),
            trailOf(column, id));
    }

    @Test
    void reactivate_aUnitThatWasNeverDeactivated_returns200_withoutRow() {
        int id = fixtures.seedTractor("ZF0907", null, null, null, null);
        String updatedAt = updatedAtOf("public.tractors", id);

        reactivate(adminToken(), "TRACTOR", id).statusCode(200).body("isActive", equalTo(true))
            .body("updatedBy", nullValue());

        assertEquals("ZF0907|true|null|null|false|null", rowOf("public.tractors", id));
        assertEquals(updatedAt, updatedAtOf("public.tractors", id));
        assertEquals(List.of(), trailOf("tractor_id", id));
    }

    // ---------- el cuerpo se ignora -------------------------------------------------------------

    @ParameterizedTest
    @CsvSource(value = {
        "application/json|{\"isActive\":false,\"deactivationReason\":\"Vendida\",\"plate\":\"ZF0909\",\"brand\":\"Scania\"}",
        "application/json|{roto",
        "application/json|null",
        "text/plain|activa",
        "application/x-www-form-urlencoded|isActive=false",
        "-|-",
    }, delimiter = '|')
    void reactivate_ignoresAnyBodyAndContentType(String contentType, String body) {
        int id = fixtures.seedTractor("ZF0908", true, "Volvo", "FH", WarehouseTestData.STATUS_MAINTENANCE);
        deactivateBySql("public.tractors", id, "Vendida");

        RequestSpecification request = given().header("Authorization", "Bearer " + adminToken());
        if (!"-".equals(contentType)) {
            request = request.contentType(contentType).body(body);
        }
        request.when().post("/fleet-units/TRACTOR/" + id + "/reactivate").then().statusCode(200)
            .body("isActive", equalTo(true)).body("plate", equalTo("ZF0908")).body("brand", equalTo("Volvo"));

        assertEquals("ZF0908|true|null|null|false|" + fixtures.adminId(), rowOf("public.tractors", id));
        assertEquals("ZF0908|Volvo|FH|maintenance", QuarkusTransaction.requiringNew().call(() ->
            (String) entityManager.createNativeQuery("SELECT unit.plate || '|' || unit.brand || '|' || unit.model "
                    + "|| '|' || lower(status.name) FROM public.tractors unit "
                    + "JOIN public.resource_statuses status ON status.id = unit.status_id WHERE unit.id = ?1")
                .setParameter(1, id).getSingleResult()));
    }

    /** Tambien las claves que vienen nulas: la respuesta es la ficha publicada. */
    @Test
    void reactivate_responseKeys_areTheOnesOfTheDetailInThePublishedContract() {
        int id = fixtures.seedEscortVehicle("ZF0910", null, null, null, null);
        deactivateBySql("public.escort_vehicles", id, "Vendida");

        Map<String, Object> unit = reactivate(adminToken(), "ESCORT", id).statusCode(200).extract().jsonPath()
            .getMap("");
        Map<String, Object> published = given().basePath("/").when().get("/openapi?format=json")
            .then().statusCode(200).extract().jsonPath()
            .getMap("components.schemas.FleetUnitDetailResponse.properties");

        assertEquals(published.keySet(), unit.keySet());
    }

    // ---------- la unidad que no existe y la ruta mal formada ---------------------------------

    @ParameterizedTest
    @CsvSource({"TRACTOR, 2147483647", "TRAILER, 0", "ESCORT, -1"})
    void reactivate_aUnitThatDoesNotExist_returns404Flt001(String kind, int id) {
        reactivate(adminToken(), kind, id).statusCode(404)
            .body("code", equalTo("FLT-001")).body("detail", equalTo("Unidad no encontrada"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/fleet-units/CARRETA/1/reactivate", "/fleet-units/tractor/1/reactivate",
        "/fleet-units/TRACTOR/abc/reactivate", "/fleet-units/TRACTOR/2147483648/reactivate"})
    void reactivate_aMalformedPath_returns404WithoutBody(String path) {
        given().header("Authorization", "Bearer " + adminToken()).when().post(path).then().statusCode(404)
            .body(equalTo(""));
        given().header("Authorization", "Bearer " + adminToken()).contentType("application/json").body("{roto")
            .when().post(path).then().statusCode(404).body(equalTo(""));
    }

    // ---------- el orden y quien escribe ---------------------------------------------------------

    @Test
    void reactivate_aUnitThatDoesNotExist_answersBeforeAWriterNoLongerEnabled() {
        Writer writer = testWriters.writer("general_manager", "F911");
        testWriters.disable(writer, "trabajador");

        reactivate(writer.token(), "TRACTOR", Integer.MAX_VALUE).statusCode(404).body("code", equalTo("FLT-001"));
    }

    @ParameterizedTest
    @CsvSource({"general_manager, F912", "operations_manager, F913", "finance_manager, F914"})
    void reactivate_eachOfTheFourRoles_returns200(String role, String suffix) {
        int id = fixtures.seedTractor("ZF0912", false);
        Writer writer = testWriters.writer(role, suffix);

        reactivate(writer.token(), "TRACTOR", id).statusCode(200).body("isActive", equalTo(true))
            .body("updatedBy.id", equalTo(writer.userId()));
    }

    @Test
    void reactivate_admin_returns200() {
        int id = fixtures.seedTractor("ZF0915", false);

        reactivate(adminToken(), "TRACTOR", id).statusCode(200).body("updatedBy.id", equalTo(fixtures.adminId()));
    }

    @ParameterizedTest
    @CsvSource({"warehouse_keeper, F916", "dispatcher, F917", "sales, F918"})
    void reactivate_aReadOnlyRole_returns403Com003_andWritesNothing(String role, String suffix) {
        Writer reader = testWriters.writer(role, suffix);
        int id = fixtures.seedTractor("ZF0916", null, null, null, null);
        deactivateBySql("public.tractors", id, "Vendida");

        reactivate(reader.token(), "TRACTOR", id).statusCode(403).body("code", equalTo("COM-003"));
        reactivate(reader.token(), "TRACTOR", Integer.MAX_VALUE).statusCode(403).body("code", equalTo("COM-003"));
        assertEquals("ZF0916|false|Vendida|" + fixtures.adminId() + "|true|" + fixtures.adminId(),
            rowOf("public.tractors", id));
        assertEquals(List.of(), trailOf("tractor_id", id));
    }

    @Test
    void reactivate_aReadOnlyRole_answersBeforeAMalformedPath() {
        Writer reader = testWriters.writer("sales", "F919");

        given().header("Authorization", "Bearer " + reader.token()).when().post("/fleet-units/CARRETA/1/reactivate")
            .then().statusCode(403).body("code", equalTo("COM-003"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"driver", "escort", "assistant", "operator"})
    void reactivate_aRoleOutsideTheSeven_returns403Com003(String role) {
        reactivate(fabricateTokenForUser(fixtures.adminId(), "ztestfleet" + role, role), "TRACTOR",
            Integer.MAX_VALUE).statusCode(403).body("code", equalTo("COM-003"));
    }

    @Test
    void reactivate_withoutToken_returns401() {
        int id = fixtures.seedTractor("ZF0920", false);

        given().when().post("/fleet-units/TRACTOR/" + id + "/reactivate").then().statusCode(401);
        assertEquals("ZF0920|false|null|null|false|null", rowOf("public.tractors", id));
    }

    @ParameterizedTest
    @CsvSource({"trabajador, F921", "cuenta, F922", "cargo, F923"})
    void reactivate_aWriterNoLongerEnabled_returns403Com003_andWritesNothing(String what, String suffix) {
        Writer writer = testWriters.writer("general_manager", suffix);
        testWriters.disable(writer, what);
        int id = fixtures.seedTractor("ZF0921", null, null, null, null);
        deactivateBySql("public.tractors", id, "Vendida");

        reactivate(writer.token(), "TRACTOR", id).statusCode(403).body("code", equalTo("COM-003"));
        assertEquals("ZF0921|false|Vendida|" + fixtures.adminId() + "|true|" + fixtures.adminId(),
            rowOf("public.tractors", id));
        assertEquals(List.of(), trailOf("tractor_id", id));
    }

    @Test
    void reactivate_again_byAWriterNoLongerEnabled_returns403Com003() {
        Writer writer = testWriters.writer("general_manager", "F924");
        testWriters.disable(writer, "cuenta");
        int id = fixtures.seedTractor("ZF0924", null, null, null, null);

        reactivate(writer.token(), "TRACTOR", id).statusCode(403).body("code", equalTo("COM-003"));
    }

    // ---------- lo que retiene la unidad ---------------------------------------------------------

    /** Sin hilos: otra operacion tiene la fila y no termina dentro del tope, en los tres tipos. */
    @ParameterizedTest
    @CsvSource({"TRACTOR, public.tractors, tractor_id", "TRAILER, public.trailers, trailer_id",
        "ESCORT, public.escort_vehicles, escort_vehicle_id"})
    void reactivate_aRowThatAnotherOperationHolds_returns409Flt007_andWritesNothing(String kind, String table,
            String column) throws Exception {
        int id = seed(kind, "ZF0925");
        deactivateBySql(table, id, "Vendida");

        Response response = whileHeld("SELECT id FROM " + table + " WHERE id = ? FOR NO KEY UPDATE", id,
            () -> reactivate(adminToken(), kind, id).extract().response());

        assertConflict(response);
        assertEquals("ZF0925|false|Vendida|" + fixtures.adminId() + "|true|" + fixtures.adminId(), rowOf(table, id));
        assertEquals(List.of(), trailOf(column, id));
    }

    /** La repeticion tambien toma la fila: lee si esta activa con la fila tomada. */
    @Test
    void reactivate_again_onARowThatAnotherOperationHolds_returns409Flt007() throws Exception {
        int id = fixtures.seedTractor("ZF0926", null, null, null, null);

        Response response = whileHeld("SELECT id FROM public.tractors WHERE id = ? FOR NO KEY UPDATE", id,
            () -> reactivate(adminToken(), "TRACTOR", id).extract().response());

        assertConflict(response);
    }

    /** Lo que retiene una asignacion o un retiro que se esta guardando con la unidad. */
    @Test
    void reactivate_whileAnAssignmentHoldsTheUnit_enters() throws Exception {
        int id = fixtures.seedTrailer("ZF0927", "CAMACUNA", null, null);
        deactivateBySql("public.trailers", id, "Vendida");

        Response response = whileHeld("SELECT id FROM public.trailers WHERE id = ? FOR KEY SHARE", id,
            () -> reactivate(adminToken(), "TRAILER", id).extract().response());

        assertEquals(200, response.statusCode());
        assertEquals("ZF0927|true|null|null|false|" + fixtures.adminId(), rowOf("public.trailers", id));
    }

    /** Al escribir, la reactivacion espera la fila de quien firma: si otra operacion la retiene, no es un 500. */
    @Test
    void reactivate_whileTheSignerRowIsHeld_returns409Flt007_andWritesNothing() throws Exception {
        int id = fixtures.seedTractor("ZF0928", null, null, null, null);
        deactivateBySql("public.tractors", id, "Vendida");
        Writer writer = testWriters.writer("general_manager", "F928");

        Response response = whileHeld("SELECT id FROM public.users WHERE id = ? FOR UPDATE", writer.userId(),
            () -> reactivate(writer.token(), "TRACTOR", id).extract().response());

        assertConflict(response);
        assertEquals("ZF0928|false|Vendida|" + fixtures.adminId() + "|true|" + fixtures.adminId(),
            rowOf("public.tractors", id));
        assertEquals(List.of(), trailOf("tractor_id", id));
    }

    /** Si reactiva quien dio de baja, la unidad no cambia de firma: solo espera la fila de rastro. */
    @Test
    void reactivate_bySameWriterWhoDeactivated_whileTheirRowIsHeld_returns409Flt007_andWritesNothing()
            throws Exception {
        int id = fixtures.seedTractor("ZF0930", null, null, null, null);
        Writer writer = testWriters.writer("general_manager", "F930");
        given().header("Authorization", "Bearer " + writer.token()).contentType("application/json")
            .body(Map.of("reason", "Siniestro")).when().post("/fleet-units/TRACTOR/" + id + "/deactivate")
            .then().statusCode(200);

        Response response = whileHeld("SELECT id FROM public.users WHERE id = ? FOR UPDATE", writer.userId(),
            () -> reactivate(writer.token(), "TRACTOR", id).extract().response());

        assertConflict(response);
        assertEquals("ZF0930|false|Siniestro|" + writer.userId() + "|true|" + writer.userId(),
            rowOf("public.tractors", id));
        assertEquals(List.of("DEACTIVATED|isActive|Unidad|true|false|Siniestro|" + writer.userId()),
            trailOf("tractor_id", id));
    }

    // ---------- cabeceras -----------------------------------------------------------------------

    @Test
    void reactivate_isNotStored() {
        int id = fixtures.seedTractor("ZF0929", false);

        reactivate(adminToken(), "TRACTOR", id).statusCode(200)
            .header("Cache-Control", "no-store").header("Vary", "Authorization");
    }

    @Test
    void reactivate_anError_isNotMarkedAsNotStored() {
        Response response = reactivate(adminToken(), "TRACTOR", Integer.MAX_VALUE).extract().response();

        assertEquals(404, response.statusCode());
        assertNotSent(response, "Cache-Control", "Vary");
    }

    // ---------- fixtures ---------------------------------------------------------------------

    private interface HeldCall {
        Response call();
    }

    /** El motor corta al titular: un pedido que no respete el tope no cuelga el caso. */
    private Response whileHeld(String holderSql, Object parameter, HeldCall call) throws SQLException {
        try (Connection holder = dataSource.getConnection()) {
            holder.setAutoCommit(false);
            try {
                try (Statement statement = holder.createStatement()) {
                    statement.execute("SET LOCAL idle_in_transaction_session_timeout = '5s'");
                }
                try (PreparedStatement statement = holder.prepareStatement(holderSql)) {
                    statement.setObject(1, parameter);
                    statement.execute();
                }
                return call.call();
            } finally {
                rollbackUnlessTerminated(holder);
            }
        }
    }

    private ValidatableResponse reactivate(String token, String kind, int id) {
        return given().header("Authorization", "Bearer " + token)
            .when().post("/fleet-units/" + kind + "/" + id + "/reactivate").then();
    }

    private int seed(String kind, String plate) {
        return switch (kind) {
            case "TRACTOR" -> fixtures.seedTractor(plate, null, null, null, null);
            case "TRAILER" -> fixtures.seedTrailer(plate, "PLATAFORMA", null, null);
            default -> fixtures.seedEscortVehicle(plate, null, null, null, null);
        };
    }

    /** Con los tres datos de la baja y firmada por admin, sin su fila de rastro. */
    private void deactivateBySql(String table, int id, String reason) {
        QuarkusTransaction.requiringNew().run(() -> entityManager.createNativeQuery("UPDATE " + table
                + " SET is_active = false, deactivation_reason = ?1, deactivated_at = now(), deactivated_by = ?2, "
                + "updated_by = ?2 WHERE id = ?3")
            .setParameter(1, reason).setParameter(2, fixtures.adminId()).setParameter(3, id).executeUpdate());
    }

    private static void assertConflict(Response response) {
        assertEquals(409, response.statusCode());
        assertEquals(List.of("FLT-007", "La unidad está siendo modificada por otra operación"),
            List.of(response.jsonPath().getString("code"), response.jsonPath().getString("detail")));
    }

    private String rowOf(String table, int id) {
        return QuarkusTransaction.requiringNew().call(() -> (String) entityManager.createNativeQuery(
                "SELECT plate || '|' || is_active || '|' || coalesce(deactivation_reason, 'null') || '|' "
                    + "|| coalesce(deactivated_by::text, 'null') || '|' || (deactivated_at IS NOT NULL) || '|' "
                    + "|| coalesce(updated_by::text, 'null') FROM " + table + " WHERE id = ?1")
            .setParameter(1, id).getSingleResult());
    }

    private String wholeRowOf(String table, int id) {
        return QuarkusTransaction.requiringNew().call(() -> (String) entityManager.createNativeQuery(
                "SELECT (to_jsonb(unit) - 'updated_at')::text FROM " + table + " unit WHERE id = ?1")
            .setParameter(1, id).getSingleResult());
    }

    private String rowExpectedAfterReactivating(String table, int id, int writerId) {
        return QuarkusTransaction.requiringNew().call(() -> (String) entityManager.createNativeQuery(
                "SELECT ((to_jsonb(unit) - 'updated_at') || jsonb_build_object('is_active', true, "
                    + "'deactivation_reason', null, 'deactivated_at', null, 'deactivated_by', null, "
                    + "'updated_by', ?2))::text FROM " + table + " unit WHERE id = ?1")
            .setParameter(1, id).setParameter(2, writerId).getSingleResult());
    }

    private String updatedAtOf(String table, int id) {
        return QuarkusTransaction.requiringNew().call(() -> String.valueOf(entityManager.createNativeQuery(
                "SELECT updated_at FROM " + table + " WHERE id = ?1").setParameter(1, id).getSingleResult()));
    }

    @SuppressWarnings("unchecked")
    private List<String> trailOf(String column, int id) {
        return QuarkusTransaction.requiringNew().call(() -> {
            assertEquals(0, ((Number) entityManager.createNativeQuery(
                    "SELECT count(*) FROM public.fleet_unit_audit_logs WHERE " + column + " = ?1 "
                        + "AND 'null' IN (old_value, new_value, reason)")
                .setParameter(1, id).getSingleResult()).intValue(), "el texto 'null' se leeria igual que el nulo");
            return entityManager.createNativeQuery(
                    "SELECT change_type || '|' || field_name || '|' || field_label || '|' || coalesce(old_value, 'null') "
                        + "|| '|' || coalesce(new_value, 'null') || '|' || coalesce(reason, 'null') || '|' || changed_by "
                        + "FROM public.fleet_unit_audit_logs WHERE " + column + " = ?1 ORDER BY id")
                .setParameter(1, id).getResultList();
        });
    }

    /** Si el motor ya corto al titular, no hay nada que deshacer: gana la asercion del caso. */
    private static void rollbackUnlessTerminated(Connection holder) throws SQLException {
        try {
            holder.rollback();
        } catch (SQLException rollbackFailed) {
            if (holder.isValid(1)) {
                throw rollbackFailed;
            }
        }
    }
}
