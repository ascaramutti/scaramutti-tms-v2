package com.scaramutti.tms.fleet;

import com.scaramutti.tms.shared.util.DateUtils;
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

/** PUT /fleet-units/{kind}/{id}/documents/{documentId}. Hermetico: las placas son del rango de prueba. */
@QuarkusTest
class FleetUnitDocumentCorrectResourceTest {

    private static final String OUT_OF_RANGE =
        "La fecha de vencimiento tiene que estar entre el 01/01/2000 y el 31/12/2100";
    private static final LocalDate LOADED = LocalDate.of(2090, 10, 12);

    @Inject WarehouseTestData fixtures;
    @Inject TestWriters testWriters;
    @Inject EntityManager entityManager;
    @Inject DataSource dataSource;

    @AfterEach
    void cleanupFixtures() {
        QuarkusTransaction.requiringNew().run(() -> {
            fixtures.deleteWarehouseTestData();
            fixtures.deleteTestFleet();
        });
        fixtures.deleteTestWorkerDependents();
        QuarkusTransaction.requiringNew().run(() -> fixtures.deleteTestWorkers());
    }

    // ---------- corregir ---------------------------------------------------------------------

    /** Quien corrige no es quien registro, y la unidad queda entera como estaba. */
    @ParameterizedTest
    @CsvSource({"TRACTOR, public.tractors, tractor_id, 1", "TRAILER, public.trailers, trailer_id, 0",
        "ESCORT, public.escort_vehicles, escort_vehicle_id, 1"})
    void correct_changesTheDateOfTheSameDocument_signsIt_andLeavesItsRowInTheTrail(String kind, String table,
            String column, int entry) {
        int id = seed(kind, "ZF2101");
        long document = seedDocument(column, id, "TECHNICAL_INSPECTION", LOADED);
        String unit = wholeRowOf(table, id);
        String registration = registrationOf(document);
        Writer writer = testWriters.writer("operations_manager", "F301");
        assertEquals("2090-10-12|-|-", correctionOf(document));
        OffsetDateTime before = databaseClock();

        JsonPath documents = correct(writer.token(), kind, id, document, "2090-12-10").statusCode(200)
            .body("unit.kind", equalTo(kind)).body("unit.id", equalTo(id)).body("unit.plate", equalTo("ZF2101"))
            .extract().jsonPath();
        OffsetDateTime after = databaseClock();

        String current = "documents[" + entry + "].current.";
        assertEquals("TECHNICAL_INSPECTION|VALID|" + document + "|2090-12-10|" + fixtures.adminId() + "|"
                + writer.userId() + "|[]",
            documents.getString("documents[" + entry + "].type") + "|"
                + documents.getString("documents[" + entry + "].status") + "|" + documents.getLong(current + "id") + "|"
                + documents.getString(current + "expiresOn") + "|" + documents.getInt(current + "registeredBy.id") + "|"
                + documents.getInt(current + "correctedBy.id") + "|"
                + documents.getList("documents[" + entry + "].history"));
        OffsetDateTime correctedAt = OffsetDateTime.parse(documents.getString(current + "correctedAt"));
        assertTrue(!correctedAt.isBefore(before) && !correctedAt.isAfter(after), correctedAt.toString());
        assertEquals("2090-12-10|" + writer.userId() + "|" + correctedAt.toInstant(), correctionOf(document));
        assertEquals(registration, registrationOf(document));
        assertEquals(1, documentsIn(column, id));
        assertEquals(List.of("DOCUMENT_CORRECTED|TECHNICAL_INSPECTION|Certificado de revisión técnica|2090-10-12"
            + "|2090-12-10|-|" + writer.userId()), trailOf(column, id));
        assertEquals(unit, wholeRowOf(table, id));
    }

    @ParameterizedTest
    @CsvSource({"SOAT, SOAT", "CIRCULATION_CARD, Tarjeta de circulación", "TINTED_WINDOWS_PERMIT, Permiso de lunas"})
    void correct_theTrailNamesTheDocument(String type, String label) {
        int id = fixtures.seedEscortVehicle("ZF2102");
        long document = seedDocument("escort_vehicle_id", id, type, LOADED);

        correct(adminToken(), "ESCORT", id, document, "2090-12-10").statusCode(200);

        assertEquals(List.of("DOCUMENT_CORRECTED|" + type + "|" + label + "|2090-10-12|2090-12-10|-|"
            + fixtures.adminId()), trailOf("escort_vehicle_id", id));
    }

    @Test
    void correct_answersWithWhatTheListReadsAfterwards() {
        int id = fixtures.seedTractor("ZF2103");
        seedDocument("tractor_id", id, "SOAT", LOADED.minusYears(1));
        long document = seedDocument("tractor_id", id, "SOAT", LOADED);

        JsonPath corrected = correct(adminToken(), "TRACTOR", id, document, "2020-01-31").statusCode(200)
            .body("documents[0].status", equalTo("EXPIRED")).extract().jsonPath();
        JsonPath listed = given().header("Authorization", "Bearer " + adminToken())
            .when().get("/fleet-units/TRACTOR/" + id + "/documents").then().statusCode(200).extract().jsonPath();

        assumeTrue(corrected.getString("asOf").equals(listed.getString("asOf")), "paso la medianoche de Lima");
        assertEquals(listed.getMap(""), corrected.getMap(""));
    }

    @Test
    void correct_twice_keepsTheLastSignature_andOneTrailRowPerCorrection() {
        int id = fixtures.seedTractor("ZF2104");
        long document = seedDocument("tractor_id", id, "SOAT", LOADED);
        Writer second = testWriters.writer("finance_manager", "F304");

        correct(adminToken(), "TRACTOR", id, document, "2090-12-10").statusCode(200);
        OffsetDateTime between = databaseClock();
        String correctedAt = correct(second.token(), "TRACTOR", id, document, "2091-12-10").statusCode(200)
            .body("documents[0].current.correctedBy.id", equalTo(second.userId()))
            .extract().jsonPath().getString("documents[0].current.correctedAt");

        assertTrue(!OffsetDateTime.parse(correctedAt).isBefore(between), correctedAt);
        assertEquals(List.of("DOCUMENT_CORRECTED|SOAT|SOAT|2090-10-12|2090-12-10|-|" + fixtures.adminId(),
            "DOCUMENT_CORRECTED|SOAT|SOAT|2090-12-10|2091-12-10|-|" + second.userId()), trailOf("tractor_id", id));
    }

    /** Con la firma de otro: si la misma fecha contara como correccion, quedaria la de quien pide ahora. */
    @Test
    void correct_withTheSameDate_returns200_andWritesNothing() {
        int id = fixtures.seedTractor("ZF2105");
        long untouched = seedDocument("tractor_id", id, "SOAT", LOADED);
        long corrected = seedDocument("tractor_id", id, "CIRCULATION_CARD", LOADED);
        correct(adminToken(), "TRACTOR", id, corrected, "2090-12-10").statusCode(200);
        String signature = correctionOf(corrected);
        Writer writer = testWriters.writer("general_manager", "F305");

        correct(writer.token(), "TRACTOR", id, untouched, "2090-10-12").statusCode(200)
            .body("documents[0].current.correctedAt", nullValue())
            .body("documents[0].current.correctedBy", nullValue());
        correct(writer.token(), "TRACTOR", id, corrected, "2090-12-10").statusCode(200)
            .body("documents[2].current.correctedBy.id", equalTo(fixtures.adminId()));

        assertEquals("2090-10-12|-|-", correctionOf(untouched));
        assertEquals(signature, correctionOf(corrected));
        assertEquals(1, trailOf("tractor_id", id).size());
    }

    @Test
    void correct_ignoresEverythingButTheDate() {
        int id = fixtures.seedTractor("ZF2107");
        long document = seedDocument("tractor_id", id, "SOAT", LOADED);
        String registration = registrationOf(document);
        Writer writer = testWriters.writer("general_manager", "F307");
        OffsetDateTime before = databaseClock();

        String correctedAt = put(writer.token(), pathOf("TRACTOR", id, document), Map.of("expiresOn", "2090-12-10",
            "type", "CIRCULATION_CARD", "id", 1, "registeredBy", writer.userId(), "registeredAt",
            "2020-01-01T00:00:00Z", "correctedBy", fixtures.adminId(), "correctedAt", "2020-01-01T00:00:00Z"))
            .statusCode(200).extract().jsonPath().getString("documents[0].current.correctedAt");

        OffsetDateTime moment = OffsetDateTime.parse(correctedAt);
        assertTrue(!moment.isBefore(before), correctedAt);
        assertEquals("2090-12-10|" + writer.userId() + "|" + moment.toInstant(), correctionOf(document));
        assertEquals(registration, registrationOf(document));
    }

    // ---------- solo el vigente ----------------------------------------------------------------

    /** Con la fecha que ya tiene tambien: que no haya nada que cambiar no lo vuelve corregible. */
    @ParameterizedTest
    @CsvSource({"TRACTOR, 2090-12-10", "TRAILER, 2090-12-10", "ESCORT, 2090-12-10", "TRACTOR, 2090-10-12"})
    void correct_aDocumentOfTheHistory_returns409Flt009_andWritesNothing(String kind, String expiresOn) {
        int id = seed(kind, "ZF2108");
        String column = columnOf(kind);
        long previous = seedDocument(column, id, "TECHNICAL_INSPECTION", LOADED);
        long current = seedDocument(column, id, "TECHNICAL_INSPECTION", LOADED.minusYears(1));

        correct(adminToken(), kind, id, previous, expiresOn).statusCode(409).body("code", equalTo("FLT-009"))
            .body("title", equalTo("Conflict")).body("detail", equalTo("Solo se puede corregir el documento vigente"));

        assertEquals("2090-10-12|-|-", correctionOf(previous));
        assertEquals("2089-10-12|-|-", correctionOf(current));
        assertEquals(List.of(), trailOf(column, id));
    }

    @Test
    void correct_theOldestOfThree_returns409Flt009_andWritesNothing() {
        int id = fixtures.seedTractor("ZF2130");
        long oldest = seedDocument("tractor_id", id, "SOAT", LOADED.minusYears(2));
        long middle = seedDocument("tractor_id", id, "SOAT", LOADED.minusYears(1));
        long current = seedDocument("tractor_id", id, "SOAT", LOADED);

        correct(adminToken(), "TRACTOR", id, oldest, "2090-12-10").statusCode(409).body("code", equalTo("FLT-009"));

        assertEquals("2088-10-12|-|-", correctionOf(oldest));
        assertEquals("2089-10-12|-|-", correctionOf(middle));
        assertEquals("2090-10-12|-|-", correctionOf(current));
        assertEquals(List.of(), trailOf("tractor_id", id));
    }

    @Test
    void correct_theCurrentOne_isNotSupersededByANewerOneOfAnotherTypeOrUnit() {
        int id = fixtures.seedTractor("ZF2109");
        int other = fixtures.seedTractor("ZF2110");
        long previous = seedDocument("tractor_id", id, "SOAT", LOADED.minusYears(1));
        long document = seedDocument("tractor_id", id, "SOAT", LOADED);
        seedDocument("tractor_id", id, "CIRCULATION_CARD", LOADED);
        seedDocument("tractor_id", other, "SOAT", LOADED);

        correct(adminToken(), "TRACTOR", id, document, "2090-12-10").statusCode(200)
            .body("documents[0].current.id", equalTo((int) document))
            .body("documents[0].history.id", equalTo(List.of((int) previous)));

        assertEquals("2089-10-12|-|-", correctionOf(previous));
    }

    // ---------- la unidad de baja ----------------------------------------------------------------

    /** Con otra fecha, con la que ya tiene y sobre uno del historial: la unidad se mira antes que el documento. */
    @ParameterizedTest
    @CsvSource({"TRACTOR, public.tractors", "TRAILER, public.trailers", "ESCORT, public.escort_vehicles"})
    void correct_onADeactivatedUnit_returns409Flt010_andWritesNothing(String kind, String table) {
        int id = seedDeactivated(kind, "ZF2106");
        String column = columnOf(kind);
        long previous = seedDocument(column, id, "TECHNICAL_INSPECTION", LOADED.minusYears(1));
        long current = seedDocument(column, id, "TECHNICAL_INSPECTION", LOADED);
        String unit = wholeRowOf(table, id);

        correct(adminToken(), kind, id, current, "2090-12-10").statusCode(409)
            .body("code", equalTo("FLT-010")).body("title", equalTo("Conflict")).body("detail",
                equalTo("La unidad está de baja: no se pueden registrar ni corregir sus documentos"));
        correct(adminToken(), kind, id, current, "2090-10-12").statusCode(409).body("code", equalTo("FLT-010"));
        correct(adminToken(), kind, id, previous, "2090-12-10").statusCode(409).body("code", equalTo("FLT-010"));

        assertEquals("2090-10-12|-|-", correctionOf(current));
        assertEquals("2089-10-12|-|-", correctionOf(previous));
        assertEquals(2, documentsIn(column, id));
        assertEquals(List.of(), trailOf(column, id));
        assertEquals(unit, wholeRowOf(table, id));
    }

    @Test
    void correct_onAUnitThatIsDeactivatedAndThenReactivated_isRejected_andThenEnters() {
        int id = fixtures.seedTractor("ZF2131");
        long document = seedDocument("tractor_id", id, "SOAT", LOADED);
        changeState(id, "deactivate", Map.of("reason", "Prueba"));
        correct(adminToken(), "TRACTOR", id, document, "2090-12-10").statusCode(409).body("code", equalTo("FLT-010"));

        changeState(id, "reactivate", Map.of());

        correct(adminToken(), "TRACTOR", id, document, "2090-12-10").statusCode(200)
            .body("isActive", equalTo(true)).body("documents[0].current.expiresOn", equalTo("2090-12-10"));
    }

    /** Despues del documento que no existe y de quien ya no escribe. */
    @Test
    void correct_onADeactivatedUnit_answersInItsPlace() {
        int id = fixtures.seedTrailer("ZF2132", false);
        long document = seedDocument("trailer_id", id, "CIRCULATION_CARD", LOADED);
        Writer writer = testWriters.writer("general_manager", "F332");
        testWriters.disable(writer, "trabajador");

        correct(adminToken(), "TRAILER", id, document, "1999-12-31").statusCode(400).body("code", equalTo("COM-001"));
        correct(adminToken(), "TRAILER", id, Long.MAX_VALUE, "2090-12-10").statusCode(404)
            .body("code", equalTo("FLT-008"));
        correct(writer.token(), "TRAILER", id, document, "2090-12-10").statusCode(403)
            .body("code", equalTo("COM-003"));
    }

    // ---------- el documento y la unidad que no existen --------------------------------------------

    @Test
    void correct_aDocumentThatIsNotOfTheUnit_returns404Flt008_andWritesNothing() {
        int id = fixtures.seedTractor("ZF2111");
        int sameKind = fixtures.seedTractor("ZF2112");
        int otherKind = fixtures.seedTrailer("ZF2113");
        long ofTheSameKind = seedDocument("tractor_id", sameKind, "TECHNICAL_INSPECTION", LOADED);
        long ofAnotherKind = seedDocument("trailer_id", otherKind, "TECHNICAL_INSPECTION", LOADED);
        long own = seedDocument("tractor_id", id, "TECHNICAL_INSPECTION", LOADED);

        for (long document : new long[] {ofTheSameKind, ofAnotherKind, Long.MAX_VALUE, 0, -1}) {
            correct(adminToken(), "TRACTOR", id, document, "2090-12-10").statusCode(404)
                .body("code", equalTo("FLT-008")).body("title", equalTo("Not Found"))
                .body("detail", equalTo("Documento no encontrado"));
        }
        assertEquals("2090-10-12|-|-", correctionOf(ofTheSameKind));
        assertEquals("2090-10-12|-|-", correctionOf(ofAnotherKind));
        assertEquals("2090-10-12|-|-", correctionOf(own));
    }

    @ParameterizedTest
    @CsvSource({"TRACTOR, 2147483647", "TRAILER, 0", "ESCORT, -1"})
    void correct_onAUnitThatDoesNotExist_returns404Flt001_beforeTheDocument(String kind, int id) {
        correct(adminToken(), kind, id, Long.MAX_VALUE, "2090-12-10").statusCode(404)
            .body("code", equalTo("FLT-001")).body("detail", equalTo("Unidad no encontrada"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"CARRETA/1/documents/1", "tractor/1/documents/1", "TRACTOR/abc/documents/1",
        "TRACTOR/2147483648/documents/1", "TRACTOR/1/documents/abc", "TRACTOR/1/documents/9223372036854775808"})
    void correct_aMalformedPath_returns404WithoutBody_beforeTheValidation(String path) {
        putText("/fleet-units/" + path, "{}").statusCode(404).body(equalTo(""));
        putText("/fleet-units/" + path, "").statusCode(404).body(equalTo(""));
    }

    // ---------- la fecha y el cuerpo ---------------------------------------------------------

    @ParameterizedTest
    @ValueSource(strings = {"2000-01-01", "2100-12-31"})
    void correct_theEdgesOfTheRange_enter(String expiresOn) {
        int id = fixtures.seedTractor("ZF2114");
        long document = seedDocument("tractor_id", id, "SOAT", LOADED);

        correct(adminToken(), "TRACTOR", id, document, expiresOn).statusCode(200)
            .body("documents[0].current.expiresOn", equalTo(expiresOn));
    }

    @ParameterizedTest
    @ValueSource(strings = {"1999-12-31", "2101-01-01"})
    void correct_aDateOutsideTheRange_returns400Com001_beforeTheUnit_andWritesNothing(String expiresOn) {
        int id = fixtures.seedTractor("ZF2115");
        long document = seedDocument("tractor_id", id, "SOAT", LOADED);

        correct(adminToken(), "TRACTOR", id, document, expiresOn).statusCode(400)
            .body("code", equalTo("COM-001")).body("detail", equalTo(OUT_OF_RANGE));
        correct(adminToken(), "TRACTOR", Integer.MAX_VALUE, document, expiresOn).statusCode(400)
            .body("code", equalTo("COM-001"));
        assertEquals("2090-10-12|-|-", correctionOf(document));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "null", "{}", "{\"expiresOn\":null}", "{\"expiresOn\":\"\"}"})
    void correct_withoutBodyOrDate_returns400Com001_andWritesNothing(String requestBody) {
        int id = fixtures.seedTractor("ZF2116");
        long document = seedDocument("tractor_id", id, "SOAT", LOADED);

        putText(pathOf("TRACTOR", id, document), requestBody).statusCode(400).body("code", equalTo("COM-001"));
        assertEquals("2090-10-12|-|-", correctionOf(document));
    }

    @ParameterizedTest
    @ValueSource(strings = {"2026-02-30", "30/11/2027"})
    void correct_anUnreadableDate_returns400WithoutProblem_evenOnAMalformedPath(String expiresOn) {
        int id = fixtures.seedTractor("ZF2117");
        long document = seedDocument("tractor_id", id, "SOAT", LOADED);
        String requestBody = "{\"expiresOn\":\"" + expiresOn + "\"}";

        putText(pathOf("TRACTOR", id, document), requestBody).statusCode(400).body("code", nullValue());
        putText("/fleet-units/CARRETA/1/documents/1", requestBody).statusCode(400).body("code", nullValue());
        assertEquals("2090-10-12|-|-", correctionOf(document));
    }

    // ---------- quien escribe -----------------------------------------------------------------

    @ParameterizedTest
    @CsvSource({"admin, F314", "general_manager, F315", "operations_manager, F316", "finance_manager, F317"})
    void correct_eachOfTheFourRoles_returns200(String role, String suffix) {
        int id = fixtures.seedTractor("ZF2118");
        long document = seedDocument("tractor_id", id, "SOAT", LOADED);
        Writer writer = testWriters.writer(role, suffix);

        correct(writer.token(), "TRACTOR", id, document, "2090-12-10").statusCode(200)
            .body("documents[0].current.correctedBy.id", equalTo(writer.userId()));
    }

    @ParameterizedTest
    @CsvSource({"warehouse_keeper, F318", "dispatcher, F319", "sales, F320"})
    void correct_aRoleThatDoesNotMaintainTheFleet_returns403Com003_beforeEverythingElse_andWritesNothing(String role,
            String suffix) {
        int id = fixtures.seedTractor("ZF2119");
        long previous = seedDocument("tractor_id", id, "SOAT", LOADED);
        long document = seedDocument("tractor_id", id, "SOAT", LOADED);
        String token = testWriters.writer(role, suffix).token();

        correct(token, "TRACTOR", id, document, "2090-12-10").statusCode(403).body("code", equalTo("COM-003"));
        correct(token, "TRACTOR", id, document, "1999-12-31").statusCode(403).body("code", equalTo("COM-003"));
        correct(token, "TRACTOR", id, previous, "2090-12-10").statusCode(403).body("code", equalTo("COM-003"));
        correct(token, "TRACTOR", Integer.MAX_VALUE, 1, "2090-12-10").statusCode(403).body("code", equalTo("COM-003"));
        given().header("Authorization", "Bearer " + token).contentType("application/json").body("{}")
            .when().put("/fleet-units/CARRETA/1/documents/abc").then().statusCode(403).body("code", equalTo("COM-003"));
        assertEquals("2090-10-12|-|-", correctionOf(document));
        assertEquals(List.of(), trailOf("tractor_id", id));
    }

    @ParameterizedTest
    @ValueSource(strings = {"driver", "escort", "assistant", "operator"})
    void correct_aRoleThatDoesNotSeeTheFleet_returns403Com003(String role) {
        correct(fabricateTokenForUser(fixtures.adminId(), "ztestfleet" + role, role), "TRACTOR", Integer.MAX_VALUE, 1,
            "2090-12-10").statusCode(403).body("code", equalTo("COM-003"));
    }

    @Test
    void correct_withoutToken_returns401_andWritesNothing() {
        int id = fixtures.seedTractor("ZF2120");
        long document = seedDocument("tractor_id", id, "SOAT", LOADED);

        given().contentType("application/json").body(Map.of("expiresOn", "2090-12-10"))
            .when().put(pathOf("TRACTOR", id, document)).then().statusCode(401);
        assertEquals("2090-10-12|-|-", correctionOf(document));
    }

    /** Despues del documento que no existe y antes del que ya no es el vigente. */
    @ParameterizedTest
    @CsvSource({"trabajador, F322", "cuenta, F323", "cargo, F324"})
    void correct_aWriterNoLongerEnabled_returns403Com003_inItsPlace_andWritesNothing(String what, String suffix) {
        int id = fixtures.seedTractor("ZF2121");
        long previous = seedDocument("tractor_id", id, "SOAT", LOADED);
        long document = seedDocument("tractor_id", id, "SOAT", LOADED);
        Writer writer = testWriters.writer("general_manager", suffix);
        testWriters.disable(writer, what);

        correct(writer.token(), "TRACTOR", id, document, "2090-12-10").statusCode(403).body("code", equalTo("COM-003"));
        correct(writer.token(), "TRACTOR", id, previous, "2090-12-10").statusCode(403).body("code", equalTo("COM-003"));
        correct(writer.token(), "TRACTOR", id, Long.MAX_VALUE, "2090-12-10").statusCode(404)
            .body("code", equalTo("FLT-008"));
        assertEquals("2090-10-12|-|-", correctionOf(document));
        assertEquals(List.of(), trailOf("tractor_id", id));
    }

    // ---------- lo que retiene la unidad --------------------------------------------------------

    /** Sin hilos: otra operacion tiene la fila y no termina dentro del tope, en los tres tipos. */
    @ParameterizedTest
    @CsvSource({"TRACTOR, public.tractors", "TRAILER, public.trailers", "ESCORT, public.escort_vehicles"})
    void correct_onARowThatAnotherOperationHolds_returns409Flt007_andWritesNothing(String kind, String table)
            throws SQLException {
        int id = seed(kind, "ZF2125");
        long document = seedDocument(columnOf(kind), id, "TECHNICAL_INSPECTION", LOADED);

        Response response = whileHeld("SELECT id FROM " + table + " WHERE id = ? FOR NO KEY UPDATE", id,
            () -> correct(adminToken(), kind, id, document, "2090-12-10").extract().response());

        assertConflict(response);
        assertEquals("2090-10-12|-|-", correctionOf(document));
        assertEquals(List.of(), trailOf(columnOf(kind), id));
    }

    /** Lo que retiene un viaje o un retiro que se esta guardando con la unidad. */
    @Test
    void correct_whileAnAssignmentHoldsTheUnit_enters() throws SQLException {
        int id = fixtures.seedTrailer("ZF2126");
        long document = seedDocument("trailer_id", id, "CIRCULATION_CARD", LOADED);

        Response response = whileHeld("SELECT id FROM public.trailers WHERE id = ? FOR KEY SHARE", id,
            () -> correct(adminToken(), "TRAILER", id, document, "2090-12-10").extract().response());

        assertEquals(200, response.statusCode());
    }

    @Test
    void correct_whileTheSignerRowIsHeld_returns409Flt007_andWritesNothing() throws SQLException {
        int id = fixtures.seedTractor("ZF2127");
        long document = seedDocument("tractor_id", id, "SOAT", LOADED);
        Writer writer = testWriters.writer("general_manager", "F327");

        Response response = whileHeld("SELECT id FROM public.users WHERE id = ? FOR UPDATE", writer.userId(),
            () -> correct(writer.token(), "TRACTOR", id, document, "2090-12-10").extract().response());

        assertConflict(response);
        assertEquals("2090-10-12|-|-", correctionOf(document));
        assertEquals(List.of(), trailOf("tractor_id", id));
    }

    /** El rastro se inserta antes de que el documento espere: si no se guarda uno, no queda el otro. */
    @Test
    void correct_whileTheDocumentIsHeld_returns409Flt007_andLeavesNoTrail() throws SQLException {
        int id = fixtures.seedTractor("ZF2129");
        long document = seedDocument("tractor_id", id, "SOAT", LOADED);

        Response response = whileHeld("SELECT id FROM public.fleet_documents WHERE id = ? FOR UPDATE", document,
            () -> correct(adminToken(), "TRACTOR", id, document, "2090-12-10").extract().response());

        assertConflict(response);
        assertEquals("2090-10-12|-|-", correctionOf(document));
        assertEquals(List.of(), trailOf("tractor_id", id));
    }

    // ---------- cabeceras -----------------------------------------------------------------------

    @Test
    void correct_isNotStored_andAnErrorIsNotMarked() {
        int id = fixtures.seedTractor("ZF2128");
        long document = seedDocument("tractor_id", id, "SOAT", LOADED);

        Response corrected = correct(adminToken(), "TRACTOR", id, document, "2090-12-10").extract().response();
        Response rejected = correct(adminToken(), "TRACTOR", id, Long.MAX_VALUE, "2090-12-10").extract().response();

        assertEquals("200|404", corrected.statusCode() + "|" + rejected.statusCode());
        ResponseHeaders.assertSentOnce(corrected, "Cache-Control", "no-store");
        ResponseHeaders.assertSentOnce(corrected, "Vary", "Authorization");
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

    private static String pathOf(String kind, int id, long documentId) {
        return "/fleet-units/" + kind + "/" + id + "/documents/" + documentId;
    }

    private static ValidatableResponse correct(String token, String kind, int id, long documentId, String expiresOn) {
        return put(token, pathOf(kind, id, documentId), Map.of("expiresOn", expiresOn));
    }

    private static ValidatableResponse put(String token, String path, Map<String, Object> request) {
        return given().header("Authorization", "Bearer " + token).contentType("application/json").body(request)
            .when().put(path).then();
    }

    private static ValidatableResponse putText(String path, String requestBody) {
        return given().header("Authorization", "Bearer " + adminToken()).contentType("application/json")
            .body(requestBody).when().put(path).then();
    }

    private long seedDocument(String column, int unitId, String type, LocalDate expiresOn) {
        return fixtures.seedFleetDocument(column, unitId, type, expiresOn, fixtures.adminId());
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

    private static void assertConflict(Response response) {
        assertEquals(409, response.statusCode());
        assertEquals(List.of("FLT-007", "La unidad está siendo modificada por otra operación"),
            List.of(response.jsonPath().getString("code"), response.jsonPath().getString("detail")));
    }

    /** El vencimiento, quien lo corrigio y cuando, el momento como lo escribe {@code Instant}. */
    private String correctionOf(long documentId) {
        return QuarkusTransaction.requiringNew().call(() -> {
            Object[] row = (Object[]) entityManager.createNativeQuery(
                    "SELECT expires_on::text, corrected_by, corrected_at FROM public.fleet_documents WHERE id = ?1")
                .setParameter(1, documentId).getSingleResult();
            return row[0] + "|" + (row[1] == null ? "-" : row[1]) + "|"
                + (row[2] == null ? "-" : DateUtils.toOffsetDateTime(row[2]).toInstant());
        });
    }

    /** La fila entera menos lo que una correccion puede cambiar. */
    private String registrationOf(long documentId) {
        return QuarkusTransaction.requiringNew().call(() -> (String) entityManager.createNativeQuery(
                "SELECT (to_jsonb(document) - 'expires_on' - 'corrected_by' - 'corrected_at')::text "
                    + "FROM public.fleet_documents document WHERE id = ?1")
            .setParameter(1, documentId).getSingleResult());
    }

    private int documentsIn(String column, int id) {
        return QuarkusTransaction.requiringNew().call(() -> ((Number) entityManager.createNativeQuery(
                "SELECT count(*) FROM public.fleet_documents WHERE " + column + " = ?1")
            .setParameter(1, id).getSingleResult()).intValue());
    }

    @SuppressWarnings("unchecked")
    private List<String> trailOf(String column, int id) {
        return QuarkusTransaction.requiringNew().call(() -> entityManager.createNativeQuery(
                "SELECT change_type || '|' || field_name || '|' || field_label || '|' || old_value || '|' || new_value "
                    + "|| '|' || coalesce(reason, '-') || '|' || changed_by FROM public.fleet_unit_audit_logs WHERE "
                    + column + " = ?1 ORDER BY id")
            .setParameter(1, id).getResultList());
    }

    private String wholeRowOf(String table, int id) {
        return QuarkusTransaction.requiringNew().call(() -> (String) entityManager.createNativeQuery(
                "SELECT to_jsonb(unit)::text FROM " + table + " unit WHERE id = ?1")
            .setParameter(1, id).getSingleResult());
    }

    private OffsetDateTime databaseClock() {
        return QuarkusTransaction.requiringNew().call(() -> DateUtils.toOffsetDateTime(
            entityManager.createNativeQuery("SELECT clock_timestamp()").getSingleResult()));
    }
}
