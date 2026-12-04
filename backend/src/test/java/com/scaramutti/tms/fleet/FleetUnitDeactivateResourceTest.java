package com.scaramutti.tms.fleet;

import com.scaramutti.tms.shared.util.DateUtils;
import com.scaramutti.tms.support.HermeticTestData;
import com.scaramutti.tms.support.OperationsTestData;
import com.scaramutti.tms.support.TestWriters;
import com.scaramutti.tms.support.TestWriters.Writer;
import com.scaramutti.tms.support.WarehouseTestData;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.path.json.JsonPath;
import io.restassured.response.Response;
import io.restassured.response.ValidatableResponse;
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
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.HashMap;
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
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * POST /fleet-units/{kind}/{id}/deactivate. Hermetico: las placas son del rango de prueba y los viajes
 * cuelgan de un cliente de prueba. Donde importa quien escribe, es una cuenta de prueba con un id que
 * no es el de su trabajador.
 */
@QuarkusTest
class FleetUnitDeactivateResourceTest {

    private static final String REASON_REQUIRED = "Dar de baja exige un motivo de al menos 3 caracteres";

    @Inject WarehouseTestData fixtures;
    @Inject OperationsTestData operationsFixtures;
    @Inject HermeticTestData hermeticFixtures;
    @Inject TestWriters testWriters;
    @Inject EntityManager entityManager;
    @Inject DataSource dataSource;

    @AfterEach
    void cleanupFixtures() {
        operationsFixtures.deleteTestServices();
        QuarkusTransaction.requiringNew().run(() -> fixtures.deleteTestFleet());
        fixtures.deleteTestWorkerDependents();
        QuarkusTransaction.requiringNew().run(() -> fixtures.deleteTestWorkers());
        hermeticFixtures.cleanup();
    }

    // ---------- la baja escribe los tres datos y deja su fila ---------------------------------

    @ParameterizedTest
    @CsvSource({"TRACTOR, public.tractors, tractor_id", "TRAILER, public.trailers, trailer_id",
        "ESCORT, public.escort_vehicles, escort_vehicle_id"})
    void deactivate_writesTheReasonWhenAndWho_andLeavesOneRow(String kind, String table, String column) {
        int id = seed(kind, "ZF0801");
        Writer writer = testWriters.writer("operations_manager", "F801");
        OffsetDateTime before = databaseClock();

        JsonPath unit = deactivate(writer.token(), kind, id, Map.of("reason", "Vendida")).statusCode(200)
            .body("kind", equalTo(kind)).body("id", equalTo(id)).body("isActive", equalTo(false))
            .body("deactivationReason", equalTo("Vendida")).body("deactivatedBy.id", equalTo(writer.userId()))
            .body("updatedBy.id", equalTo(writer.userId())).extract().jsonPath();
        OffsetDateTime after = databaseClock();

        assertEquals("ZF0801|false|Vendida|" + writer.userId() + "|" + writer.userId(), rowOf(table, id));
        OffsetDateTime deactivatedAt = deactivatedAtOf(table, id);
        assertTrue(!deactivatedAt.isBefore(before) && !deactivatedAt.isAfter(after), deactivatedAt.toString());
        assertEquals(deactivatedAt.toInstant(), OffsetDateTime.parse(unit.getString("deactivatedAt")).toInstant());
        assertEquals(List.of("DEACTIVATED|isActive|Unidad|true|false|Vendida|" + writer.userId()),
            trailOf(column, id));
    }

    @Test
    void deactivate_movesTheUpdatedAt() {
        int id = fixtures.seedTractor("ZF0802", null, null, null, null);
        String updatedAt = updatedAtOf("public.tractors", id);

        deactivate(adminToken(), "TRACTOR", id, Map.of("reason", "Siniestro")).statusCode(200);

        assertTrue(!updatedAt.equals(updatedAtOf("public.tractors", id)), "la baja mueve updated_at");
    }

    @Test
    void deactivate_theUnitLeavesTheActiveList_andStaysInTheInactiveOne() {
        int id = fixtures.seedTrailer("ZF0803", "CAMACUNA", null, null);

        deactivate(adminToken(), "TRAILER", id, Map.of("reason", "Vendida")).statusCode(200);

        given().header("Authorization", "Bearer " + adminToken()).when().get("/fleet-units?isActive=true")
            .then().statusCode(200).body("plate", not(hasItem("ZF0803")));
        given().header("Authorization", "Bearer " + adminToken()).when().get("/fleet-units?isActive=false")
            .then().statusCode(200).body("plate", hasItem("ZF0803"));
        given().header("Authorization", "Bearer " + adminToken()).when().get("/fleet-units/TRAILER/" + id)
            .then().statusCode(200).body("isActive", equalTo(false)).body("deactivationReason", equalTo("Vendida"));
    }

    @Test
    void deactivate_trimsTheReason() {
        int id = fixtures.seedTractor("ZF0804", null, null, null, null);
        String reason = " \t" + (char) 0x3000 + "Siniestro en ruta" + (char) 0x00A0 + " ";

        deactivate(adminToken(), "TRACTOR", id, Map.of("reason", reason)).statusCode(200)
            .body("deactivationReason", equalTo("Siniestro en ruta"));
        assertEquals("ZF0804|false|Siniestro en ruta|" + fixtures.adminId() + "|" + fixtures.adminId(),
            rowOf("public.tractors", id));
    }

    @Test
    void deactivate_withTripsInCourse_returns200_andBringsThem() {
        int id = fixtures.seedTractor("ZF0805", null, null, null, null);
        Trip inCourse = createTrip();
        operationsFixtures.forceServiceResources(inCourse.id(), null, id, null);
        operationsFixtures.forceServiceStatus(inCourse.id(), "IN_PROGRESS");

        JsonPath unit = deactivate(adminToken(), "TRACTOR", id, Map.of("reason", "Vendida")).statusCode(200)
            .body("isActive", equalTo(false)).extract().jsonPath();

        assertEquals(List.of(Map.of("id", (int) inCourse.id(), "code", inCourse.code(), "status", "IN_PROGRESS")),
            unit.getList("activeServices"));
    }

    // ---------- el motivo ----------------------------------------------------------------

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "ab", " ab ", "\tab\n"})
    void deactivate_aReasonShorterThanThree_returns400Flt004_andWritesNothing(String reason) {
        int id = fixtures.seedTractor("ZF0806", null, null, null, null);

        deactivate(adminToken(), "TRACTOR", id, Map.of("reason", reason)).statusCode(400)
            .body("code", equalTo("FLT-004")).body("detail", equalTo(REASON_REQUIRED));
        assertEquals("ZF0806|true|null|null|null", rowOf("public.tractors", id));
        assertEquals(List.of(), trailOf("tractor_id", id));
    }

    @Test
    void deactivate_aReasonOfTwoBetweenUnicodeSpaces_returns400Flt004() {
        int id = fixtures.seedTractor("ZF0807", null, null, null, null);
        String reason = (char) 0x3000 + "ab" + (char) 0x2003;

        deactivate(adminToken(), "TRACTOR", id, Map.of("reason", reason)).statusCode(400)
            .body("code", equalTo("FLT-004"));
    }

    @Test
    void deactivate_withoutReason_orWithItNull_returns400Flt004() {
        int id = fixtures.seedTractor("ZF0808", null, null, null, null);
        Map<String, Object> nullReason = new HashMap<>();
        nullReason.put("reason", null);

        deactivate(adminToken(), "TRACTOR", id, Map.of()).statusCode(400).body("code", equalTo("FLT-004"));
        deactivate(adminToken(), "TRACTOR", id, nullReason).statusCode(400).body("code", equalTo("FLT-004"));
        assertEquals("ZF0808|true|null|null|null", rowOf("public.tractors", id));
    }

    @Test
    void deactivate_aReasonOfThree_isEnough() {
        int id = fixtures.seedEscortVehicle("ZF0809", null, null, null, null);

        deactivate(adminToken(), "ESCORT", id, Map.of("reason", " abc ")).statusCode(200)
            .body("deactivationReason", equalTo("abc"));
    }

    @Test
    void deactivate_aReasonOf200_entersWhole_andOf201_returns400Com001_alsoWithSpacesThatWouldBeTrimmed() {
        int id = fixtures.seedTractor("ZF0810", null, null, null, null);
        int other = fixtures.seedTractor("ZF0811", null, null, null, null);

        deactivate(adminToken(), "TRACTOR", other, Map.of("reason", "m".repeat(201))).statusCode(400)
            .body("code", equalTo("COM-001"));
        deactivate(adminToken(), "TRACTOR", other, Map.of("reason", " " + "m".repeat(200))).statusCode(400)
            .body("code", equalTo("COM-001"));
        assertEquals("ZF0811|true|null|null|null", rowOf("public.tractors", other));
        deactivate(adminToken(), "TRACTOR", id, Map.of("reason", "m".repeat(200))).statusCode(200)
            .body("deactivationReason", equalTo("m".repeat(200)));
    }

    @Test
    void deactivate_aReasonWithTheNullCharacter_returns400Com001_beforeItsLength() {
        int id = fixtures.seedTractor("ZF0812", null, null, null, null);

        deactivate(adminToken(), "TRACTOR", id, Map.of("reason", "Vendida" + (char) 0)).statusCode(400)
            .body("code", equalTo("COM-001"));
        deactivate(adminToken(), "TRACTOR", id, Map.of("reason", "a" + (char) 0)).statusCode(400)
            .body("code", equalTo("COM-001"));
        assertEquals("ZF0812|true|null|null|null", rowOf("public.tractors", id));
    }

    // ---------- la repeticion ----------------------------------------------------------------

    @ParameterizedTest
    @CsvSource({"TRACTOR, public.tractors, tractor_id", "TRAILER, public.trailers, trailer_id",
        "ESCORT, public.escort_vehicles, escort_vehicle_id"})
    void deactivate_again_returns200_withoutANewRow_andWithoutTouchingTheFirstOne(String kind, String table,
            String column) {
        int id = seed(kind, "ZF0813");
        deactivate(adminToken(), kind, id, Map.of("reason", "Vendida")).statusCode(200);
        String updatedAt = updatedAtOf(table, id);
        OffsetDateTime deactivatedAt = deactivatedAtOf(table, id);
        Writer writer = testWriters.writer("finance_manager", "F813");

        deactivate(writer.token(), kind, id, Map.of("reason", "Chatarra")).statusCode(200)
            .body("isActive", equalTo(false)).body("deactivationReason", equalTo("Vendida"))
            .body("deactivatedBy.id", equalTo(fixtures.adminId())).body("updatedBy.id", equalTo(fixtures.adminId()));

        assertEquals("ZF0813|false|Vendida|" + fixtures.adminId() + "|" + fixtures.adminId(), rowOf(table, id));
        assertEquals(updatedAt, updatedAtOf(table, id));
        assertEquals(deactivatedAt, deactivatedAtOf(table, id));
        assertEquals(List.of("DEACTIVATED|isActive|Unidad|true|false|Vendida|" + fixtures.adminId()),
            trailOf(column, id));
    }

    @Test
    void deactivate_aUnitDeactivatedBeforeTheApplication_staysWithoutReason_andWithoutRow() {
        int id = fixtures.seedTractor("ZF0814", false);
        String updatedAt = updatedAtOf("public.tractors", id);

        deactivate(adminToken(), "TRACTOR", id, Map.of("reason", "Vendida")).statusCode(200)
            .body("isActive", equalTo(false)).body("deactivationReason", nullValue())
            .body("deactivatedBy", nullValue()).body("deactivatedAt", nullValue());

        assertEquals("ZF0814|false|null|null|null", rowOf("public.tractors", id));
        assertEquals(updatedAt, updatedAtOf("public.tractors", id));
        assertEquals(List.of(), trailOf("tractor_id", id));
    }

    @Test
    void deactivate_again_withAShortReason_returns400Flt004() {
        int id = fixtures.seedTractor("ZF0815", false);

        deactivate(adminToken(), "TRACTOR", id, Map.of("reason", "ab")).statusCode(400)
            .body("code", equalTo("FLT-004"));
    }

    // ---------- lo que la baja no toca ---------------------------------------------------------

    @Test
    void deactivate_theDataTheAvailabilityAndTheBodyExtras_areNotTouched() {
        int id = fixtures.seedTractor("ZF0816", true, "Volvo", "FH", WarehouseTestData.STATUS_MAINTENANCE);
        Map<String, Object> request = new HashMap<>();
        request.put("reason", "Vendida");
        request.put("plate", "ZF0817");
        request.put("brand", "Scania");
        request.put("isActive", true);
        request.put("deactivatedBy", Integer.MAX_VALUE);

        deactivate(adminToken(), "TRACTOR", id, request).statusCode(200).body("plate", equalTo("ZF0816"))
            .body("brand", equalTo("Volvo")).body("model", equalTo("FH")).body("isActive", equalTo(false))
            .body("deactivatedBy.id", equalTo(fixtures.adminId())).body("createdBy", nullValue());

        assertEquals("ZF0816|Volvo|FH|maintenance", QuarkusTransaction.requiringNew().call(() ->
            (String) entityManager.createNativeQuery("SELECT unit.plate || '|' || unit.brand || '|' || unit.model "
                    + "|| '|' || lower(status.name) FROM public.tractors unit "
                    + "JOIN public.resource_statuses status ON status.id = unit.status_id WHERE unit.id = ?1")
                .setParameter(1, id).getSingleResult()));
    }

    /** Tambien las claves que vienen nulas: la respuesta es la ficha publicada. */
    @Test
    void deactivate_responseKeys_areTheOnesOfTheDetailInThePublishedContract() {
        int id = fixtures.seedEscortVehicle("ZF0818", null, null, null, null);

        Map<String, Object> unit = deactivate(adminToken(), "ESCORT", id, Map.of("reason", "Vendida"))
            .statusCode(200).extract().jsonPath().getMap("");
        Map<String, Object> published = given().basePath("/").when().get("/openapi?format=json")
            .then().statusCode(200).extract().jsonPath()
            .getMap("components.schemas.FleetUnitDetailResponse.properties");

        assertEquals(published.keySet(), unit.keySet());
    }

    // ---------- la unidad que no existe y la ruta mal formada ---------------------------------

    @ParameterizedTest
    @CsvSource({"TRACTOR, 2147483647", "TRAILER, 0", "ESCORT, -1"})
    void deactivate_aUnitThatDoesNotExist_returns404Flt001(String kind, int id) {
        deactivate(adminToken(), kind, id, Map.of("reason", "Vendida")).statusCode(404)
            .body("code", equalTo("FLT-001")).body("detail", equalTo("Unidad no encontrada"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/fleet-units/CARRETA/1/deactivate", "/fleet-units/tractor/1/deactivate",
        "/fleet-units/TRACTOR/abc/deactivate", "/fleet-units/TRACTOR/2147483648/deactivate"})
    void deactivate_aMalformedPath_returns404WithoutBody_beforeTheValidation(String path) {
        given().header("Authorization", "Bearer " + adminToken()).contentType("application/json")
            .body(Map.of("reason", "m".repeat(201))).when().post(path).then().statusCode(404).body(equalTo(""));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "null"})
    void deactivate_aMalformedPath_returns404WithoutBody_beforeTheMissingBody(String requestBody) {
        given().header("Authorization", "Bearer " + adminToken()).contentType("application/json").body(requestBody)
            .when().post("/fleet-units/CARRETA/1/deactivate").then().statusCode(404).body(equalTo(""));
    }

    /** El cuerpo se lee antes de convertir la ruta: uno ilegible sale antes que el 404 sin cuerpo. */
    @Test
    void deactivate_anUnreadableBody_returns400WithoutProblem_evenOnAMalformedPath() {
        given().header("Authorization", "Bearer " + adminToken()).contentType("application/json")
            .body("{\"reason\":[\"Vendida\"]}")
            .when().post("/fleet-units/CARRETA/1/deactivate").then().statusCode(400).body("code", nullValue());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "null"})
    void deactivate_withoutBody_returns400Com001(String requestBody) {
        int id = fixtures.seedTractor("ZF0819", null, null, null, null);

        given().header("Authorization", "Bearer " + adminToken()).contentType("application/json").body(requestBody)
            .when().post("/fleet-units/TRACTOR/" + id + "/deactivate").then().statusCode(400)
            .body("code", equalTo("COM-001"));
        assertEquals("ZF0819|true|null|null|null", rowOf("public.tractors", id));
    }

    // ---------- el orden -------------------------------------------------------------------

    @Test
    void deactivate_theMissingReason_answersBeforeAUnitThatDoesNotExist() {
        deactivate(adminToken(), "TRACTOR", Integer.MAX_VALUE, Map.of("reason", "ab")).statusCode(400)
            .body("code", equalTo("FLT-004"));
    }

    @Test
    void deactivate_aUnitThatDoesNotExist_answersBeforeAWriterNoLongerEnabled() {
        Writer writer = testWriters.writer("general_manager", "F820");
        testWriters.disable(writer, "trabajador");

        deactivate(writer.token(), "TRACTOR", Integer.MAX_VALUE, Map.of("reason", "Vendida")).statusCode(404)
            .body("code", equalTo("FLT-001"));
    }

    @Test
    void deactivate_theMissingReason_answersBeforeAWriterNoLongerEnabled() {
        Writer writer = testWriters.writer("general_manager", "F821");
        testWriters.disable(writer, "trabajador");
        int id = fixtures.seedTractor("ZF0821", null, null, null, null);

        deactivate(writer.token(), "TRACTOR", id, Map.of("reason", "ab")).statusCode(400)
            .body("code", equalTo("FLT-004"));
    }

    // ---------- quien escribe -----------------------------------------------------------------

    @ParameterizedTest
    @CsvSource({"general_manager, F822", "operations_manager, F823", "finance_manager, F824"})
    void deactivate_eachOfTheFourRoles_returns200(String role, String suffix) {
        int id = fixtures.seedTractor("ZF0822", null, null, null, null);
        Writer writer = testWriters.writer(role, suffix);

        deactivate(writer.token(), "TRACTOR", id, Map.of("reason", "Vendida")).statusCode(200)
            .body("deactivatedBy.id", equalTo(writer.userId()));
    }

    @Test
    void deactivate_admin_returns200() {
        int id = fixtures.seedTractor("ZF0825", null, null, null, null);

        deactivate(adminToken(), "TRACTOR", id, Map.of("reason", "Vendida")).statusCode(200)
            .body("deactivatedBy.id", equalTo(fixtures.adminId()));
    }

    @ParameterizedTest
    @CsvSource({"warehouse_keeper, F826", "dispatcher, F827", "sales, F828"})
    void deactivate_aReadOnlyRole_returns403Com003_beforeTheValidation_andWritesNothing(String role, String suffix) {
        Writer reader = testWriters.writer(role, suffix);
        int id = fixtures.seedTractor("ZF0826", null, null, null, null);

        deactivate(reader.token(), "TRACTOR", id, Map.of("reason", "Vendida")).statusCode(403)
            .body("code", equalTo("COM-003"));
        deactivate(reader.token(), "TRACTOR", Integer.MAX_VALUE, Map.of("reason", "ab")).statusCode(403)
            .body("code", equalTo("COM-003"));
        deactivate(reader.token(), "TRACTOR", id, Map.of("reason", "m".repeat(201))).statusCode(403)
            .body("code", equalTo("COM-003"));
        assertEquals("ZF0826|true|null|null|null", rowOf("public.tractors", id));
        assertEquals(List.of(), trailOf("tractor_id", id));
    }

    @Test
    void deactivate_aReadOnlyRole_answersBeforeAMalformedPath() {
        Writer reader = testWriters.writer("sales", "F829");

        given().header("Authorization", "Bearer " + reader.token()).contentType("application/json")
            .body(Map.of("reason", "Vendida")).when().post("/fleet-units/CARRETA/1/deactivate").then()
            .statusCode(403).body("code", equalTo("COM-003"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"driver", "escort", "assistant", "operator"})
    void deactivate_aRoleOutsideTheSeven_returns403Com003(String role) {
        deactivate(fabricateTokenForUser(fixtures.adminId(), "ztestfleet" + role, role), "TRACTOR",
            Integer.MAX_VALUE, Map.of("reason", "Vendida")).statusCode(403).body("code", equalTo("COM-003"));
    }

    @Test
    void deactivate_withoutToken_returns401() {
        int id = fixtures.seedTractor("ZF0830", null, null, null, null);

        given().contentType("application/json").body(Map.of("reason", "Vendida"))
            .when().post("/fleet-units/TRACTOR/" + id + "/deactivate").then().statusCode(401);
        assertEquals("ZF0830|true|null|null|null", rowOf("public.tractors", id));
    }

    /** El token vale hasta que vence; quien escribe se relee de la base antes de tomar la fila. */
    @ParameterizedTest
    @CsvSource({"trabajador, F831", "cuenta, F832", "cargo, F833"})
    void deactivate_aWriterNoLongerEnabled_returns403Com003_andWritesNothing(String what, String suffix) {
        Writer writer = testWriters.writer("general_manager", suffix);
        testWriters.disable(writer, what);
        int id = fixtures.seedTractor("ZF0831", null, null, null, null);

        deactivate(writer.token(), "TRACTOR", id, Map.of("reason", "Vendida")).statusCode(403)
            .body("code", equalTo("COM-003"));
        assertEquals("ZF0831|true|null|null|null", rowOf("public.tractors", id));
        assertEquals(List.of(), trailOf("tractor_id", id));
    }

    @Test
    void deactivate_again_byAWriterNoLongerEnabled_returns403Com003() {
        Writer writer = testWriters.writer("general_manager", "F841");
        testWriters.disable(writer, "trabajador");
        int id = fixtures.seedTractor("ZF0841", false);

        deactivate(writer.token(), "TRACTOR", id, Map.of("reason", "Vendida")).statusCode(403)
            .body("code", equalTo("COM-003"));
        assertEquals("ZF0841|false|null|null|null", rowOf("public.tractors", id));
    }

    // ---------- lo que retiene la unidad o la placa ---------------------------------------------

    /** Sin hilos: otra operacion tiene la fila y no termina dentro del tope, en los tres tipos. */
    @ParameterizedTest
    @CsvSource({"TRACTOR, public.tractors, tractor_id", "TRAILER, public.trailers, trailer_id",
        "ESCORT, public.escort_vehicles, escort_vehicle_id"})
    void deactivate_aRowThatAnotherOperationHolds_returns409Flt007_andWritesNothing(String kind, String table,
            String column) throws Exception {
        int id = seed(kind, "ZF0834");

        Response response = whileHeld("SELECT id FROM " + table + " WHERE id = ? FOR NO KEY UPDATE", id,
            () -> deactivate(adminToken(), kind, id, Map.of("reason", "Vendida")).extract().response());

        assertConflict(response);
        assertEquals("ZF0834|true|null|null|null", rowOf(table, id));
        assertEquals(List.of(), trailOf(column, id));
    }

    /** La repeticion tambien toma la fila: lee si esta activa con la fila tomada. */
    @Test
    void deactivate_again_onARowThatAnotherOperationHolds_returns409Flt007() throws Exception {
        int id = fixtures.seedTractor("ZF0835", false);

        Response response = whileHeld("SELECT id FROM public.tractors WHERE id = ? FOR NO KEY UPDATE", id,
            () -> deactivate(adminToken(), "TRACTOR", id, Map.of("reason", "Vendida")).extract().response());

        assertConflict(response);
    }

    /** Lo que retiene una asignacion o un retiro que se esta guardando con la unidad. */
    @Test
    void deactivate_whileAnAssignmentHoldsTheUnit_enters() throws Exception {
        int id = fixtures.seedTrailer("ZF0836", "CAMACUNA", null, null);

        Response response = whileHeld("SELECT id FROM public.trailers WHERE id = ? FOR KEY SHARE", id,
            () -> deactivate(adminToken(), "TRAILER", id, Map.of("reason", "Vendida")).extract().response());

        assertEquals(200, response.statusCode());
        assertEquals("ZF0836|false|Vendida|" + fixtures.adminId() + "|" + fixtures.adminId(),
            rowOf("public.trailers", id));
    }

    /** Al escribir, la baja espera la fila de quien firma: si otra operacion la retiene, no es un 500. */
    @Test
    void deactivate_whileTheSignerRowIsHeld_returns409Flt007_andWritesNothing() throws Exception {
        int id = fixtures.seedTractor("ZF0840", null, null, null, null);
        Writer writer = testWriters.writer("general_manager", "F840");

        Response response = whileHeld("SELECT id FROM public.users WHERE id = ? FOR UPDATE", writer.userId(),
            () -> deactivate(writer.token(), "TRACTOR", id, Map.of("reason", "Vendida")).extract().response());

        assertConflict(response);
        assertEquals("ZF0840|true|null|null|null", rowOf("public.tractors", id));
        assertEquals(List.of(), trailOf("tractor_id", id));
    }

    /**
     * La baja no escribe la placa: no espera a quien la tiene tomada. El alta de esa placa en otra tabla
     * si espera, y prueba que la placa estaba tomada.
     */
    @Test
    void deactivate_doesNotGoThroughThePlateCheck() throws Exception {
        int id = fixtures.seedTractor("ZF0837", null, null, null, null);
        Response[] responses = new Response[2];

        whileHeld("SELECT pg_advisory_xact_lock(hashtextextended('public.fleet_plate:' || ?, 0))", "ZF0837",
            () -> {
                responses[0] = deactivate(adminToken(), "TRACTOR", id, Map.of("reason", "Vendida")).extract()
                    .response();
                responses[1] = given().header("Authorization", "Bearer " + adminToken())
                    .contentType("application/json").body(Map.of("kind", "ESCORT", "plate", "ZF0837"))
                    .when().post("/fleet-units").then().extract().response();
                return responses[0];
            });

        assertEquals(200, responses[0].statusCode());
        assertConflict(responses[1]);
    }

    // ---------- cabeceras -----------------------------------------------------------------------

    @Test
    void deactivate_isNotStored() {
        int id = fixtures.seedTractor("ZF0838", null, null, null, null);

        deactivate(adminToken(), "TRACTOR", id, Map.of("reason", "Vendida")).statusCode(200)
            .header("Cache-Control", "no-store").header("Vary", "Authorization");
    }

    @Test
    void deactivate_anError_isNotMarkedAsNotStored() {
        int id = fixtures.seedTractor("ZF0839", null, null, null, null);

        Response response = deactivate(adminToken(), "TRACTOR", id, Map.of("reason", "ab")).extract().response();

        assertEquals(400, response.statusCode());
        assertNotSent(response, "Cache-Control", "Vary");
    }

    // ---------- fixtures ---------------------------------------------------------------------

    private interface HeldCall {
        Response call();
    }

    private record Trip(long id, String code) {}

    /**
     * Corre el pedido mientras otra conexion sostiene la sentencia sin confirmar. Si el pedido no respetara el
     * tope, el motor corta al titular a los cinco segundos y el caso falla por la respuesta, sin colgarse.
     */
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

    private ValidatableResponse deactivate(String token, String kind, int id, Map<String, Object> request) {
        return given().header("Authorization", "Bearer " + token).contentType("application/json").body(request)
            .when().post("/fleet-units/" + kind + "/" + id + "/deactivate").then();
    }

    private int seed(String kind, String plate) {
        return switch (kind) {
            case "TRACTOR" -> fixtures.seedTractor(plate, null, null, null, null);
            case "TRAILER" -> fixtures.seedTrailer(plate, "PLATAFORMA", null, null);
            default -> fixtures.seedEscortVehicle(plate, null, null, null, null);
        };
    }

    private Trip createTrip() {
        String payload = """
            {"clientId":%d,"tripScope":"PROVINCIA","tentativeDate":"%s","origin":"Piura",
             "destination":"Lima","cargoTypeId":%d,"weightKg":1000,"price":100,"currencyId":%d}"""
            .formatted(hermeticFixtures.seedClient(), LocalDate.now(DateUtils.LIMA).plusDays(5),
                hermeticFixtures.seedCargoType(), hermeticFixtures.currencyId("PEN"));
        JsonPath created = given().header("Authorization", "Bearer " + adminToken()).contentType("application/json")
            .body(payload).when().post("/services").then().statusCode(201).extract().jsonPath();
        return new Trip(created.getLong("id"), created.getString("code"));
    }

    private static void assertConflict(Response response) {
        assertEquals(409, response.statusCode());
        assertEquals(List.of("FLT-007", "La unidad está siendo modificada por otra operación"),
            List.of(response.jsonPath().getString("code"), response.jsonPath().getString("detail")));
    }

    private String rowOf(String table, int id) {
        return QuarkusTransaction.requiringNew().call(() -> (String) entityManager.createNativeQuery(
                "SELECT plate || '|' || is_active || '|' || coalesce(deactivation_reason, 'null') || '|' "
                    + "|| coalesce(deactivated_by::text, 'null') || '|' || coalesce(updated_by::text, 'null') "
                    + "FROM " + table + " WHERE id = ?1")
            .setParameter(1, id).getSingleResult());
    }

    private OffsetDateTime databaseClock() {
        return QuarkusTransaction.requiringNew().call(() -> DateUtils.toOffsetDateTime(
            entityManager.createNativeQuery("SELECT clock_timestamp()").getSingleResult()));
    }

    private OffsetDateTime deactivatedAtOf(String table, int id) {
        return QuarkusTransaction.requiringNew().call(() -> DateUtils.toOffsetDateTime(entityManager
            .createNativeQuery("SELECT deactivated_at FROM " + table + " WHERE id = ?1").setParameter(1, id)
            .getSingleResult()));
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
