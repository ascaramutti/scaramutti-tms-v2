package com.scaramutti.tms.operations;

import com.scaramutti.tms.shared.util.DateUtils;
import com.scaramutti.tms.support.HermeticTestData;
import com.scaramutti.tms.support.OperationsTestData;
import com.scaramutti.tms.support.TestAuth;
import com.scaramutti.tms.support.WarehouseTestData;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.http.ContentType;
import io.restassured.path.json.JsonPath;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntSupplier;
import java.util.stream.Stream;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * La alerta de reasignacion por un tracto o una carreta de baja, del viaje o de un refuerzo. Cada caso
 * que espera la marca deja de baja una sola unidad, con las demas presentes y activas: asi una marca
 * puesta en el recurso equivocado se nota.
 */
@QuarkusTest
class ServiceFleetUnitAlertTest {

    private static final AtomicInteger SEQ = new AtomicInteger();
    private static final List<Boolean> NO_FLAGS = List.of(false, false, false, false);

    enum Position { MAIN_TRACTOR, MAIN_TRAILER, REINFORCEMENT_TRACTOR, REINFORCEMENT_TRAILER }

    @Inject HermeticTestData fixtures;
    @Inject OperationsTestData operationsFixtures;
    @Inject WarehouseTestData warehouseFixtures;
    @Inject EntityManager entityManager;

    private final Set<Integer> unitIds = new HashSet<>();
    private int clientId;
    private int cargoTypeId;
    private int currencyId;
    private String adminToken;

    @BeforeEach
    void setUp() {
        clientId = fixtures.seedClient();
        cargoTypeId = fixtures.seedCargoType();
        currencyId = fixtures.currencyId("PEN");
        adminToken = TestAuth.adminToken();
    }

    @AfterEach
    void cleanup() {
        operationsFixtures.deleteTestServices();
        QuarkusTransaction.requiringNew().run(() -> {
            operationsFixtures.deleteTestDrivers();
            warehouseFixtures.deleteTestFleet();
            warehouseFixtures.deleteTestWorkers();
        });
        fixtures.cleanup();
    }

    private int healthyDriver() {
        return operationsFixtures.seedDriver("ZTEST Baja", "Conductor");
    }

    private int tractor(boolean deactivated) {
        return unit("public.tractors", operationsFixtures::seedTractor, deactivated);
    }

    private int trailer(boolean deactivated) {
        return unit("public.trailers", operationsFixtures::seedTrailer, deactivated);
    }

    /**
     * Sin ids repetidos entre los tractos y las carretas del caso, y la que repite queda activa: en una base
     * recien creada las dos secuencias van parejas, y una union por la columna del otro tipo encontraria
     * una unidad de baja con el mismo id.
     */
    private int unit(String table, IntSupplier seedActive, boolean deactivated) {
        int id = seedActive.getAsInt();
        while (!unitIds.add(id)) {
            id = seedActive.getAsInt();
        }
        if (deactivated) {
            int unitId = id;
            QuarkusTransaction.requiringNew().run(() -> entityManager.createNativeQuery(
                "UPDATE " + table + " SET is_active = false WHERE id = ?1").setParameter(1, unitId).executeUpdate());
        }
        return id;
    }

    private long trip(String status, Integer driver, Integer tractor, Integer trailer) {
        long id = createService("ZTEST Baja " + SEQ.incrementAndGet());
        operationsFixtures.forceServiceResources(id, driver, tractor, trailer);
        if (!"PENDING_ASSIGNMENT".equals(status)) {
            operationsFixtures.forceServiceStatus(id, status);
        }
        return id;
    }

    /** Con la hora dictada: el detalle ordena los refuerzos por ella y los casos los leen por posicion. */
    private void reinforce(long id, int hour, Integer driver, Integer tractor, Integer trailer) {
        operationsFixtures.seedAdditionalAssignment(id, driver, tractor, trailer, "ZTEST refuerzo " + hour,
            OffsetDateTime.parse("2026-07-01T" + hour + ":00:00Z"));
    }

    private JsonPath detail(long id) {
        return detail(id, adminToken);
    }

    private JsonPath detail(long id, String token) {
        return given().header("Authorization", "Bearer " + token).when().get("/services/" + id)
            .then().statusCode(200).extract().jsonPath();
    }

    /** Del viaje, de su conductor, de su tracto y de su carreta, en ese orden. */
    private static List<Boolean> mainFlags(JsonPath detail) {
        return List.of(detail.getBoolean("needsReassignment"), detail.getBoolean("driverNeedsReassignment"),
            detail.getBoolean("tractorNeedsReassignment"), detail.getBoolean("trailerNeedsReassignment"));
    }

    /** Tres listas (conductores, tractos y carretas), cada una con un valor por refuerzo. */
    private static List<List<Boolean>> reinforcementFlags(JsonPath detail) {
        return List.of(detail.getList("additionalResources.driverNeedsReassignment"),
            detail.getList("additionalResources.tractorNeedsReassignment"),
            detail.getList("additionalResources.trailerNeedsReassignment"));
    }

    private boolean listedAlert(long id, String status) {
        return listedAlert(id, status, adminToken);
    }

    private boolean listedAlert(long id, String status, String token) {
        JsonPath page = given().header("Authorization", "Bearer " + token)
            .queryParam("q", origin(id)).queryParam("status", status)
            .when().get("/services").then().statusCode(200).extract().jsonPath();
        List<Integer> ids = page.getList("content.id", Integer.class);
        assertEquals(1, ids.stream().filter(listedId -> listedId == id).count(), "el viaje sale una vez en su estado");
        Map<String, Object> row = page.getMap("content.find { it.id == " + id + " }");
        assertEquals(List.of("needsReassignment"),
            row.keySet().stream().filter(key -> key.endsWith("eedsReassignment")).toList(),
            "el listado trae solo la marca del viaje");
        return (Boolean) row.get("needsReassignment");
    }

    private String origin(long id) {
        return detail(id).getString("origin");
    }

    private void fleetApi(String kind, int unitId, String action) {
        given().header("Authorization", "Bearer " + adminToken).contentType(ContentType.JSON)
            .body(Map.of("reason", "Vendida")).when().post("/fleet-units/" + kind + "/" + unitId + "/" + action)
            .then().statusCode(200);
    }

    static Stream<Arguments> openStatusAndPosition() {
        return Stream.of("PENDING_START", "IN_PROGRESS").flatMap(status ->
            Arrays.stream(Position.values()).map(position -> Arguments.of(status, position)));
    }

    @ParameterizedTest(name = "{0}, {1}")
    @MethodSource("openStatusAndPosition")
    void anOpenTrip_isFlagged_byOneDeactivatedUnitAlone(String status, Position position) {
        long id = trip(status, healthyDriver(),
            tractor(position == Position.MAIN_TRACTOR), trailer(position == Position.MAIN_TRAILER));
        reinforce(id, 10, healthyDriver(), tractor(false), trailer(false));
        reinforce(id, 11, healthyDriver(),
            tractor(position == Position.REINFORCEMENT_TRACTOR), trailer(position == Position.REINFORCEMENT_TRAILER));

        JsonPath detail = detail(id);
        assertEquals(List.of(true, false, position == Position.MAIN_TRACTOR, position == Position.MAIN_TRAILER),
            mainFlags(detail), "viaje, conductor, tracto y carreta");
        assertEquals(List.of(List.of(false, false),
                List.of(false, position == Position.REINFORCEMENT_TRACTOR),
                List.of(false, position == Position.REINFORCEMENT_TRAILER)),
            reinforcementFlags(detail), "conductores, tractos y carretas, un valor por refuerzo");
        assertEquals(true, listedAlert(id, status), "en el listado");
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"TRACTOR", "TRAILER"})
    void aReinforcementWithoutDriver_flagsTheTrip_byItsDeactivatedUnit(String kind) {
        boolean isTractor = "TRACTOR".equals(kind);
        long id = trip("IN_PROGRESS", healthyDriver(), tractor(false), trailer(false));
        reinforce(id, 10, null, isTractor ? tractor(true) : null, isTractor ? null : trailer(true));

        JsonPath detail = detail(id);
        assertEquals(List.of(true, false, false, false), mainFlags(detail));
        assertEquals(List.of(List.of(false), List.of(isTractor), List.of(!isTractor)), reinforcementFlags(detail));
        assertEquals(true, listedAlert(id, "IN_PROGRESS"), "en el listado");
    }

    @Test
    void aTripWithoutTrailer_carriesEveryFlagFalse() {
        long id = trip("IN_PROGRESS", healthyDriver(), tractor(false), null);
        reinforce(id, 10, healthyDriver(), null, null);

        JsonPath detail = detail(id);
        assertEquals(NO_FLAGS, mainFlags(detail));
        assertEquals(List.of(List.of(false), List.of(false), List.of(false)), reinforcementFlags(detail));
        assertEquals(false, listedAlert(id, "IN_PROGRESS"), "en el listado");
    }

    @Test
    void aTripWithoutTrailer_isFlaggedByItsTractor() {
        long id = trip("IN_PROGRESS", healthyDriver(), tractor(true), null);

        assertEquals(List.of(true, false, true, false), mainFlags(detail(id)));
        assertEquals(true, listedAlert(id, "IN_PROGRESS"), "en el listado");
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"PENDING_ASSIGNMENT", "COMPLETED", "CANCELLED", "DELETED"})
    void aTripThatIsNotOpen_isNeverFlagged_byDeactivatedUnits(String status) {
        long id = trip("IN_PROGRESS", healthyDriver(), tractor(true), trailer(true));
        reinforce(id, 10, healthyDriver(), tractor(true), trailer(true));
        operationsFixtures.forceServiceStatus(id, status);

        JsonPath detail = detail(id);
        assertEquals(NO_FLAGS, mainFlags(detail));
        assertEquals(List.of(List.of(false), List.of(false), List.of(false)), reinforcementFlags(detail));
        assertEquals(false, listedAlert(id, status), "en el listado");
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"TRACTOR", "TRAILER"})
    void theUnitFlag_followsTheFleetApi_there_andBack(String kind) {
        boolean isTractor = "TRACTOR".equals(kind);
        int tractor = tractor(false);
        int trailer = trailer(false);
        long id = trip("IN_PROGRESS", healthyDriver(), tractor, trailer);
        assertEquals(NO_FLAGS, mainFlags(detail(id)), "activa");

        fleetApi(kind, isTractor ? tractor : trailer, "deactivate");
        assertEquals(List.of(true, false, isTractor, !isTractor), mainFlags(detail(id)), "de baja");
        assertEquals(true, listedAlert(id, "IN_PROGRESS"), "de baja, en el listado");

        fleetApi(kind, isTractor ? tractor : trailer, "reactivate");
        assertEquals(NO_FLAGS, mainFlags(detail(id)), "reactivada");
        assertEquals(false, listedAlert(id, "IN_PROGRESS"), "reactivada, en el listado");
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {WarehouseTestData.STATUS_MAINTENANCE, WarehouseTestData.STATUS_NOT_AVAILABLE})
    void availabilityAlone_neverFlagsTheTrip(String unitStatus) {
        long id = trip("IN_PROGRESS", healthyDriver(),
            operationsFixtures.seedTractor(true, unitStatus), operationsFixtures.seedTrailer(true, unitStatus));
        reinforce(id, 10, null,
            operationsFixtures.seedTractor(true, unitStatus), operationsFixtures.seedTrailer(true, unitStatus));

        JsonPath detail = detail(id);
        assertEquals(NO_FLAGS, mainFlags(detail));
        assertEquals(List.of(List.of(false), List.of(false), List.of(false)), reinforcementFlags(detail));
        assertEquals(false, listedAlert(id, "IN_PROGRESS"), "en el listado");
    }

    @Test
    void aDeactivatedUnitInAnotherTripsReinforcement_doesNotFlagThisOne() {
        long healthy = trip("IN_PROGRESS", healthyDriver(), tractor(false), trailer(false));
        long other = trip("IN_PROGRESS", healthyDriver(), tractor(false), trailer(false));
        reinforce(other, 10, null, tractor(true), null);

        assertEquals(NO_FLAGS, mainFlags(detail(healthy)), "el viaje sin refuerzos");
        assertEquals(false, listedAlert(healthy, "IN_PROGRESS"), "el viaje sin refuerzos, en el listado");
        assertEquals(List.of(true, false, false, false), mainFlags(detail(other)), "el viaje con el refuerzo");
        assertEquals(true, listedAlert(other, "IN_PROGRESS"), "el viaje con el refuerzo, en el listado");
    }

    @Test
    void aTripWithSeveralFlaggedUnits_isListedAndCountedOnce() {
        long id = trip("IN_PROGRESS", healthyDriver(), tractor(false), trailer(true));
        reinforce(id, 10, null, tractor(true), trailer(true));
        reinforce(id, 11, null, tractor(true), trailer(true));

        JsonPath page = given().header("Authorization", "Bearer " + adminToken).queryParam("q", origin(id))
            .when().get("/services").then().statusCode(200).extract().jsonPath();

        assertEquals(1, page.getInt("totalElements"));
        assertEquals(List.of((int) id), page.getList("content.id"));
        assertEquals(List.of(true), page.getList("content.needsReassignment"));
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"dispatcher", "sales", "general_manager", "operations_manager"})
    void theUnitFlags_reachTheRolesThatReadTrips(String role) {
        long id = trip("IN_PROGRESS", healthyDriver(), tractor(true), trailer(false));
        reinforce(id, 10, null, null, trailer(true));
        String token = TestAuth.fabricateAccessToken("ztest" + role, role);

        JsonPath detail = detail(id, token);
        assertEquals(List.of(true, false, true, false), mainFlags(detail));
        assertEquals(List.of(List.of(false), List.of(false), List.of(true)), reinforcementFlags(detail));
        assertEquals(true, listedAlert(id, "IN_PROGRESS", token), "en el listado");
    }

    @Test
    void aDriverAlone_leavesTheUnitFlagsFalse() {
        int mainDriver = healthyDriver();
        warehouseFixtures.setWorkerActive(operationsFixtures.workerIdOfDriver(mainDriver), false);
        int reinforcementDriver = healthyDriver();
        operationsFixtures.setDriverActive(reinforcementDriver, false);
        long id = trip("IN_PROGRESS", mainDriver, tractor(false), trailer(false));
        reinforce(id, 10, reinforcementDriver, tractor(false), trailer(false));

        JsonPath detail = detail(id);
        assertEquals(List.of(true, true, false, false), mainFlags(detail));
        assertEquals(List.of(List.of(true), List.of(false), List.of(false)), reinforcementFlags(detail));
    }

    /** Reabrir restaura los recursos sin revalidarlos: la respuesta de la reapertura ya trae la marca. */
    @Test
    void reopeningATripWhoseTractorWasDeactivated_answersWithTheFlag() {
        int tractor = tractor(false);
        long id = trip("IN_PROGRESS", healthyDriver(), tractor, trailer(false));
        operationsFixtures.forceServiceDates(id, OffsetDateTime.parse("2026-07-01T10:00:00Z"), null);
        fleetApi("TRACTOR", tractor, "deactivate");

        transition(id, "CANCELLED", "El cliente reprogramó el embarque para octubre");
        JsonPath reopened = transition(id, "REOPENED", "El cliente retomó el embarque que había reprogramado");

        assertEquals("IN_PROGRESS", reopened.getString("status"));
        assertEquals(List.of(true, false, true, false), mainFlags(reopened));
    }

    @Test
    void theDetail_carriesExactlyTheFieldsOfThePublishedContract() {
        long id = trip("IN_PROGRESS", healthyDriver(), tractor(false), trailer(false));
        reinforce(id, 10, healthyDriver(), tractor(false), trailer(false));
        JsonPath contract = given().basePath("/").when().get("/openapi?format=json")
            .then().statusCode(200).extract().jsonPath();

        JsonPath detail = detail(id);

        assertEquals(contract.getMap("components.schemas.ServiceDetailResponse.properties").keySet(),
            detail.getMap("").keySet());
        assertEquals(contract.getMap("components.schemas.ServiceAdditionalResourceResponse.properties").keySet(),
            detail.getMap("additionalResources[0]").keySet());
    }

    private JsonPath transition(long id, String target, String note) {
        String etag = given().header("Authorization", "Bearer " + adminToken).when().get("/services/" + id)
            .then().statusCode(200).extract().header("ETag");
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("target", target);
        body.put("note", note);
        return given().header("Authorization", "Bearer " + adminToken).header("If-Match", etag)
            .contentType(ContentType.JSON).body(body).when().post("/services/" + id + "/status")
            .then().statusCode(200).extract().jsonPath();
    }

    private long createService(String origin) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("clientId", clientId);
        payload.put("tripScope", "PROVINCIA");
        payload.put("tentativeDate", LocalDate.now(DateUtils.LIMA).plusDays(3).toString());
        payload.put("origin", origin);
        payload.put("destination", "Lima");
        payload.put("cargoTypeId", cargoTypeId);
        payload.put("weightKg", 12000);
        payload.put("price", 3200);
        payload.put("currencyId", currencyId);
        JsonPath created = given().header("Authorization", "Bearer " + adminToken).contentType(ContentType.JSON)
            .body(payload).when().post("/services").then().statusCode(201).extract().jsonPath();
        assertEquals(NO_FLAGS, mainFlags(created), "el 201 del alta");
        return created.getLong("id");
    }
}
