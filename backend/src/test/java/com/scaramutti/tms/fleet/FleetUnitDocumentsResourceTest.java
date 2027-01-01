package com.scaramutti.tms.fleet;

import com.scaramutti.tms.shared.util.DateUtils;
import com.scaramutti.tms.support.ResponseHeaders;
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

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.scaramutti.tms.support.TestAuth.adminToken;
import static com.scaramutti.tms.support.TestAuth.fabricateAccessToken;
import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasItem;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * GET /fleet-units/{kind}/{id}/documents. Hermetico: los documentos cuelgan de unidades de placa de prueba y
 * se borran con ellas, antes que las cuentas de prueba que los firman.
 */
@QuarkusTest
class FleetUnitDocumentsResourceTest {

    @Inject WarehouseTestData fixtures;
    @Inject EntityManager entityManager;

    @AfterEach
    void cleanupFixtures() {
        QuarkusTransaction.requiringNew().run(() -> fixtures.deleteTestFleet());
        fixtures.deleteTestWorkerDependents();
        QuarkusTransaction.requiringNew().run(() -> fixtures.deleteTestWorkers());
    }

    // ---------- que documentos lleva cada tipo de unidad -------------------------

    @ParameterizedTest
    @CsvSource({
        "TRACTOR, ZF1901, SOAT:REQUIRED:UNREGISTERED|TECHNICAL_INSPECTION:REQUIRED:UNREGISTERED"
            + "|CIRCULATION_CARD:REQUIRED:UNREGISTERED",
        "TRAILER, ZF1902, TECHNICAL_INSPECTION:REQUIRED:UNREGISTERED|CIRCULATION_CARD:REQUIRED:UNREGISTERED",
        "ESCORT, ZF1903, SOAT:REQUIRED:UNREGISTERED|TECHNICAL_INSPECTION:REQUIRED:UNREGISTERED"
            + "|CIRCULATION_CARD:OPTIONAL:OPTIONAL_UNREGISTERED|TINTED_WINDOWS_PERMIT:OPTIONAL:OPTIONAL_UNREGISTERED",
    })
    void aUnitWithoutDocuments_listsOnlyTheTypesOfItsKind_inTheFixedOrder_eachOneUnregistered(String kind,
            String plate, String expected) {
        int unit = seedUnit(kind, plate);

        JsonPath response = get(adminToken(), kind, unit).statusCode(200).extract().jsonPath();

        assertEquals(expected, typeRequirementAndStatusOf(response));
        int types = expected.split("\\|").length;
        for (int entry = 0; entry < types; entry++) {
            assertNull(response.get("documents[" + entry + "].daysUntilExpiry"));
            assertNull(response.get("documents[" + entry + "].current"));
            assertEquals(List.of(), response.getList("documents[" + entry + "].history"));
        }
        assertEquals(kind + "|" + unit + "|" + plate + "|true", response.getString("unit.kind") + "|"
            + response.getInt("unit.id") + "|" + response.getString("unit.plate") + "|"
            + response.getBoolean("isActive"));
    }

    @ParameterizedTest
    @CsvSource({
        "TRACTOR, tractor_id, ZF1904, SOAT:REQUIRED|TECHNICAL_INSPECTION:REQUIRED|CIRCULATION_CARD:REQUIRED",
        "TRAILER, trailer_id, ZF1905, TECHNICAL_INSPECTION:REQUIRED|CIRCULATION_CARD:REQUIRED",
        "ESCORT, escort_vehicle_id, ZF1906, SOAT:REQUIRED|TECHNICAL_INSPECTION:REQUIRED|CIRCULATION_CARD:OPTIONAL"
            + "|TINTED_WINDOWS_PERMIT:OPTIONAL",
    })
    void aUnitWithEveryDocumentRegistered_keepsTheTypesTheOrderAndTheRequirement(String kind, String unitColumn,
            String plate, String expected) {
        int unit = seedUnit(kind, plate);
        List<String> types = List.of(expected.split("\\|")).stream().map(entry -> entry.split(":")[0]).toList();
        for (int last = types.size() - 1; last >= 0; last--) {
            fixtures.seedFleetDocument(unitColumn, unit, types.get(last), LocalDate.of(2091, 5, 20),
                fixtures.adminId());
        }

        JsonPath response = get(adminToken(), kind, unit).statusCode(200).extract().jsonPath();

        assertEquals(expected, String.join("|", response.getList("documents", Map.class).stream()
            .map(entry -> entry.get("type") + ":" + entry.get("requirement")).toList()));
        assertEquals(types.size(), response.getList("documents.current.id").stream().distinct().count());
    }

    // ---------- el vigente y el historial ------------------------------------------

    /** Ni el vencimiento ni la marca del registro siguen al id: solo el id dice cual es el vigente. */
    @Test
    void theCurrentDocument_isTheOneOfHighestIdOfItsType_andTheHistoryGoesDownById() {
        int tractor = fixtures.seedTractor("ZF1907");
        int admin = fixtures.adminId();
        long oldestSoat = fixtures.seedFleetDocument("tractor_id", tractor, "SOAT", LocalDate.of(2092, 8, 1), admin);
        long inspection = fixtures.seedFleetDocument("tractor_id", tractor, "TECHNICAL_INSPECTION",
            LocalDate.of(2091, 1, 15), admin);
        long middleSoat = fixtures.seedFleetDocument("tractor_id", tractor, "SOAT", LocalDate.of(2090, 2, 1), admin);
        long oldCard = fixtures.seedFleetDocument("tractor_id", tractor, "CIRCULATION_CARD",
            LocalDate.of(2093, 3, 3), admin);
        long currentSoat = fixtures.seedFleetDocument("tractor_id", tractor, "SOAT", LocalDate.of(2091, 6, 30), admin);
        long currentCard = fixtures.seedFleetDocument("tractor_id", tractor, "CIRCULATION_CARD",
            LocalDate.of(2090, 9, 9), admin);
        OffsetDateTime registered = OffsetDateTime.of(2026, 5, 1, 15, 0, 0, 0, ZoneOffset.UTC);
        forceRegisteredAt(oldestSoat, registered.plusDays(20));
        forceRegisteredAt(middleSoat, registered.plusDays(30));
        forceRegisteredAt(currentSoat, registered.plusDays(10));

        JsonPath response = get(adminToken(), "TRACTOR", tractor).statusCode(200).extract().jsonPath();

        assertEquals(List.of("SOAT", "TECHNICAL_INSPECTION", "CIRCULATION_CARD"), response.getList("documents.type"));
        assertEquals(currentSoat + "|2091-06-30|" + List.of(middleSoat, oldestSoat) + "|"
                + List.of("2090-02-01", "2092-08-01"),
            response.getLong("documents[0].current.id") + "|" + response.getString("documents[0].current.expiresOn")
                + "|" + response.getList("documents[0].history.id", Long.class) + "|"
                + response.getList("documents[0].history.expiresOn"));
        assertEquals(inspection + "|" + List.of(), response.getLong("documents[1].current.id") + "|"
            + response.getList("documents[1].history"));
        assertEquals(currentCard + "|2090-09-09|" + List.of(oldCard), response.getLong("documents[2].current.id") + "|"
            + response.getString("documents[2].current.expiresOn") + "|"
            + response.getList("documents[2].history.id", Long.class));
    }

    @Test
    void aUnit_showsOnlyItsOwnDocuments_notTheOnesOfAnotherUnitNorOfAnotherKindWithItsId() {
        int sharedId = seedOneUnitOfEachKindWithTheSameId("ZF1908", "ZF1909", "ZF1919");
        int otherTractor = fixtures.seedTractor("ZF1910");
        int admin = fixtures.adminId();
        long ofTheTractor = fixtures.seedFleetDocument("tractor_id", sharedId, "TECHNICAL_INSPECTION",
            LocalDate.of(2091, 1, 1), admin);
        long ofTheTrailer = fixtures.seedFleetDocument("trailer_id", sharedId, "TECHNICAL_INSPECTION",
            LocalDate.of(2092, 2, 2), admin);
        long cardOfTheTrailer = fixtures.seedFleetDocument("trailer_id", sharedId, "CIRCULATION_CARD",
            LocalDate.of(2093, 3, 3), admin);
        fixtures.seedFleetDocument("tractor_id", otherTractor, "SOAT", LocalDate.of(2094, 4, 4), admin);
        long soatOfTheEscort = fixtures.seedFleetDocument("escort_vehicle_id", sharedId, "SOAT",
            LocalDate.of(2095, 5, 5), admin);
        long permitOfTheEscort = fixtures.seedFleetDocument("escort_vehicle_id", sharedId, "TINTED_WINDOWS_PERMIT",
            LocalDate.of(2096, 6, 6), admin);

        JsonPath tractor = get(adminToken(), "TRACTOR", sharedId).statusCode(200).extract().jsonPath();
        JsonPath trailer = get(adminToken(), "TRAILER", sharedId).statusCode(200).extract().jsonPath();
        JsonPath escort = get(adminToken(), "ESCORT", sharedId).statusCode(200).extract().jsonPath();

        assertEquals("ZF1908|null|" + ofTheTractor + "|null", tractor.getString("unit.plate") + "|"
            + tractor.get("documents[0].current") + "|" + tractor.getLong("documents[1].current.id") + "|"
            + tractor.get("documents[2].current"));
        assertEquals(List.of(List.of(), List.of(), List.of()), tractor.getList("documents.history"));
        assertEquals("ZF1909|" + ofTheTrailer + "|" + cardOfTheTrailer, trailer.getString("unit.plate") + "|"
            + trailer.getLong("documents[0].current.id") + "|" + trailer.getLong("documents[1].current.id"));
        assertEquals(List.of(List.of(), List.of()), trailer.getList("documents.history"));
        assertEquals("ZF1919|" + soatOfTheEscort + "|null|null|" + permitOfTheEscort, escort.getString("unit.plate")
            + "|" + escort.getLong("documents[0].current.id") + "|" + escort.get("documents[1].current") + "|"
            + escort.get("documents[2].current") + "|" + escort.getLong("documents[3].current.id"));
        assertEquals(List.of(List.of(), List.of(), List.of(), List.of()), escort.getList("documents.history"));
    }

    // ---------- el estado y el dia ---------------------------------------------------

    @Test
    void asOf_isTodayInLima() {
        int tractor = fixtures.seedTractor("ZF1911");

        LocalDate before = LocalDate.now(DateUtils.LIMA);
        String asOf = get(adminToken(), "TRACTOR", tractor).statusCode(200).extract().path("asOf");
        LocalDate after = LocalDate.now(DateUtils.LIMA);

        assertTrue(List.of(before.toString(), after.toString()).contains(asOf), asOf + " no es " + before);
    }

    @Test
    void eachType_bringsTheStatusAndTheDaysLeftOfItsCurrentDocument_notOfItsHistory() {
        int escort = fixtures.seedEscortVehicle("ZF1912");
        int admin = fixtures.adminId();
        LocalDate today = LocalDate.now(DateUtils.LIMA);
        fixtures.seedFleetDocument("escort_vehicle_id", escort, "SOAT", today.minusDays(5), admin);
        fixtures.seedFleetDocument("escort_vehicle_id", escort, "SOAT", today.plusDays(31), admin);
        fixtures.seedFleetDocument("escort_vehicle_id", escort, "TECHNICAL_INSPECTION", today.plusDays(30), admin);
        fixtures.seedFleetDocument("escort_vehicle_id", escort, "CIRCULATION_CARD", today, admin);
        fixtures.seedFleetDocument("escort_vehicle_id", escort, "TINTED_WINDOWS_PERMIT", today.plusDays(40), admin);
        fixtures.seedFleetDocument("escort_vehicle_id", escort, "TINTED_WINDOWS_PERMIT", today.minusDays(1), admin);

        JsonPath response = get(adminToken(), "ESCORT", escort).statusCode(200).extract().jsonPath();

        assumeTrue(today.toString().equals(response.getString("asOf")), "la medianoche de Lima paso en el medio");
        assertEquals("VALID:31|EXPIRING:30|EXPIRING:0|EXPIRED:-1", String.join("|",
            response.getList("documents", Map.class).stream()
                .map(entry -> entry.get("status") + ":" + entry.get("daysUntilExpiry")).toList()));
    }

    @Test
    void aDeactivatedUnit_keepsShowingItsDocuments() {
        int trailer = fixtures.seedTrailer("ZF1913", false);
        long inspection = fixtures.seedFleetDocument("trailer_id", trailer, "TECHNICAL_INSPECTION",
            LocalDate.of(2091, 7, 7), fixtures.adminId());

        get(adminToken(), "TRAILER", trailer).statusCode(200)
            .body("isActive", equalTo(false))
            .body("unit.plate", equalTo("ZF1913"))
            .body("documents.type", equalTo(List.of("TECHNICAL_INSPECTION", "CIRCULATION_CARD")))
            .body("documents[0].current.id", equalTo((int) inspection))
            .body("documents[0].status", equalTo("VALID"))
            .body("documents[1].status", equalTo("UNREGISTERED"));
    }

    // ---------- quien registro y quien corrigio --------------------------------------

    @Test
    void eachDocument_bringsWhoRegisteredItAndWhen_andWhoCorrectedItOnlyIfSomeoneDid() {
        int tractor = fixtures.seedTractor("ZF1914");
        Author registrar = seedAuthor("ZTESTD01", "Rosa", "Chavez", "Lopez", "finance_manager", "ztestuserd01");
        Author corrector = seedAuthor("ZTESTD02", "Hugo", "Salas", null, "operations_manager", "ztestuserd02");
        OffsetDateTime oldRegisteredAt = OffsetDateTime.of(2026, 9, 1, 14, 5, 6, 0, ZoneOffset.UTC);
        OffsetDateTime registeredAt = OffsetDateTime.of(2026, 10, 2, 15, 6, 7, 0, ZoneOffset.UTC);
        OffsetDateTime correctedAt = OffsetDateTime.of(2026, 11, 3, 16, 7, 8, 0, ZoneOffset.UTC);
        long old = fixtures.seedFleetDocument("tractor_id", tractor, "SOAT", LocalDate.of(2090, 1, 1),
            corrector.userId());
        long current = fixtures.seedFleetDocument("tractor_id", tractor, "SOAT", LocalDate.of(2091, 1, 1),
            registrar.userId());
        forceSignatures(old, oldRegisteredAt, registrar.userId(), correctedAt.plusDays(1));
        forceSignatures(current, registeredAt, corrector.userId(), correctedAt);
        long untouched = fixtures.seedFleetDocument("tractor_id", tractor, "TECHNICAL_INSPECTION",
            LocalDate.of(2091, 2, 2), registrar.userId());

        JsonPath response = get(adminToken(), "TRACTOR", tractor).statusCode(200).extract().jsonPath();

        assertEquals(current, response.getLong("documents[0].current.id"));
        assertAuthor(registrar, "Rosa Chavez Lopez", response, "documents[0].current.registeredBy");
        assertAuthor(corrector, "Hugo Salas", response, "documents[0].current.correctedBy");
        assertEquals(registeredAt.toInstant() + "|" + correctedAt.toInstant(),
            instantOf(response, "documents[0].current.registeredAt") + "|"
                + instantOf(response, "documents[0].current.correctedAt"));
        assertAuthor(corrector, "Hugo Salas", response, "documents[0].history[0].registeredBy");
        assertAuthor(registrar, "Rosa Chavez Lopez", response, "documents[0].history[0].correctedBy");
        assertEquals(oldRegisteredAt.toInstant() + "|" + correctedAt.plusDays(1).toInstant(),
            instantOf(response, "documents[0].history[0].registeredAt") + "|"
                + instantOf(response, "documents[0].history[0].correctedAt"));
        assertEquals(untouched + "|null|null", response.getLong("documents[1].current.id") + "|"
            + response.get("documents[1].current.correctedBy") + "|"
            + response.get("documents[1].current.correctedAt"));
    }

    /** Tambien las claves que vienen nulas. */
    @Test
    void theResponseKeys_areTheOnesOfThePublishedContract_inItsThreeLevels() {
        int tractor = fixtures.seedTractor("ZF1915");
        fixtures.seedFleetDocument("tractor_id", tractor, "SOAT", LocalDate.of(2090, 1, 1), fixtures.adminId());
        fixtures.seedFleetDocument("tractor_id", tractor, "SOAT", LocalDate.of(2091, 1, 1), fixtures.adminId());

        JsonPath response = get(adminToken(), "TRACTOR", tractor).statusCode(200).extract().jsonPath();
        JsonPath published = given().basePath("/").when().get("/openapi?format=json").then().statusCode(200)
            .extract().jsonPath();

        assertEquals(Set.of("unit", "isActive", "asOf", "documents"), response.getMap("").keySet());
        assertEquals(Set.of("type", "requirement", "status", "daysUntilExpiry", "current", "history"),
            response.getMap("documents[1]").keySet());
        assertEquals(Set.of("id", "expiresOn", "registeredBy", "registeredAt", "correctedBy", "correctedAt"),
            response.getMap("documents[0].current").keySet());
        assertEquals(response.getMap("documents[0].current").keySet(),
            response.getMap("documents[0].history[0]").keySet());
        assertEquals(Set.of("kind", "id", "plate"), response.getMap("unit").keySet());
        assertEquals(Set.of("id", "username", "fullName", "position"),
            response.getMap("documents[0].current.registeredBy").keySet());
        String schemas = "components.schemas.";
        assertEquals(published.getMap(schemas + "FleetUnitDocumentsResponse.properties").keySet(),
            response.getMap("").keySet());
        assertEquals(published.getMap(schemas + "FleetUnitDocumentTypeStatus.properties").keySet(),
            response.getMap("documents[1]").keySet());
        assertEquals(published.getMap(schemas + "FleetDocumentResponse.properties").keySet(),
            response.getMap("documents[0].current").keySet());
    }

    // ---------- 404 --------------------------------------------------------------

    @ParameterizedTest
    @ValueSource(strings = {"TRACTOR", "TRAILER", "ESCORT"})
    void aUnitThatDoesNotExist_returns404Flt001(String kind) {
        get(adminToken(), kind, Integer.MAX_VALUE).statusCode(404)
            .body("code", equalTo("FLT-001"))
            .body("status", equalTo(404))
            .body("detail", equalTo("Unidad no encontrada"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"TRACTOR/0", "TRAILER/-1"})
    void anIdThatNoUnitCanHave_returns404Flt001(String path) {
        given().header("Authorization", "Bearer " + adminToken()).when().get("/fleet-units/" + path + "/documents")
            .then().statusCode(404).body("code", equalTo("FLT-001"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"INVALIDO/1", "tractor/1", "TRACTOR/abc", "TRACTOR/1.5", "TRACTOR/99999999999"})
    void aMalformedKindOrId_returns404WithoutBody(String path) {
        given().header("Authorization", "Bearer " + adminToken()).when().get("/fleet-units/" + path + "/documents")
            .then().statusCode(404).body(equalTo(""));
    }

    // ---------- cabeceras y cargos -----------------------------------------------

    @Test
    void theResponse_isNotStored_onGetAndHead() {
        int tractor = fixtures.seedTractor("ZF1916");
        String token = adminToken();
        for (Response response : List.of(
                given().header("Authorization", "Bearer " + token).when().get(pathOf("TRACTOR", tractor)),
                given().header("Authorization", "Bearer " + token).when().head(pathOf("TRACTOR", tractor)))) {
            response.then().statusCode(200);
            ResponseHeaders.assertSentOnce(response, "Cache-Control", "no-store");
            ResponseHeaders.assertSentOnce(response, "Vary", "Authorization");
        }
    }

    @Test
    void withoutToken_returns401() {
        given().when().get("/fleet-units/TRACTOR/1/documents").then().statusCode(401);
        given().when().get("/fleet-units/INVALIDO/1/documents").then().statusCode(401);
        given().when().head("/fleet-units/TRACTOR/1/documents").then().statusCode(401);
    }

    @ParameterizedTest
    @ValueSource(strings = {"driver", "escort", "assistant", "operator", "warehouse_keeper", "dispatcher", "sales"})
    void aRoleOutsideTheFour_returns403_beforeThe404(String role) {
        String token = fabricateAccessToken("ztestlector", role);
        given().header("Authorization", "Bearer " + token).when().get(pathOf("TRACTOR", Integer.MAX_VALUE))
            .then().statusCode(403).body("code", equalTo("COM-003"));
        given().header("Authorization", "Bearer " + token).when().get("/fleet-units/INVALIDO/abc/documents")
            .then().statusCode(403).body("code", equalTo("COM-003"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"warehouse_keeper", "dispatcher", "sales"})
    void aRoleThatReadsTheListButNotTheDocuments_returns403_onAUnitThatExists(String role) {
        int trailer = fixtures.seedTrailer("ZF1917");
        fixtures.seedFleetDocument("trailer_id", trailer, "CIRCULATION_CARD", LocalDate.of(2091, 1, 1),
            fixtures.adminId());
        String token = fabricateAccessToken("ztestlector", role);
        given().header("Authorization", "Bearer " + token).when().get(pathOf("TRAILER", trailer))
            .then().statusCode(403).body("code", equalTo("COM-003"));
        given().header("Authorization", "Bearer " + token).when().head(pathOf("TRAILER", trailer))
            .then().statusCode(403);
        given().header("Authorization", "Bearer " + token).queryParam("kind", "TRAILER").when().get("/fleet-units")
            .then().statusCode(200).body("id", hasItem(trailer));
    }

    @ParameterizedTest
    @ValueSource(strings = {"admin", "general_manager", "operations_manager", "finance_manager"})
    void eachOfTheFourRoles_returns200(String role) {
        int trailer = fixtures.seedTrailer("ZF1918");
        given().header("Authorization", "Bearer " + fabricateAccessToken("ztestlector", role))
            .when().get(pathOf("TRAILER", trailer)).then().statusCode(200).body("unit.id", equalTo(trailer))
            .body("documents.type", equalTo(List.of("TECHNICAL_INSPECTION", "CIRCULATION_CARD")));
    }

    // ---------- fixtures ---------------------------------------------------------

    private static String pathOf(String kind, int id) {
        return "/fleet-units/" + kind + "/" + id + "/documents";
    }

    private ValidatableResponse get(String token, String kind, int id) {
        return given().header("Authorization", "Bearer " + token).when().get(pathOf(kind, id)).then();
    }

    private int seedUnit(String kind, String plate) {
        return switch (kind) {
            case "TRACTOR" -> fixtures.seedTractor(plate);
            case "TRAILER" -> fixtures.seedTrailer(plate);
            default -> fixtures.seedEscortVehicle(plate);
        };
    }

    private static String typeRequirementAndStatusOf(JsonPath response) {
        return String.join("|", response.getList("documents", Map.class).stream()
            .map(entry -> entry.get("type") + ":" + entry.get("requirement") + ":" + entry.get("status")).toList());
    }

    private static java.time.Instant instantOf(JsonPath response, String field) {
        return OffsetDateTime.parse(response.getString(field)).toInstant();
    }

    /** Lejos de lo que van a dar las secuencias, para no pisar una unidad que se cree despues. */
    private int seedOneUnitOfEachKindWithTheSameId(String tractorPlate, String trailerPlate, String escortPlate) {
        int id = Integer.MAX_VALUE - 19;
        int status = fixtures.resourceStatusId();
        QuarkusTransaction.requiringNew().run(() -> {
            entityManager.createNativeQuery("INSERT INTO public.tractors (id, plate, status_id, is_active) "
                    + "VALUES (?1, ?2, ?3, true)")
                .setParameter(1, id).setParameter(2, tractorPlate).setParameter(3, status).executeUpdate();
            entityManager.createNativeQuery("INSERT INTO public.trailers (id, plate, family, status_id, is_active) "
                    + "VALUES (?1, ?2, 'PLATAFORMA', ?3, true)")
                .setParameter(1, id).setParameter(2, trailerPlate).setParameter(3, status).executeUpdate();
            entityManager.createNativeQuery("INSERT INTO public.escort_vehicles (id, plate, status_id, is_active) "
                    + "VALUES (?1, ?2, ?3, true)")
                .setParameter(1, id).setParameter(2, escortPlate).setParameter(3, status).executeUpdate();
        });
        return id;
    }

    private record Author(int userId, String username, String roleName) {}

    /**
     * Una cuenta de prueba cuyo id no es el de su trabajador: en una base recien creada las dos
     * secuencias pueden ir a la par, y entonces leer una columna por la otra no se notaria.
     */
    private Author seedAuthor(String document, String firstName, String paternalLastName, String maternalLastName,
            String roleName, String username) {
        int worker = fixtures.seedWorker(document, firstName, paternalLastName, maternalLastName, roleName, true);
        if (nextUserId() == worker) {
            worker = fixtures.seedWorker(document + "B", firstName, paternalLastName, maternalLastName, roleName, true);
        }
        return new Author(fixtures.seedUserFor(worker, username, roleName), username, roleName);
    }

    private long nextUserId() {
        return ((Number) entityManager.createNativeQuery(
                "SELECT CASE WHEN is_called THEN last_value + 1 ELSE last_value END FROM public.users_id_seq")
            .getSingleResult()).longValue();
    }

    private void assertAuthor(Author author, String fullName, JsonPath response, String field) {
        String position = (String) entityManager.createNativeQuery(
                "SELECT description FROM public.roles WHERE name = ?1")
            .setParameter(1, author.roleName()).getSingleResult();
        assertEquals(List.of(author.userId(), author.username(), fullName, position),
            List.of(response.getInt(field + ".id"), response.getString(field + ".username"),
                response.getString(field + ".fullName"), response.getString(field + ".position")));
    }

    private void forceRegisteredAt(long document, OffsetDateTime registeredAt) {
        QuarkusTransaction.requiringNew().run(() -> entityManager.createNativeQuery(
                "UPDATE public.fleet_documents SET registered_at = ?1 WHERE id = ?2")
            .setParameter(1, registeredAt).setParameter(2, document).executeUpdate());
    }

    private void forceSignatures(long document, OffsetDateTime registeredAt, int correctedBy,
            OffsetDateTime correctedAt) {
        QuarkusTransaction.requiringNew().run(() -> entityManager.createNativeQuery(
                "UPDATE public.fleet_documents SET registered_at = ?1, corrected_by = ?2, corrected_at = ?3 "
                    + "WHERE id = ?4")
            .setParameter(1, registeredAt).setParameter(2, correctedBy).setParameter(3, correctedAt)
            .setParameter(4, document).executeUpdate());
    }
}
