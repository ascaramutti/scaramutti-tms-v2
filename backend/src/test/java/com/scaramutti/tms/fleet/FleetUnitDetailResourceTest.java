package com.scaramutti.tms.fleet;

import com.scaramutti.tms.fleet.model.FleetUnitKind;
import com.scaramutti.tms.shared.repository.ServiceRepository;
import com.scaramutti.tms.support.HermeticTestData;
import com.scaramutti.tms.support.OperationsTestData;
import com.scaramutti.tms.support.WarehouseTestData;
import com.scaramutti.tms.shared.util.DateUtils;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.path.json.JsonPath;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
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
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * GET /fleet-units/{kind}/{id}. Hermetico: los viajes cuelgan de un cliente {@code ZTEST} y se borran
 * antes que la flota, y la flota antes que las cuentas de prueba que la firman. Los autores son cuentas
 * de prueba con un usuario y un nombre que no son su cargo.
 */
@QuarkusTest
class FleetUnitDetailResourceTest {

    private static final List<String> DETAIL_KEYS = List.of("kind", "id", "plate", "hasOfficialPlate", "brand",
        "detail", "model", "year", "trailerFamily", "isActive", "deactivationReason", "deactivatedAt",
        "deactivatedBy", "activeServices", "createdBy", "createdAt", "updatedBy", "updatedAt");

    @Inject WarehouseTestData fixtures;
    @Inject OperationsTestData operationsFixtures;
    @Inject HermeticTestData hermeticFixtures;
    @Inject EntityManager entityManager;
    @Inject ServiceRepository serviceRepository;

    @AfterEach
    void cleanupFixtures() {
        operationsFixtures.deleteTestServices();
        QuarkusTransaction.requiringNew().run(() -> fixtures.deleteTestFleet());
        fixtures.deleteTestWorkerDependents();
        QuarkusTransaction.requiringNew().run(() -> fixtures.deleteTestWorkers());
        hermeticFixtures.cleanup();
    }

    // ---------- los tres tipos ---------------------------------------------------

    @Test
    void getFleetUnit_tractor_bringsItsDataWithTheDescription() {
        int tractor = fixtures.seedTractor("ZF0201", "Volvo", "FH", 2019, "brazo grúa");

        get(adminToken(), "TRACTOR", tractor).statusCode(200)
            .body("kind", equalTo("TRACTOR"))
            .body("id", equalTo(tractor))
            .body("plate", equalTo("ZF0201"))
            .body("hasOfficialPlate", equalTo(true))
            .body("brand", equalTo("Volvo"))
            .body("model", equalTo("FH"))
            .body("year", equalTo(2019))
            .body("detail", equalTo("brazo grúa"))
            .body("trailerFamily", nullValue())
            .body("isActive", equalTo(true))
            .body("activeServices", empty());
    }

    @Test
    void getFleetUnit_trailer_bringsItsFamilyBrandAndDescription_withoutModelNorYear() {
        int trailer = fixtures.seedTrailer("ZF0202", "CAMACUNA", "c/ motor 45", "Randon");

        get(adminToken(), "TRAILER", trailer).statusCode(200)
            .body("kind", equalTo("TRAILER"))
            .body("id", equalTo(trailer))
            .body("plate", equalTo("ZF0202"))
            .body("hasOfficialPlate", equalTo(true))
            .body("trailerFamily", equalTo("CAMACUNA"))
            .body("detail", equalTo("c/ motor 45"))
            .body("brand", equalTo("Randon"))
            .body("model", nullValue())
            .body("year", nullValue());
    }

    @Test
    void getFleetUnit_escort_bringsItsDataWithTheDescription() {
        int escort = fixtures.seedEscortVehicle("ZF0203", "Toyota", "Hilux", 2021, "con baliza");

        get(adminToken(), "ESCORT", escort).statusCode(200)
            .body("kind", equalTo("ESCORT"))
            .body("id", equalTo(escort))
            .body("plate", equalTo("ZF0203"))
            .body("brand", equalTo("Toyota"))
            .body("model", equalTo("Hilux"))
            .body("year", equalTo(2021))
            .body("detail", equalTo("con baliza"))
            .body("trailerFamily", nullValue())
            .body("activeServices", empty());
    }

    /** Tambien las claves que vienen nulas. */
    @Test
    void getFleetUnit_responseKeys_areTheOnesOfThePublishedContract() {
        int tractor = fixtures.seedTractor("ZF0204", null, null, null, null);

        Map<String, Object> unit = get(adminToken(), "TRACTOR", tractor).statusCode(200)
            .extract().jsonPath().getMap("");
        Map<String, Object> published = given().basePath("/").when().get("/openapi?format=json")
            .then().statusCode(200).extract().jsonPath()
            .getMap("components.schemas.FleetUnitDetailResponse.properties");

        assertEquals(Set.copyOf(DETAIL_KEYS), unit.keySet());
        assertEquals(published.keySet(), unit.keySet());
    }

    // ---------- placa oficial ----------------------------------------------------

    @Test
    void getFleetUnit_aPlateWithoutDigits_isNotOfficial_inTheThreeKinds() {
        int tractor = fixtures.seedTractor("ZFQAAA", null, null, null, null);
        int trailer = fixtures.seedTrailer("ZFQAAB", "MODULAR", null, null);
        int escort = fixtures.seedEscortVehicle("ZFQAAC", null, null, null, null);
        String token = adminToken();

        get(token, "TRACTOR", tractor).statusCode(200).body("plate", equalTo("ZFQAAA"))
            .body("hasOfficialPlate", equalTo(false));
        get(token, "TRAILER", trailer).statusCode(200).body("plate", equalTo("ZFQAAB"))
            .body("hasOfficialPlate", equalTo(false));
        get(token, "ESCORT", escort).statusCode(200).body("plate", equalTo("ZFQAAC"))
            .body("hasOfficialPlate", equalTo(false));
    }

    // ---------- estado y autoria -------------------------------------------------

    @Test
    void getFleetUnit_aDeactivatedUnit_bringsTheReasonWhenAndWho() {
        int trailer = fixtures.seedTrailer("ZF0205", "PLATAFORMA", null, null);
        Author dispatcher = seedAuthor("ZTESTF01", "Fiorella", "Quispe", "Ramos", "dispatcher", "ztestuserf01");
        OffsetDateTime deactivatedAt = OffsetDateTime.of(2026, 11, 2, 15, 30, 0, 0, ZoneOffset.UTC);
        forceDeactivation("public.trailers", trailer, "vendida", deactivatedAt, dispatcher.userId());

        JsonPath unit = get(adminToken(), "TRAILER", trailer).statusCode(200).extract().jsonPath();

        assertEquals(false, unit.getBoolean("isActive"));
        assertEquals("vendida", unit.getString("deactivationReason"));
        assertEquals(deactivatedAt.toInstant(), OffsetDateTime.parse(unit.getString("deactivatedAt")).toInstant());
        assertAuthor(dispatcher, "Fiorella Quispe Ramos", unit, "deactivatedBy");
    }

    @Test
    void getFleetUnit_aUnitDeactivatedByTheDatabase_hasNoReasonWhenNorWho() {
        int tractor = fixtures.seedTractor("ZF0206", false, null, null);

        get(adminToken(), "TRACTOR", tractor).statusCode(200)
            .body("isActive", equalTo(false))
            .body("deactivationReason", nullValue())
            .body("deactivatedAt", nullValue())
            .body("deactivatedBy", nullValue());
    }

    @Test
    void getFleetUnit_anActiveUnitLoadedBeforeTheModule_hasNoAuthors() {
        int escort = fixtures.seedEscortVehicle("ZF0207", null, null, null, null);

        get(adminToken(), "ESCORT", escort).statusCode(200)
            .body("isActive", equalTo(true))
            .body("deactivationReason", nullValue())
            .body("deactivatedAt", nullValue())
            .body("deactivatedBy", nullValue())
            .body("createdBy", nullValue())
            .body("updatedBy", nullValue())
            .body("createdAt", notNullValue())
            .body("updatedAt", notNullValue());
    }

    @Test
    void getFleetUnit_eachAuthor_isTheOneOfItsColumn() {
        int tractor = fixtures.seedTractor("ZF0208", null, null, null, null);
        Author creator = seedAuthor("ZTESTF02", "Gonzalo", "Mendoza", null, "general_manager", "ztestuserf02");
        Author editor = seedAuthor("ZTESTF03", "Rosa", "Chavez", "Lopez", "finance_manager", "ztestuserf03");
        Author deactivator = seedAuthor("ZTESTF04", "Hugo", "Salas", null, "operations_manager", "ztestuserf04");
        OffsetDateTime createdAt = OffsetDateTime.of(2026, 10, 1, 12, 0, 0, 0, ZoneOffset.UTC);
        OffsetDateTime updatedAt = OffsetDateTime.of(2026, 11, 1, 12, 0, 0, 0, ZoneOffset.UTC);
        forceAuthors("public.tractors", tractor, creator.userId(), createdAt, editor.userId(), updatedAt);
        forceDeactivation("public.tractors", tractor, "siniestro", DateUtils.nowUtcMicros(), deactivator.userId());

        JsonPath unit = get(adminToken(), "TRACTOR", tractor).statusCode(200).extract().jsonPath();

        assertAuthor(creator, "Gonzalo Mendoza", unit, "createdBy");
        assertAuthor(editor, "Rosa Chavez Lopez", unit, "updatedBy");
        assertAuthor(deactivator, "Hugo Salas", unit, "deactivatedBy");
        assertEquals(createdAt.toInstant(), OffsetDateTime.parse(unit.getString("createdAt")).toInstant());
        assertEquals(updatedAt.toInstant(), OffsetDateTime.parse(unit.getString("updatedAt")).toInstant());
    }

    // ---------- viajes en curso ----------------------------------------------------

    /**
     * Las filas se reescriben de atras para adelante: el orden en disco queda al reves del id, y un
     * viaje en curso sin la unidad no tiene que aparecer.
     */
    @Test
    void getFleetUnit_activeServices_areTheOnesInCourse_asMainOrReinforcement_inTheOrderOfTheId() {
        int tractor = fixtures.seedTractor("ZF0209", null, null, null, null);
        int otherTractor = fixtures.seedTractor("ZF0210", null, null, null, null);
        Trip asMain = createTrip();
        Trip asReinforcement = createTrip();
        Trip withoutTheUnit = createTrip();
        operationsFixtures.forceServiceResources(withoutTheUnit.id(), null, otherTractor, null);
        operationsFixtures.forceServiceStatus(withoutTheUnit.id(), "IN_PROGRESS");
        operationsFixtures.seedAdditionalAssignment(withoutTheUnit.id(), null, otherTractor, null, "apoyo de otro");
        operationsFixtures.forceServiceResources(asReinforcement.id(), null, otherTractor, null);
        operationsFixtures.forceServiceStatus(asReinforcement.id(), "IN_PROGRESS");
        operationsFixtures.seedAdditionalAssignment(asReinforcement.id(), null, tractor, null, "apoyo en ruta");
        operationsFixtures.forceServiceResources(asMain.id(), null, tractor, null);
        operationsFixtures.forceServiceStatus(asMain.id(), "PENDING_START");

        JsonPath unit = get(adminToken(), "TRACTOR", tractor).statusCode(200).extract().jsonPath();

        assertEquals(List.of(
                Map.of("id", (int) asMain.id(), "code", asMain.code(), "status", "PENDING_START"),
                Map.of("id", (int) asReinforcement.id(), "code", asReinforcement.code(), "status", "IN_PROGRESS")),
            unit.getList("activeServices"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"PENDING_ASSIGNMENT", "COMPLETED", "CANCELLED", "DELETED"})
    void getFleetUnit_aTripThatIsNotInCourse_isLeftOut_asMainOrReinforcement(String status) {
        int trailer = fixtures.seedTrailer("ZF0211", "CAMABAJA", null, null);
        int otherTrailer = fixtures.seedTrailer("ZF0212", "CAMABAJA", null, null);
        Trip asMain = createTrip();
        operationsFixtures.forceServiceResources(asMain.id(), null, null, trailer);
        operationsFixtures.forceServiceStatus(asMain.id(), status);
        Trip asReinforcement = createTrip();
        operationsFixtures.forceServiceResources(asReinforcement.id(), null, null, otherTrailer);
        operationsFixtures.seedAdditionalAssignment(asReinforcement.id(), null, null, trailer, "apoyo en ruta");
        operationsFixtures.forceServiceStatus(asReinforcement.id(), status);

        get(adminToken(), "TRAILER", trailer).statusCode(200).body("activeServices", empty());
    }

    @Test
    void getFleetUnit_aTrailer_findsItsTripsAsMainAndAsReinforcement() {
        int trailer = fixtures.seedTrailer("ZF0213", "PLATAFORMA", null, null);
        int otherTrailer = fixtures.seedTrailer("ZF0214", "PLATAFORMA", null, null);
        Trip asMain = createTrip();
        operationsFixtures.forceServiceResources(asMain.id(), null, null, trailer);
        operationsFixtures.forceServiceStatus(asMain.id(), "IN_PROGRESS");
        Trip asReinforcement = createTrip();
        operationsFixtures.forceServiceResources(asReinforcement.id(), null, null, otherTrailer);
        operationsFixtures.seedAdditionalAssignment(asReinforcement.id(), null, null, trailer, "apoyo en ruta");
        operationsFixtures.forceServiceStatus(asReinforcement.id(), "PENDING_START");

        get(adminToken(), "TRAILER", trailer).statusCode(200)
            .body("activeServices.id", equalTo(List.of((int) asMain.id(), (int) asReinforcement.id())));
        get(adminToken(), "TRAILER", otherTrailer).statusCode(200)
            .body("activeServices.id", equalTo(List.of((int) asReinforcement.id())));
    }

    /** Con otro refuerzo al lado: una union con los refuerzos repetiria el viaje. */
    @Test
    void getFleetUnit_aTripWithTheUnitTwice_isListedOnce() {
        int tractor = fixtures.seedTractor("ZF0215", null, null, null, null);
        int otherTractor = fixtures.seedTractor("ZF0220", null, null, null, null);
        Trip trip = createTrip();
        operationsFixtures.forceServiceResources(trip.id(), null, tractor, null);
        operationsFixtures.seedAdditionalAssignment(trip.id(), null, tractor, null, "apoyo en ruta");
        operationsFixtures.seedAdditionalAssignment(trip.id(), null, otherTractor, null, "otro apoyo");
        operationsFixtures.forceServiceStatus(trip.id(), "IN_PROGRESS");

        get(adminToken(), "TRACTOR", tractor).statusCode(200)
            .body("activeServices.id", equalTo(List.of((int) trip.id())));
    }

    /**
     * Un tracto y una carreta con el mismo id no comparten viajes: cada tipo numera por su cuenta, y
     * la consulta tiene que mirar solo las columnas del suyo, en el principal y en los refuerzos.
     */
    @Test
    void getFleetUnit_aTractorAndATrailerWithTheSameId_doNotShareTheirTrips() {
        int sharedId = seedTractorAndTrailerWithTheSameId("ZF0221", "ZF0222");
        int otherTractor = fixtures.seedTractor("ZF0223", null, null, null, null);
        int otherTrailer = fixtures.seedTrailer("ZF0224", "PLATAFORMA", null, null);
        Trip tractorAsMain = tripInCourse(sharedId, null);
        Trip tractorAsReinforcement = tripInCourse(otherTractor, null);
        operationsFixtures.seedAdditionalAssignment(tractorAsReinforcement.id(), null, sharedId, null, "apoyo");
        Trip trailerAsMain = tripInCourse(null, sharedId);
        Trip trailerAsReinforcement = tripInCourse(null, otherTrailer);
        operationsFixtures.seedAdditionalAssignment(trailerAsReinforcement.id(), null, null, sharedId, "apoyo");

        get(adminToken(), "TRACTOR", sharedId).statusCode(200).body("activeServices.id",
            equalTo(List.of((int) tractorAsMain.id(), (int) tractorAsReinforcement.id())));
        get(adminToken(), "TRAILER", sharedId).statusCode(200).body("activeServices.id",
            equalTo(List.of((int) trailerAsMain.id(), (int) trailerAsReinforcement.id())));
    }

    /**
     * Una escolta no mira las columnas de los viajes, aunque una carreta en curso tenga su mismo id: los
     * ids de cada tipo se numeran por separado.
     */
    @Test
    void getFleetUnit_anEscort_neverLooksAtTheTrips() {
        int trailer = fixtures.seedTrailer("ZF0219", "PLATAFORMA", null, null);
        Trip trip = createTrip();
        operationsFixtures.forceServiceResources(trip.id(), null, null, trailer);
        operationsFixtures.forceServiceStatus(trip.id(), "IN_PROGRESS");

        assertEquals(List.of(), serviceRepository.listActiveServicesOfFleetUnit(FleetUnitKind.ESCORT, trailer));
        assertEquals(1, serviceRepository.listActiveServicesOfFleetUnit(FleetUnitKind.TRAILER, trailer).size());
    }

    @ParameterizedTest
    @ValueSource(strings = {"finance_manager"})
    void getFleetUnit_aRoleThatDoesNotOpenTrips_seesOnlyTheIdCodeAndStatusOfATrip(String role) {
        int tractor = fixtures.seedTractor("ZF0216", null, null, null, null);
        Trip trip = createTrip();
        operationsFixtures.forceServiceResources(trip.id(), null, tractor, null);
        operationsFixtures.forceServiceStatus(trip.id(), "PENDING_START");
        String token = fabricateAccessToken("ztestfleet" + role, role);

        JsonPath unit = get(token, "TRACTOR", tractor).statusCode(200).extract().jsonPath();
        List<Map<String, Object>> activeServices = unit.getList("activeServices");

        assertEquals(Set.copyOf(DETAIL_KEYS), unit.getMap("").keySet());
        assertEquals(1, activeServices.size());
        assertEquals(Set.of("id", "code", "status"), activeServices.get(0).keySet());
        given().header("Authorization", "Bearer " + token).when().get("/services/" + trip.id())
            .then().statusCode(403).body("code", equalTo("COM-003"));
    }

    // ---------- 404 --------------------------------------------------------------

    @ParameterizedTest
    @ValueSource(strings = {"TRACTOR", "TRAILER", "ESCORT"})
    void getFleetUnit_aUnitThatDoesNotExist_returns404Flt001(String kind) {
        get(adminToken(), kind, Integer.MAX_VALUE).statusCode(404)
            .body("code", equalTo("FLT-001"))
            .body("status", equalTo(404))
            .body("detail", equalTo("Unidad no encontrada"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"INVALIDO/1", "tractor/1", "TRACTOR/abc", "TRACTOR/1.5", "TRACTOR/99999999999"})
    void getFleetUnit_aMalformedKindOrId_returns404WithoutBody(String path) {
        given().header("Authorization", "Bearer " + adminToken()).when().get("/fleet-units/" + path)
            .then().statusCode(404).body(equalTo(""));
    }

    // ---------- cabeceras y cargos -----------------------------------------------

    @Test
    void getFleetUnit_isNotStored_onGetAndHead() {
        int tractor = fixtures.seedTractor("ZF0217", null, null, null, null);
        String token = adminToken();
        get(token, "TRACTOR", tractor).statusCode(200)
            .header("Cache-Control", "no-store").header("Vary", "Authorization");
        given().header("Authorization", "Bearer " + token).when().head("/fleet-units/TRACTOR/" + tractor)
            .then().statusCode(200).header("Cache-Control", "no-store").header("Vary", "Authorization");
    }

    @Test
    void getFleetUnit_withoutToken_returns401() {
        given().when().get("/fleet-units/TRACTOR/1").then().statusCode(401);
        given().when().get("/fleet-units/INVALIDO/1").then().statusCode(401);
    }

    @ParameterizedTest
    @ValueSource(strings = {"driver", "escort", "assistant", "operator", "warehouse_keeper", "dispatcher", "sales"})
    void getFleetUnit_aRoleOutsideTheFour_returns403_beforeThe404(String role) {
        String token = fabricateAccessToken("ztestfleet" + role, role);
        given().header("Authorization", "Bearer " + token).when().get("/fleet-units/TRACTOR/" + Integer.MAX_VALUE)
            .then().statusCode(403).body("code", equalTo("COM-003"));
        given().header("Authorization", "Bearer " + token).when().get("/fleet-units/INVALIDO/abc")
            .then().statusCode(403).body("code", equalTo("COM-003"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"warehouse_keeper", "dispatcher", "sales"})
    void getFleetUnit_aRoleThatReadsTheListButNotTheDetail_returns403_onAUnitThatExists(String role) {
        int trailer = fixtures.seedTrailer("ZF0931", "MODULAR", null, null);
        String token = fabricateAccessToken("ztestfleet" + role, role);
        given().header("Authorization", "Bearer " + token).when().get("/fleet-units/TRAILER/" + trailer)
            .then().statusCode(403).body("code", equalTo("COM-003"));
        given().header("Authorization", "Bearer " + token).when().head("/fleet-units/TRAILER/" + trailer)
            .then().statusCode(403);
        given().header("Authorization", "Bearer " + token).queryParam("kind", "TRAILER").when().get("/fleet-units")
            .then().statusCode(200).body("id", hasItem(trailer));
    }

    @ParameterizedTest
    @ValueSource(strings = {"admin", "general_manager", "operations_manager", "finance_manager"})
    void getFleetUnit_eachOfTheFourRoles_returns200(String role) {
        int trailer = fixtures.seedTrailer("ZF0218", "MODULAR", null, null);
        given().header("Authorization", "Bearer " + fabricateAccessToken("ztestfleet" + role, role))
            .when().get("/fleet-units/TRAILER/" + trailer).then().statusCode(200).body("id", equalTo(trailer));
    }

    // ---------- fixtures ---------------------------------------------------------

    private record Trip(long id, String code) {}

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

    private io.restassured.response.ValidatableResponse get(String token, String kind, int id) {
        return given().header("Authorization", "Bearer " + token).when().get("/fleet-units/" + kind + "/" + id)
            .then();
    }

    /** Lejos de lo que van a dar las secuencias, para no pisar una unidad que se cree despues. */
    private int seedTractorAndTrailerWithTheSameId(String tractorPlate, String trailerPlate) {
        int id = Integer.MAX_VALUE - 7;
        int status = fixtures.resourceStatusId();
        QuarkusTransaction.requiringNew().run(() -> {
            entityManager.createNativeQuery("INSERT INTO public.tractors (id, plate, status_id, is_active) "
                    + "VALUES (?1, ?2, ?3, true)")
                .setParameter(1, id).setParameter(2, tractorPlate).setParameter(3, status).executeUpdate();
            entityManager.createNativeQuery("INSERT INTO public.trailers (id, plate, family, status_id, is_active) "
                    + "VALUES (?1, ?2, 'PLATAFORMA', ?3, true)")
                .setParameter(1, id).setParameter(2, trailerPlate).setParameter(3, status).executeUpdate();
        });
        return id;
    }

    private Trip tripInCourse(Integer tractorId, Integer trailerId) {
        Trip trip = createTrip();
        operationsFixtures.forceServiceResources(trip.id(), null, tractorId, trailerId);
        operationsFixtures.forceServiceStatus(trip.id(), "IN_PROGRESS");
        return trip;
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

    private void assertAuthor(Author author, String fullName, JsonPath unit, String field) {
        String position = (String) entityManager.createNativeQuery(
                "SELECT description FROM public.roles WHERE name = ?1")
            .setParameter(1, author.roleName()).getSingleResult();
        assertEquals(List.of(author.userId(), author.username(), fullName, position),
            List.of(unit.getInt(field + ".id"), unit.getString(field + ".username"),
                unit.getString(field + ".fullName"), unit.getString(field + ".position")));
    }

    private void forceAuthors(String table, int id, int createdBy, OffsetDateTime createdAt, int updatedBy,
            OffsetDateTime updatedAt) {
        QuarkusTransaction.requiringNew().run(() -> entityManager.createNativeQuery(
                "UPDATE " + table + " SET created_by = ?1, created_at = ?2, updated_by = ?3, updated_at = ?4 "
                    + "WHERE id = ?5")
            .setParameter(1, createdBy).setParameter(2, createdAt).setParameter(3, updatedBy)
            .setParameter(4, updatedAt).setParameter(5, id).executeUpdate());
    }

    private void forceDeactivation(String table, int id, String reason, OffsetDateTime at, int by) {
        QuarkusTransaction.requiringNew().run(() -> entityManager.createNativeQuery(
                "UPDATE " + table + " SET is_active = false, deactivation_reason = ?1, deactivated_at = ?2, "
                    + "deactivated_by = ?3 WHERE id = ?4")
            .setParameter(1, reason).setParameter(2, at).setParameter(3, by).setParameter(4, id).executeUpdate());
    }
}
