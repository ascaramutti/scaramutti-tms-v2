package com.scaramutti.tms.fleet;

import com.scaramutti.tms.shared.util.DateUtils;
import com.scaramutti.tms.support.HermeticTestData;
import com.scaramutti.tms.support.OperationsTestData;
import com.scaramutti.tms.support.ResponseHeaders;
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
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** POST /fleet-units/{kind}/{id}/documents. Hermetico: las placas son del rango de prueba. */
@QuarkusTest
class FleetUnitDocumentRegisterResourceTest {

    private static final String OUT_OF_RANGE =
        "La fecha de vencimiento tiene que estar entre el 01/01/2000 y el 31/12/2100";
    private static final String INACTIVE_UNIT =
        "La unidad está de baja: no se pueden registrar ni corregir sus documentos";
    private static final String NOT_APPLICABLE = "Ese documento no corresponde a este tipo de unidad";

    @Inject WarehouseTestData fixtures;
    @Inject OperationsTestData operationsFixtures;
    @Inject HermeticTestData hermeticFixtures;
    @Inject TestWriters testWriters;
    @Inject EntityManager entityManager;
    @Inject DataSource dataSource;

    @AfterEach
    void cleanupFixtures() {
        operationsFixtures.deleteTestServices();
        QuarkusTransaction.requiringNew().run(() -> {
            operationsFixtures.deleteTestDrivers();
            fixtures.deleteWarehouseTestData();
            fixtures.deleteTestFleet();
        });
        fixtures.deleteTestWorkerDependents();
        QuarkusTransaction.requiringNew().run(() -> fixtures.deleteTestWorkers());
        hermeticFixtures.cleanup();
    }

    // ---------- registrar y renovar ----------------------------------------------------------

    @ParameterizedTest
    @CsvSource({"TRACTOR, tractor_id, 1", "TRAILER, trailer_id, 0", "ESCORT, escort_vehicle_id, 1"})
    void register_writesTheDocumentOfItsUnit_withWhoAndWhen_andReturnsTheDocumentsOfTheUnit(String kind,
            String column, int entry) {
        int id = seed(kind, "ZF2001");
        Writer writer = testWriters.writer("operations_manager", "F201");
        OffsetDateTime before = databaseClock();

        JsonPath documents = register(writer.token(), kind, id, "TECHNICAL_INSPECTION", "2091-05-20").statusCode(201)
            .body("unit.kind", equalTo(kind)).body("unit.id", equalTo(id)).body("unit.plate", equalTo("ZF2001"))
            .extract().jsonPath();
        OffsetDateTime after = databaseClock();

        String document = "documents[" + entry + "].";
        assertEquals("TECHNICAL_INSPECTION|VALID|2091-05-20|" + writer.userId() + "|null|null|[]",
            documents.getString(document + "type") + "|" + documents.getString(document + "status") + "|"
                + documents.getString(document + "current.expiresOn") + "|"
                + documents.getInt(document + "current.registeredBy.id") + "|"
                + documents.get(document + "current.correctedBy") + "|"
                + documents.get(document + "current.correctedAt") + "|" + documents.getList(document + "history"));
        assertEquals(List.of(column + "|TECHNICAL_INSPECTION|2091-05-20|" + writer.userId() + "|-|-"),
            documentsOf(column, id));
        OffsetDateTime registeredAt = registeredAtOf(documents.getLong(document + "current.id"));
        assertTrue(!registeredAt.isBefore(before) && !registeredAt.isAfter(after), registeredAt.toString());
        assertEquals(registeredAt.toInstant(),
            OffsetDateTime.parse(documents.getString(document + "current.registeredAt")).toInstant());
    }

    @Test
    void register_answersWithWhatTheListReadsAfterwards() {
        int id = fixtures.seedEscortVehicle("ZF2002");
        register(adminToken(), "ESCORT", id, "SOAT", "2090-01-01").statusCode(201);

        JsonPath registered = register(adminToken(), "ESCORT", id, "SOAT", "2091-01-01").statusCode(201)
            .extract().jsonPath();
        JsonPath listed = given().header("Authorization", "Bearer " + adminToken())
            .when().get(pathOf("ESCORT", id)).then().statusCode(200).extract().jsonPath();

        assumeTrue(registered.getString("asOf").equals(listed.getString("asOf")), "paso la medianoche de Lima");
        assertEquals(listed.getMap(""), registered.getMap(""));
    }

    /** La segunda vence antes que la primera: el vigente es el ultimo registrado, no el que vence mas tarde. */
    @Test
    void register_again_leavesTheNewOneAsCurrent_andThePreviousOneInTheHistory_withoutTouchingIt() {
        int id = fixtures.seedTractor("ZF2003");
        Writer first = testWriters.writer("finance_manager", "F203");
        long card = register(first.token(), "TRACTOR", id, "CIRCULATION_CARD", "2093-03-03").statusCode(201)
            .extract().jsonPath().getLong("documents[2].current.id");
        long previous = register(first.token(), "TRACTOR", id, "SOAT", "2092-08-01").statusCode(201)
            .extract().jsonPath().getLong("documents[0].current.id");
        OffsetDateTime previousRegisteredAt = registeredAtOf(previous);

        JsonPath documents = register(adminToken(), "TRACTOR", id, "SOAT", "2090-02-01").statusCode(201)
            .extract().jsonPath();

        long current = documents.getLong("documents[0].current.id");
        assertTrue(current > previous, current + " no es mayor que " + previous);
        assertEquals("2090-02-01|" + List.of(previous) + "|" + card + "|" + List.of(),
            documents.getString("documents[0].current.expiresOn") + "|"
                + documents.getList("documents[0].history.id", Long.class) + "|"
                + documents.getLong("documents[2].current.id") + "|" + documents.getList("documents[2].history"));
        assertEquals(List.of("tractor_id|CIRCULATION_CARD|2093-03-03|" + first.userId() + "|-|-",
            "tractor_id|SOAT|2092-08-01|" + first.userId() + "|-|-",
            "tractor_id|SOAT|2090-02-01|" + fixtures.adminId() + "|-|-"), documentsOf("tractor_id", id));
        assertEquals(previousRegisteredAt, registeredAtOf(previous));
    }

    @Test
    void register_againWithTheSameDate_isARenewalToo() {
        int id = fixtures.seedTractor("ZF2013");
        long previous = register(adminToken(), "TRACTOR", id, "SOAT", "2091-01-01").statusCode(201)
            .extract().jsonPath().getLong("documents[0].current.id");

        JsonPath documents = register(adminToken(), "TRACTOR", id, "SOAT", "2091-01-01").statusCode(201)
            .extract().jsonPath();

        assertTrue(documents.getLong("documents[0].current.id") > previous);
        assertEquals(List.of(previous), documents.getList("documents[0].history.id", Long.class));
        assertEquals(2, documentsOf("tractor_id", id).size());
    }

    @Test
    void register_aPastDate_returns201_andStaysExpired() {
        int id = fixtures.seedTrailer("ZF2004");
        LocalDate yesterday = LocalDate.now(DateUtils.LIMA).minusDays(1);

        JsonPath documents = register(adminToken(), "TRAILER", id, "CIRCULATION_CARD", yesterday.toString())
            .statusCode(201).extract().jsonPath();

        assumeTrue(yesterday.plusDays(1).toString().equals(documents.getString("asOf")), "paso la medianoche de Lima");
        assertEquals("EXPIRED|-1", documents.getString("documents[1].status") + "|"
            + documents.getInt("documents[1].daysUntilExpiry"));
    }

    @ParameterizedTest
    @CsvSource({"TRACTOR, public.tractors, tractor_id", "TRAILER, public.trailers, trailer_id",
        "ESCORT, public.escort_vehicles, escort_vehicle_id"})
    void register_leavesNoRowInTheTrailOfTheUnit_andDoesNotTouchTheUnit(String kind, String table, String column) {
        int id = seed(kind, "ZF2006");
        String unit = wholeRowOf(table, id);

        register(adminToken(), kind, id, "TECHNICAL_INSPECTION", "2091-01-01").statusCode(201);

        assertEquals(0, countOf("SELECT count(*) FROM public.fleet_unit_audit_logs WHERE " + column + " = ?1", id));
        assertEquals(unit, wholeRowOf(table, id));
    }

    @Test
    void register_ignoresTheSignatureTheMomentAndTheCorrectionOfTheBody() {
        int id = fixtures.seedTractor("ZF2007");
        Writer writer = testWriters.writer("general_manager", "F207");
        Map<String, Object> request = new HashMap<>(Map.of("type", "SOAT", "expiresOn", "2091-01-01"));
        request.put("id", 1);
        request.put("registeredBy", fixtures.adminId());
        request.put("registeredAt", "2020-01-01T00:00:00Z");
        request.put("correctedBy", fixtures.adminId());
        request.put("correctedAt", "2020-01-01T00:00:00Z");
        OffsetDateTime before = databaseClock();

        long document = post(writer.token(), "TRACTOR", id, request).statusCode(201).extract().jsonPath()
            .getLong("documents[0].current.id");

        assertEquals(List.of("tractor_id|SOAT|2091-01-01|" + writer.userId() + "|-|-"), documentsOf("tractor_id", id));
        assertTrue(document > 1 && !registeredAtOf(document).isBefore(before));
    }

    // ---------- lo que le corresponde a cada tipo de unidad -----------------------------------

    @ParameterizedTest
    @CsvSource({
        "TRACTOR, SOAT, 201", "TRACTOR, TECHNICAL_INSPECTION, 201", "TRACTOR, CIRCULATION_CARD, 201",
        "TRACTOR, TINTED_WINDOWS_PERMIT, 400",
        "TRAILER, SOAT, 400", "TRAILER, TECHNICAL_INSPECTION, 201", "TRAILER, CIRCULATION_CARD, 201",
        "TRAILER, TINTED_WINDOWS_PERMIT, 400",
        "ESCORT, SOAT, 201", "ESCORT, TECHNICAL_INSPECTION, 201", "ESCORT, CIRCULATION_CARD, 201",
        "ESCORT, TINTED_WINDOWS_PERMIT, 201",
    })
    void register_aTypeThatDoesNotApplyToTheKind_returns400Flt006_andTheRestEnter(String kind, String type,
            int status) {
        int id = seed(kind, "ZF2008");

        ValidatableResponse response = register(adminToken(), kind, id, type, "2091-01-01").statusCode(status);

        if (status == 400) {
            response.body("code", equalTo("FLT-006")).body("title", equalTo("Bad Request"))
                .body("detail", equalTo(NOT_APPLICABLE));
        }
        assertEquals(status == 400 ? 0 : 1, documentsOf(columnOf(kind), id).size());
    }

    // ---------- la fecha y el cuerpo ---------------------------------------------------------

    @ParameterizedTest
    @ValueSource(strings = {"2000-01-01", "2100-12-31"})
    void register_theEdgesOfTheRange_enter(String expiresOn) {
        int id = fixtures.seedTractor("ZF2009");

        register(adminToken(), "TRACTOR", id, "SOAT", expiresOn).statusCode(201)
            .body("documents[0].current.expiresOn", equalTo(expiresOn));
    }

    @ParameterizedTest
    @ValueSource(strings = {"1999-12-31", "2101-01-01"})
    void register_aDateOutsideTheRange_returns400Com001_andWritesNothing(String expiresOn) {
        int id = fixtures.seedTractor("ZF2010");

        register(adminToken(), "TRACTOR", id, "SOAT", expiresOn).statusCode(400)
            .body("code", equalTo("COM-001")).body("detail", equalTo(OUT_OF_RANGE));
        assertEquals(List.of(), documentsOf("tractor_id", id));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "null", "{}", "{\"type\":\"SOAT\"}", "{\"type\":\"SOAT\",\"expiresOn\":null}",
        "{\"type\":\"SOAT\",\"expiresOn\":\"\"}", "{\"expiresOn\":\"2091-01-01\"}",
        "{\"type\":null,\"expiresOn\":\"2091-01-01\"}"})
    void register_withoutBodyTypeOrDate_returns400Com001_andWritesNothing(String requestBody) {
        int id = fixtures.seedTractor("ZF2011");

        postText(pathOf("TRACTOR", id), requestBody).statusCode(400).body("code", equalTo("COM-001"));
        assertEquals(List.of(), documentsOf("tractor_id", id));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"type\":\"SOAT\",\"expiresOn\":\"2026-02-30\"}",
        "{\"type\":\"SOAT\",\"expiresOn\":\"30/11/2027\"}", "{\"type\":\"SEGURO\",\"expiresOn\":\"2091-01-01\"}"})
    void register_anUnreadableDateOrType_returns400WithoutProblem_evenOnAMalformedPath(String requestBody) {
        int id = fixtures.seedTractor("ZF2012");

        postText(pathOf("TRACTOR", id), requestBody).statusCode(400).body("code", nullValue());
        postText("/fleet-units/CARRETA/1/documents", requestBody).statusCode(400).body("code", nullValue());
        assertEquals(List.of(), documentsOf("tractor_id", id));
    }

    // ---------- la unidad de baja ----------------------------------------------------------------

    /** Registrar el primero y renovar el que ya tiene. */
    @ParameterizedTest
    @CsvSource({"TRACTOR, public.tractors", "TRAILER, public.trailers", "ESCORT, public.escort_vehicles"})
    void register_onADeactivatedUnit_returns409Flt010_andWritesNothing(String kind, String table) {
        int id = seedDeactivated(kind, "ZF2005");
        String column = columnOf(kind);
        fixtures.seedFleetDocument(column, id, "TECHNICAL_INSPECTION", LocalDate.of(2090, 7, 7), fixtures.adminId());
        List<String> documents = documentsOf(column, id);
        String unit = wholeRowOf(table, id);

        for (String type : List.of("CIRCULATION_CARD", "TECHNICAL_INSPECTION")) {
            register(adminToken(), kind, id, type, "2091-07-07").statusCode(409)
                .body("code", equalTo("FLT-010")).body("title", equalTo("Conflict"))
                .body("detail", equalTo(INACTIVE_UNIT));
        }

        assertEquals(documents, documentsOf(column, id));
        assertEquals(unit, wholeRowOf(table, id));
        assertEquals(0, countOf("SELECT count(*) FROM public.fleet_unit_audit_logs WHERE " + column + " = ?1", id));
    }

    @Test
    void register_onAUnitThatIsDeactivatedAndThenReactivated_isRejected_andThenEnters() {
        int id = fixtures.seedTractor("ZF2032");
        changeState(id, "deactivate", Map.of("reason", "Prueba"));
        register(adminToken(), "TRACTOR", id, "SOAT", "2091-07-07").statusCode(409).body("code", equalTo("FLT-010"));

        changeState(id, "reactivate", Map.of());

        register(adminToken(), "TRACTOR", id, "SOAT", "2091-07-07").statusCode(201)
            .body("isActive", equalTo(true)).body("documents[0].current.expiresOn", equalTo("2091-07-07"));
    }

    /** Despues de lo que no le corresponde a la unidad y de quien ya no escribe. */
    @Test
    void register_aDeactivatedUnit_answersInItsPlace() {
        int id = fixtures.seedTrailer("ZF2033", false);
        Writer writer = testWriters.writer("general_manager", "F233");
        testWriters.disable(writer, "trabajador");

        register(adminToken(), "TRAILER", id, "CIRCULATION_CARD", "1999-12-31").statusCode(400)
            .body("code", equalTo("COM-001"));
        register(adminToken(), "TRAILER", id, "SOAT", "2091-01-01").statusCode(400).body("code", equalTo("FLT-006"));
        register(writer.token(), "TRAILER", id, "CIRCULATION_CARD", "2091-01-01").statusCode(403)
            .body("code", equalTo("COM-003"));
    }

    // ---------- la unidad que no existe y el orden ---------------------------------------------

    @ParameterizedTest
    @CsvSource({"TRACTOR, 2147483647", "TRAILER, 0", "ESCORT, -1"})
    void register_onAUnitThatDoesNotExist_returns404Flt001(String kind, int id) {
        register(adminToken(), kind, id, "TECHNICAL_INSPECTION", "2091-01-01").statusCode(404)
            .body("code", equalTo("FLT-001")).body("detail", equalTo("Unidad no encontrada"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"CARRETA/1", "tractor/1", "TRACTOR/abc", "TRACTOR/2147483648"})
    void register_aMalformedPath_returns404WithoutBody_beforeTheValidation(String path) {
        postText("/fleet-units/" + path + "/documents", "{}").statusCode(404).body(equalTo(""));
        postText("/fleet-units/" + path + "/documents", "").statusCode(404).body(equalTo(""));
    }

    @Test
    void register_theDateOutsideTheRange_answersBeforeATypeThatDoesNotApply() {
        register(adminToken(), "TRAILER", Integer.MAX_VALUE, "SOAT", "1999-12-31").statusCode(400)
            .body("code", equalTo("COM-001"));
    }

    @Test
    void register_aTypeThatDoesNotApply_answersBeforeAUnitThatDoesNotExist() {
        register(adminToken(), "TRAILER", Integer.MAX_VALUE, "SOAT", "2091-01-01").statusCode(400)
            .body("code", equalTo("FLT-006"));
    }

    @Test
    void register_aUnitThatDoesNotExist_answersBeforeAWriterNoLongerEnabled() {
        Writer writer = testWriters.writer("general_manager", "F213");
        testWriters.disable(writer, "trabajador");

        register(writer.token(), "TRACTOR", Integer.MAX_VALUE, "SOAT", "2091-01-01").statusCode(404)
            .body("code", equalTo("FLT-001"));
    }

    // ---------- quien escribe -----------------------------------------------------------------

    @ParameterizedTest
    @CsvSource({"admin, F214", "general_manager, F215", "operations_manager, F216", "finance_manager, F217"})
    void register_eachOfTheFourRoles_returns201(String role, String suffix) {
        int id = fixtures.seedTractor("ZF2014");
        Writer writer = testWriters.writer(role, suffix);

        register(writer.token(), "TRACTOR", id, "SOAT", "2091-01-01").statusCode(201)
            .body("documents[0].current.registeredBy.id", equalTo(writer.userId()));
    }

    @ParameterizedTest
    @CsvSource({"warehouse_keeper, F218", "dispatcher, F219", "sales, F220"})
    void register_aRoleThatDoesNotMaintainTheFleet_returns403Com003_beforeEverythingElse_andWritesNothing(String role,
            String suffix) {
        int id = fixtures.seedTrailer("ZF2018");
        String token = testWriters.writer(role, suffix).token();

        register(token, "TRAILER", id, "CIRCULATION_CARD", "2091-01-01").statusCode(403)
            .body("code", equalTo("COM-003"));
        register(token, "TRAILER", id, "SOAT", "1999-12-31").statusCode(403).body("code", equalTo("COM-003"));
        register(token, "TRAILER", Integer.MAX_VALUE, "CIRCULATION_CARD", "2091-01-01").statusCode(403)
            .body("code", equalTo("COM-003"));
        given().header("Authorization", "Bearer " + token).contentType("application/json").body("{}")
            .when().post("/fleet-units/CARRETA/1/documents").then().statusCode(403).body("code", equalTo("COM-003"));
        assertEquals(List.of(), documentsOf("trailer_id", id));
    }

    @ParameterizedTest
    @ValueSource(strings = {"driver", "escort", "assistant", "operator"})
    void register_aRoleThatDoesNotSeeTheFleet_returns403Com003(String role) {
        register(fabricateTokenForUser(fixtures.adminId(), "ztestfleet" + role, role), "TRACTOR", Integer.MAX_VALUE,
            "SOAT", "2091-01-01").statusCode(403).body("code", equalTo("COM-003"));
    }

    @Test
    void register_withoutToken_returns401_andWritesNothing() {
        int id = fixtures.seedTractor("ZF2021");

        given().contentType("application/json").body(Map.of("type", "SOAT", "expiresOn", "2091-01-01"))
            .when().post(pathOf("TRACTOR", id)).then().statusCode(401);
        assertEquals(List.of(), documentsOf("tractor_id", id));
    }

    @ParameterizedTest
    @CsvSource({"trabajador, F222", "cuenta, F223", "cargo, F224"})
    void register_aWriterNoLongerEnabled_returns403Com003_andWritesNothing(String what, String suffix) {
        int id = fixtures.seedTractor("ZF2022");
        Writer writer = testWriters.writer("general_manager", suffix);
        testWriters.disable(writer, what);

        register(writer.token(), "TRACTOR", id, "SOAT", "2091-01-01").statusCode(403)
            .body("code", equalTo("COM-003"));
        assertEquals(List.of(), documentsOf("tractor_id", id));
    }

    // ---------- lo que retiene la unidad --------------------------------------------------------

    /** Sin hilos: otra operacion tiene la fila y no termina dentro del tope, en los tres tipos. */
    @ParameterizedTest
    @CsvSource({"TRACTOR, public.tractors", "TRAILER, public.trailers", "ESCORT, public.escort_vehicles"})
    void register_onARowThatAnotherOperationHolds_returns409Flt007_andWritesNothing(String kind, String table)
            throws SQLException {
        int id = seed(kind, "ZF2025");

        Response response = whileHeld("SELECT id FROM " + table + " WHERE id = ? FOR NO KEY UPDATE", id,
            () -> register(adminToken(), kind, id, "TECHNICAL_INSPECTION", "2091-01-01").extract().response());

        assertConflict(response);
        assertEquals(List.of(), documentsOf(columnOf(kind), id));
    }

    /** Lo que retiene un viaje o un retiro que se esta guardando con la unidad. */
    @Test
    void register_whileAnAssignmentHoldsTheUnit_enters() throws SQLException {
        int id = fixtures.seedTrailer("ZF2026");

        Response response = whileHeld("SELECT id FROM public.trailers WHERE id = ? FOR KEY SHARE", id,
            () -> register(adminToken(), "TRAILER", id, "CIRCULATION_CARD", "2091-01-01").extract().response());

        assertEquals(201, response.statusCode());
    }

    @Test
    void register_whileTheSignerRowIsHeld_returns409Flt007_andWritesNothing() throws SQLException {
        int id = fixtures.seedTractor("ZF2027");
        Writer writer = testWriters.writer("general_manager", "F227");

        Response response = whileHeld("SELECT id FROM public.users WHERE id = ? FOR UPDATE", writer.userId(),
            () -> register(writer.token(), "TRACTOR", id, "SOAT", "2091-01-01").extract().response());

        assertConflict(response);
        assertEquals(List.of(), documentsOf("tractor_id", id));
    }

    // ---------- un documento vencido no frena la operacion ----------------------------------------

    @Test
    void aUnitWithAnExpiredDocument_isAssignedToATrip_asBefore() {
        int tractor = fixtures.seedTractor("ZF2028");
        int trailer = fixtures.seedTrailer("ZF2029");
        register(adminToken(), "TRACTOR", tractor, "SOAT", "2020-01-01").statusCode(201)
            .body("documents[0].status", equalTo("EXPIRED"));
        register(adminToken(), "TRAILER", trailer, "TECHNICAL_INSPECTION", "2020-01-01").statusCode(201)
            .body("documents[0].status", equalTo("EXPIRED"));

        given().header("Authorization", "Bearer " + adminToken()).contentType("application/json")
            .body(Map.of("driverId", operationsFixtures.seedDriver("ZTEST Luis", "Rojas"), "tractorId", tractor,
                "trailerId", trailer))
            .when().post("/services/" + createTrip() + "/assignment").then().statusCode(200)
            .body("status", equalTo("PENDING_START")).body("tractor.id", equalTo(tractor))
            .body("trailer.id", equalTo(trailer));
    }

    @Test
    void aUnitWithAnExpiredDocument_receivesAWithdrawal_asBefore() {
        int tractor = fixtures.seedTractor("ZF2030");
        register(adminToken(), "TRACTOR", tractor, "SOAT", "2020-01-01").statusCode(201)
            .body("documents[0].status", equalTo("EXPIRED"));
        int product = fixtures.seedProduct("ZTEST_WD Documento vencido");
        fixtures.seedOpeningBalance(product, "10", adminToken());

        given().header("Authorization", "Bearer " + adminToken()).contentType("application/json")
            .body(Map.of("productId", product, "quantity", 2, "receivedByWorkerId", fixtures.seedWorker("ZTESTF230"),
                "tractorId", tractor))
            .when().post("/warehouse/withdrawals").then().statusCode(201)
            .body("fleetUnit.kind", equalTo("TRACTOR")).body("fleetUnit.id", equalTo(tractor));
    }

    // ---------- cabeceras -----------------------------------------------------------------------

    @Test
    void register_isNotStored_andAnErrorIsNotMarked() {
        int id = fixtures.seedTractor("ZF2031");

        Response created = register(adminToken(), "TRACTOR", id, "SOAT", "2091-01-01").extract().response();
        Response rejected = register(adminToken(), "TRACTOR", id, "TINTED_WINDOWS_PERMIT", "2091-01-01").extract()
            .response();

        assertEquals("201|400", created.statusCode() + "|" + rejected.statusCode());
        ResponseHeaders.assertSentOnce(created, "Cache-Control", "no-store");
        ResponseHeaders.assertSentOnce(created, "Vary", "Authorization");
        assertNotSent(rejected, "Cache-Control", "Vary");
    }

    // ---------- fixtures ---------------------------------------------------------------------

    private interface HeldCall {
        Response call();
    }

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

    private static String pathOf(String kind, int id) {
        return "/fleet-units/" + kind + "/" + id + "/documents";
    }

    private static ValidatableResponse register(String token, String kind, int id, String type, String expiresOn) {
        return post(token, kind, id, Map.of("type", type, "expiresOn", expiresOn));
    }

    private static ValidatableResponse post(String token, String kind, int id, Map<String, Object> request) {
        return given().header("Authorization", "Bearer " + token).contentType("application/json").body(request)
            .when().post(pathOf(kind, id)).then();
    }

    private static ValidatableResponse postText(String path, String requestBody) {
        return given().header("Authorization", "Bearer " + adminToken()).contentType("application/json")
            .body(requestBody).when().post(path).then();
    }

    private int seed(String kind, String plate) {
        return switch (kind) {
            case "TRACTOR" -> fixtures.seedTractor(plate);
            case "TRAILER" -> fixtures.seedTrailer(plate);
            default -> fixtures.seedEscortVehicle(plate);
        };
    }

    private int seedDeactivated(String kind, String plate) {
        return switch (kind) {
            case "TRACTOR" -> fixtures.seedTractor(plate, false);
            case "TRAILER" -> fixtures.seedTrailer(plate, false);
            default -> fixtures.seedEscortVehicle(plate, false);
        };
    }

    private static void changeState(int tractorId, String action, Map<String, Object> request) {
        given().header("Authorization", "Bearer " + adminToken()).contentType("application/json").body(request)
            .when().post("/fleet-units/TRACTOR/" + tractorId + "/" + action).then().statusCode(200);
    }

    private static String columnOf(String kind) {
        return switch (kind) {
            case "TRACTOR" -> "tractor_id";
            case "TRAILER" -> "trailer_id";
            default -> "escort_vehicle_id";
        };
    }

    private long createTrip() {
        String payload = """
            {"clientId":%d,"tripScope":"PROVINCIA","tentativeDate":"%s","origin":"Piura",
             "destination":"Lima","cargoTypeId":%d,"weightKg":1000,"price":100,"currencyId":%d}"""
            .formatted(hermeticFixtures.seedClient(), LocalDate.now(DateUtils.LIMA).plusDays(5),
                hermeticFixtures.seedCargoType(), hermeticFixtures.currencyId("PEN"));
        return given().header("Authorization", "Bearer " + adminToken()).contentType("application/json")
            .body(payload).when().post("/services").then().statusCode(201).extract().jsonPath().getLong("id");
    }

    private static void assertConflict(Response response) {
        assertEquals(409, response.statusCode());
        assertEquals(List.of("FLT-007", "La unidad está siendo modificada por otra operación"),
            List.of(response.jsonPath().getString("code"), response.jsonPath().getString("detail")));
    }

    /** Las tres columnas de la unidad se leen: la que tiene valor va al principio de cada fila. */
    @SuppressWarnings("unchecked")
    private List<String> documentsOf(String column, int id) {
        return QuarkusTransaction.requiringNew().call(() -> entityManager.createNativeQuery(
                "SELECT concat_ws('+', CASE WHEN tractor_id IS NOT NULL THEN 'tractor_id' END, "
                    + "CASE WHEN trailer_id IS NOT NULL THEN 'trailer_id' END, "
                    + "CASE WHEN escort_vehicle_id IS NOT NULL THEN 'escort_vehicle_id' END) || '|' || doc_type "
                    + "|| '|' || expires_on || '|' || registered_by || '|' || coalesce(corrected_by::text, '-') "
                    + "|| '|' || coalesce(corrected_at::text, '-') FROM public.fleet_documents WHERE " + column
                    + " = ?1 ORDER BY id")
            .setParameter(1, id).getResultList());
    }

    private String wholeRowOf(String table, int id) {
        return QuarkusTransaction.requiringNew().call(() -> (String) entityManager.createNativeQuery(
                "SELECT to_jsonb(unit)::text FROM " + table + " unit WHERE id = ?1")
            .setParameter(1, id).getSingleResult());
    }

    private int countOf(String sql, int id) {
        return QuarkusTransaction.requiringNew().call(() -> ((Number) entityManager.createNativeQuery(sql)
            .setParameter(1, id).getSingleResult()).intValue());
    }

    private OffsetDateTime databaseClock() {
        return QuarkusTransaction.requiringNew().call(() -> DateUtils.toOffsetDateTime(
            entityManager.createNativeQuery("SELECT clock_timestamp()").getSingleResult()));
    }

    private OffsetDateTime registeredAtOf(long documentId) {
        return QuarkusTransaction.requiringNew().call(() -> DateUtils.toOffsetDateTime(entityManager
            .createNativeQuery("SELECT registered_at FROM public.fleet_documents WHERE id = ?1")
            .setParameter(1, documentId).getSingleResult()));
    }
}
