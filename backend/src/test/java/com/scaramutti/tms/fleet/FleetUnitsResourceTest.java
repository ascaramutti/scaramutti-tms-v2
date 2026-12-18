package com.scaramutti.tms.fleet;

import com.scaramutti.tms.support.WarehouseTestData;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.scaramutti.tms.support.TestAuth.adminToken;
import static com.scaramutti.tms.support.TestAuth.fabricateAccessToken;
import static com.scaramutti.tms.support.TestAuth.login;
import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * GET /fleet-units. Hermetico: la flota de test se limpia en {@code @AfterEach} por los ids que
 * sembro el fixture, con un barrido de respaldo por el rango de placas reservado. Placas en el rango
 * PROPIO {@code ZF0xxx} (los retiros usan {@code ZT0xxx}, los reportes {@code ZR00xx} y las
 * operaciones {@code ZO00xx}), y {@code ZFQAAA} a {@code ZFQAAC} para las de seis letras, que el
 * barrido borra por nombre. Aserciones por PRESENCIA.
 */
@QuarkusTest
class FleetUnitsResourceTest {

    @Inject WarehouseTestData fixtures;

    @AfterEach
    void cleanupFixtures() {
        QuarkusTransaction.requiringNew().run(() -> fixtures.deleteTestFleet());
    }

    // ---------- happy path -------------------------------------------------------

    @Test
    void listFleetUnits_mixedKinds_withTheBrandAndModelOfEach() {
        int tractor = fixtures.seedTractor("ZF0001", true, "Volvo", "FH");
        int trailer = fixtures.seedTrailer("ZF0002", true);
        int escort = fixtures.seedEscortVehicle("ZF0003", true, "Toyota", "Hilux");
        String token = adminToken();

        given().header("Authorization", "Bearer " + token).when().get("/fleet-units")
        .then().statusCode(200)
            .body("find { it.kind == 'TRACTOR' && it.id == " + tractor + " }.plate", equalTo("ZF0001"))
            .body("find { it.kind == 'TRACTOR' && it.id == " + tractor + " }.brand", equalTo("Volvo"))
            .body("find { it.kind == 'TRACTOR' && it.id == " + tractor + " }.model", equalTo("FH"))
            .body("find { it.kind == 'TRACTOR' && it.id == " + tractor + " }.isActive", equalTo(true))
            .body("find { it.kind == 'TRAILER' && it.id == " + trailer + " }.plate", equalTo("ZF0002"))
            .body("find { it.kind == 'TRAILER' && it.id == " + trailer + " }.brand", nullValue())
            .body("find { it.kind == 'TRAILER' && it.id == " + trailer + " }.model", nullValue())
            .body("find { it.kind == 'ESCORT' && it.id == " + escort + " }.brand", equalTo("Toyota"))
            .body("find { it.kind == 'ESCORT' && it.id == " + escort + " }.model", equalTo("Hilux"));
    }

    // ---------- disponibilidad ---------------------------------------------------

    /**
     * El estado sale del catalogo {@code public.resource_statuses} POR NOMBRE (sus ids
     * difieren entre ambientes) y llega a la API en mayusculas.
     */
    @Test
    void listFleetUnits_tractorAndTrailerCarryTheirAvailability() {
        int available = fixtures.seedTractor("ZF0021", true, "Volvo", "FH", WarehouseTestData.STATUS_AVAILABLE);
        int maintenance = fixtures.seedTractor("ZF0022", true, "Scania", "R450",
            WarehouseTestData.STATUS_MAINTENANCE);
        int notAvailable = fixtures.seedTrailer("ZF0023", true, WarehouseTestData.STATUS_NOT_AVAILABLE);
        String token = adminToken();

        given().header("Authorization", "Bearer " + token).when().get("/fleet-units")
        .then().statusCode(200)
            .body("find { it.kind == 'TRACTOR' && it.id == " + available + " }.status", equalTo("AVAILABLE"))
            .body("find { it.kind == 'TRACTOR' && it.id == " + maintenance + " }.status", equalTo("MAINTENANCE"))
            .body("find { it.kind == 'TRAILER' && it.id == " + notAvailable + " }.status",
                equalTo("NOT_AVAILABLE"));
    }

    /** Las escoltas no se asignan a viajes: su disponibilidad no significa nada y viaja en null. */
    @Test
    void listFleetUnits_escortCarriesNullAvailability() {
        int escort = fixtures.seedEscortVehicle("ZF0024", true, "Toyota", "Hilux");
        String token = adminToken();

        given().header("Authorization", "Bearer " + token).queryParam("kind", "ESCORT")
        .when().get("/fleet-units")
        .then().statusCode(200)
            .body("find { it.id == " + escort + " }.status", nullValue());
    }

    /** El shape es el del contrato: ni un campo de mas ni uno de menos. */
    @Test
    void listFleetUnits_responseShapeMatchesTheContract() {
        int tractor = fixtures.seedTractor("ZF0025", true, "Volvo", "FH");
        String token = adminToken();

        Map<String, Object> unit = given().header("Authorization", "Bearer " + token)
            .queryParam("kind", "TRACTOR")
        .when().get("/fleet-units")
        .then().statusCode(200)
            .extract().jsonPath().getMap("find { it.id == " + tractor + " }");

        assertEquals(Set.of("kind", "id", "plate", "hasOfficialPlate", "brand", "detail", "model", "year",
            "trailerFamily", "status", "isActive"), unit.keySet());
    }

    // ---------- kind filter ------------------------------------------------------

    @Test
    void listFleetUnits_kindTractorReturnsOnlyTractors() {
        int tractor = fixtures.seedTractor("ZF0004", true, "Scania", "R450");
        int trailer = fixtures.seedTrailer("ZF0005", true);
        int escort = fixtures.seedEscortVehicle("ZF0006", true, "Nissan", "Frontier");
        String token = adminToken();

        var kinds = given().header("Authorization", "Bearer " + token).queryParam("kind", "TRACTOR")
        .when().get("/fleet-units")
        .then().statusCode(200)
            .body("id", hasItem(tractor))
            .body("id", not(hasItem(trailer)))
            .body("id", not(hasItem(escort)))
            .extract().jsonPath().getList("kind", String.class);
        assertTrue(kinds.stream().allMatch("TRACTOR"::equals), "solo TRACTOR; fue " + kinds);
    }

    /** Cada tipo trae sus campos; lo que no tiene viaja en null. */
    @Test
    void listFleetUnits_eachKind_carriesItsOwnFields() {
        int tractor = fixtures.seedTractor("ZF0030", "Volvo", "FH", 2019, "brazo grua");
        int trailer = fixtures.seedTrailer("ZF0031", "CAMACUNA", "c/ motor 45", "Randon");
        int escort = fixtures.seedEscortVehicle("ZF0032", "Toyota", "Hilux", 2021, "con baliza");
        String token = adminToken();

        var units = given().header("Authorization", "Bearer " + token).when().get("/fleet-units")
        .then().statusCode(200).extract().jsonPath();

        assertEquals(Map.of("kind", "TRACTOR", "id", tractor, "plate", "ZF0030", "hasOfficialPlate", true,
            "brand", "Volvo", "detail", "brazo grua", "model", "FH", "year", 2019, "status", "AVAILABLE",
            "isActive", true), withoutNulls(units.getMap("find { it.kind == 'TRACTOR' && it.id == " + tractor + " }")));
        assertEquals(Map.of("kind", "TRAILER", "id", trailer, "plate", "ZF0031", "hasOfficialPlate", true,
            "brand", "Randon", "detail", "c/ motor 45", "trailerFamily", "CAMACUNA", "status", "AVAILABLE",
            "isActive", true), withoutNulls(units.getMap("find { it.kind == 'TRAILER' && it.id == " + trailer + " }")));
        assertEquals(Map.of("kind", "ESCORT", "id", escort, "plate", "ZF0032", "hasOfficialPlate", true,
            "brand", "Toyota", "detail", "con baliza", "model", "Hilux", "year", 2021, "isActive", true),
            withoutNulls(units.getMap("find { it.kind == 'ESCORT' && it.id == " + escort + " }")));
    }

    /** Sin placa oficial es la placa sin ningun digito, en los tres tipos. */
    @Test
    void listFleetUnits_hasOfficialPlate_isFalseOnlyForAPlateWithoutDigits() {
        int tractor = fixtures.seedTractor("ZFQAAA", null, null, null, null);
        int trailer = fixtures.seedTrailer("ZFQAAB", "MODULAR", null, null);
        int escort = fixtures.seedEscortVehicle("ZFQAAC", null, null, null, null);
        int withDigits = fixtures.seedTrailer("ZF0033", "MODULAR", null, null);
        String token = adminToken();

        var units = given().header("Authorization", "Bearer " + token).when().get("/fleet-units")
        .then().statusCode(200).extract().jsonPath();

        assertEquals(false, units.get("find { it.kind == 'TRACTOR' && it.id == " + tractor + " }.hasOfficialPlate"));
        assertEquals(false, units.get("find { it.kind == 'TRAILER' && it.id == " + trailer + " }.hasOfficialPlate"));
        assertEquals(false, units.get("find { it.kind == 'ESCORT' && it.id == " + escort + " }.hasOfficialPlate"));
        assertEquals(true, units.get("find { it.kind == 'TRAILER' && it.id == " + withDigits + " }.hasOfficialPlate"));
    }

    @Test
    void listFleetUnits_kindTrailer_hasNoModelNorYear() {
        int trailer = fixtures.seedTrailer("ZF0007", true);
        String token = adminToken();

        given().header("Authorization", "Bearer " + token).queryParam("kind", "TRAILER")
        .when().get("/fleet-units")
        .then().statusCode(200)
            .body("find { it.id == " + trailer + " }.kind", equalTo("TRAILER"))
            .body("find { it.id == " + trailer + " }.model", nullValue())
            .body("find { it.id == " + trailer + " }.year", nullValue());
    }

    @Test
    void listFleetUnits_kindEscortReturnsEscortWithBrandModel() {
        int escort = fixtures.seedEscortVehicle("ZF0008", true, "Nissan", "X-Trail");
        String token = adminToken();

        given().header("Authorization", "Bearer " + token).queryParam("kind", "ESCORT")
        .when().get("/fleet-units")
        .then().statusCode(200)
            .body("find { it.id == " + escort + " }.kind", equalTo("ESCORT"))
            .body("find { it.id == " + escort + " }.plate", equalTo("ZF0008"))
            .body("find { it.id == " + escort + " }.brand", equalTo("Nissan"));
    }

    @Test
    void listFleetUnits_withoutKindReturnsAllThreeSubtypes() {
        int tractor = fixtures.seedTractor("ZF0009", true, "Volvo", "FM");
        int trailer = fixtures.seedTrailer("ZF0010", true);
        int escort = fixtures.seedEscortVehicle("ZF0011", true, "Toyota", "Land Cruiser");
        String token = adminToken();

        given().header("Authorization", "Bearer " + token).when().get("/fleet-units")
        .then().statusCode(200)
            .body("find { it.kind == 'TRACTOR' && it.id == " + tractor + " }.plate", equalTo("ZF0009"))
            .body("find { it.kind == 'TRAILER' && it.id == " + trailer + " }.plate", equalTo("ZF0010"))
            .body("find { it.kind == 'ESCORT' && it.id == " + escort + " }.plate", equalTo("ZF0011"));
    }

    // ---------- isActive filter --------------------------------------------------

    @Test
    void listFleetUnits_isActiveFalseIncludesInactive() {
        int tractor = fixtures.seedTractor("ZF0012", false, "Volvo", "FH");
        String token = adminToken();

        given().header("Authorization", "Bearer " + token).queryParam("isActive", false)
        .when().get("/fleet-units")
        .then().statusCode(200)
            .body("find { it.kind == 'TRACTOR' && it.id == " + tractor + " }.isActive", equalTo(false));
    }

    @Test
    void listFleetUnits_isActiveTrueExcludesInactive() {
        int trailer = fixtures.seedTrailer("ZF0013", false);
        String token = adminToken();

        given().header("Authorization", "Bearer " + token).queryParam("isActive", true)
        .when().get("/fleet-units")
        .then().statusCode(200).body("id", not(hasItem(trailer)));
    }

    @Test
    void listFleetUnits_kindAndIsActiveCombined() {
        int active = fixtures.seedTractor("ZF0014", true, "Volvo", "FH");
        int inactive = fixtures.seedTractor("ZF0015", false, "Volvo", "FH");
        String token = adminToken();

        given().header("Authorization", "Bearer " + token)
            .queryParam("kind", "TRACTOR").queryParam("isActive", true)
        .when().get("/fleet-units")
        .then().statusCode(200)
            .body("id", hasItem(active))
            .body("id", not(hasItem(inactive)));
    }

    @Test
    void listFleetUnits_orderedByPlateAscWithinKind() {
        int high = fixtures.seedTractor("ZF0020", true, "Volvo", "FH");
        int low = fixtures.seedTractor("ZF0016", true, "Volvo", "FH");
        String token = adminToken();

        List<Integer> ids = given().header("Authorization", "Bearer " + token).queryParam("kind", "TRACTOR")
        .when().get("/fleet-units")
        .then().statusCode(200).extract().jsonPath().getList("id", Integer.class);

        assertTrue(ids.indexOf(low) < ids.indexOf(high),
            "ZF0016 debe venir antes que ZF0020 (plate ASC); ids=" + ids);
    }

    // ---------- la busqueda --------------------------------------------------------

    /** Los ejemplos de la busqueda, en el orden de la placa, sobre una carreta por familia y descripcion. */
    @Test
    void listFleetUnits_q_bringsExactlyTheSearchExamples_inTheOrderOfThePlate() {
        Map<String, Integer> fleet = seedOneTrailerPerFamilyAndDetail();
        String token = adminToken();

        assertEquals(List.of("ZF0109", "ZF0111", "ZF0112"), found(token, fleet, "camacuna motor"));
        assertEquals(List.of("ZF0108", "ZF0109", "ZF0110", "ZF0111", "ZF0112", "ZF0113", "ZF0114"),
            found(token, fleet, "camacuna"));
        assertEquals(List.of("ZF0104", "ZF0105", "ZF0106", "ZF0107"), found(token, fleet, "camabaja"));
        assertEquals(List.of("ZF0102", "ZF0106", "ZF0110"), found(token, fleet, "extensible"));
        assertEquals(List.of(), found(token, fleet, "plataforma_extensible"));
        assertEquals(found(token, fleet, "camacuna motor"), found(token, fleet, "CAMACÚNA  con Motor"));
        assertEquals(List.of("ZF0109"), found(token, fleet, "motor 45"));
        assertEquals(List.of("ZF0112", "ZF0113"), found(token, fleet, "camacuna containera"));
        assertEquals(List.of("ZF0103", "ZF0105", "ZF0112", "ZF0113"), found(token, fleet, "con"));
        assertEquals(List.of("ZF0114"), found(token, fleet, "PİLOTERA"));
        assertEquals(List.of("ZF0114"), found(token, fleet, "randon"));
        assertEquals(List.of("ZF0101"), found(token, fleet, "zf-0101"));
        assertEquals(List.of("ZF0101"), found(token, fleet, "ZF\u20140101"));
        assertEquals(List.of(), found(token, fleet, "plataformas extensibles"));
        assertEquals(List.of(), found(token, fleet, "zzqqxx"));
        assertEquals(List.copyOf(fleet.keySet()), found(token, fleet, "---"));
    }

    /** La descripcion y el modelo de un tracto, la descripcion de una escolta, en la consulta real. */
    @Test
    void listFleetUnits_q_looksAtTheDetailBrandAndModelOfEveryKind() {
        int tractor = fixtures.seedTractor("ZF0040", "Volvo", "FH16", 2019, "con brazo grúa");
        int escort = fixtures.seedEscortVehicle("ZF0041", "Toyota", "Hilux", 2021, "base o'higgins al 50%");
        String token = adminToken();

        assertEquals(List.of(tractor), idsFound(token, "TRACTOR", "brazo grua", tractor));
        assertEquals(List.of(tractor), idsFound(token, "TRACTOR", "volvo fh16", tractor));
        assertEquals(List.of(escort), idsFound(token, "ESCORT", "o'higgins", escort));
        assertEquals(List.of(escort), idsFound(token, "ESCORT", "50%", escort));
        assertEquals(List.of(), idsFound(token, "ESCORT", "h_lux", escort));
    }

    @Test
    void listFleetUnits_q_combinesWithTheFilters() {
        int active = fixtures.seedTrailer("ZF0042", "CAMACUNA", "pilotera", null);
        int inactive = fixtures.seedTrailer("ZF0043", "CAMACUNA", "pilotera", null, false);
        String token = adminToken();

        given().header("Authorization", "Bearer " + token)
            .queryParam("kind", "TRAILER").queryParam("isActive", true).queryParam("q", "pilotera")
        .when().get("/fleet-units")
        .then().statusCode(200)
            .body("id", hasItem(active))
            .body("id", not(hasItem(inactive)))
            .body("kind", everyItem(equalTo("TRAILER")));
        given().header("Authorization", "Bearer " + token).queryParam("kind", "TRACTOR").queryParam("q", "pilotera")
        .when().get("/fleet-units")
        .then().statusCode(200).body("id", not(hasItem(active)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"a", "ab", " ", "  "})
    void listFleetUnits_qOfOneOrTwoCharacters_returns400(String q) {
        given().header("Authorization", "Bearer " + adminToken()).queryParam("q", q)
        .when().get("/fleet-units")
        .then().statusCode(400).body("code", equalTo("COM-001"));
    }

    @Test
    void listFleetUnits_qOf201Characters_returns400_andOf200Is200() {
        String token = adminToken();
        given().header("Authorization", "Bearer " + token).queryParam("q", "a".repeat(201))
        .when().get("/fleet-units").then().statusCode(400).body("code", equalTo("COM-001"));
        given().header("Authorization", "Bearer " + token).queryParam("q", "a".repeat(200))
        .when().get("/fleet-units").then().statusCode(200);
    }

    /** Vacio o de tres espacios no busca: la unidad sembrada vuelve igual que sin {@code q}. */
    @ParameterizedTest
    @ValueSource(strings = {"", "   "})
    void listFleetUnits_qEmptyOrOfThreeSpaces_isNoSearch(String q) {
        int trailer = fixtures.seedTrailer("ZF0044", true);
        given().header("Authorization", "Bearer " + adminToken()).queryParam("kind", "TRAILER").queryParam("q", q)
        .when().get("/fleet-units")
        .then().statusCode(200).body("id", hasItem(trailer));
    }

    // ---------- kind invalido y cabeceras -----------------------------------------

    @Test
    void listFleetUnits_invalidKindEnum_returns404() {
        String token = adminToken();
        given().header("Authorization", "Bearer " + token).queryParam("kind", "INVALIDO")
        .when().get("/fleet-units").then().statusCode(404);
    }

    /** El 404 del {@code kind} va antes que el 400 de {@code q}, y sin cuerpo. */
    @Test
    void listFleetUnits_invalidKindWithAnInvalidQ_returns404WithoutBody() {
        given().header("Authorization", "Bearer " + adminToken()).queryParam("kind", "INVALIDO").queryParam("q", "a")
        .when().get("/fleet-units").then().statusCode(404).body(equalTo(""));
    }

    @Test
    void listFleetUnits_isNotStored_onGetAndHead() {
        String token = adminToken();
        given().header("Authorization", "Bearer " + token).when().get("/fleet-units")
        .then().statusCode(200).header("Cache-Control", "no-store").header("Vary", "Authorization");
        given().header("Authorization", "Bearer " + token).when().head("/fleet-units")
        .then().statusCode(200).header("Cache-Control", "no-store").header("Vary", "Authorization");
    }

    // ---------- roles ------------------------------------------------------------

    @Test
    void listFleetUnits_withoutToken_returns401() {
        given().when().get("/fleet-units").then().statusCode(401);
        given().queryParam("kind", "INVALIDO").when().get("/fleet-units").then().statusCode(401);
    }

    /** Un cargo que no lee la flota recibe el 403 aunque {@code kind} o {@code q} sean invalidos. */
    @Test
    void listFleetUnits_aRoleOutsideTheSeven_returns403_beforeTheQ() {
        String token = fabricateAccessToken("drv_test", "driver");
        given().header("Authorization", "Bearer " + token).queryParam("q", "a")
        .when().get("/fleet-units").then().statusCode(403).body("code", equalTo("COM-003"));
        given().header("Authorization", "Bearer " + token).queryParam("kind", "INVALIDO").queryParam("q", "a")
        .when().get("/fleet-units").then().statusCode(403).body("code", equalTo("COM-003"));
    }

    /** Registra y edita servicios: elige tracto y carreta como quien despacha. */
    @Test
    void listFleetUnits_withSalesRole_returns200() {
        String token = login("sales", "Sales1234");
        given().header("Authorization", "Bearer " + token).when().get("/fleet-units")
        .then().statusCode(200);
    }

    @Test
    void listFleetUnits_withDispatcherRole_returns200() {
        given().header("Authorization", "Bearer " + fabricateAccessToken("disp_test", "dispatcher"))
        .when().get("/fleet-units").then().statusCode(200);
    }

    @Test
    void listFleetUnits_withWarehouseKeeperRole_returns200() {
        given().header("Authorization", "Bearer " + fabricateAccessToken("wk_test", "warehouse_keeper"))
        .when().get("/fleet-units").then().statusCode(200);
    }

    @Test
    void listFleetUnits_withFinanceManagerRole_returns200() {
        given().header("Authorization", "Bearer " + fabricateAccessToken("fm_test", "finance_manager"))
        .when().get("/fleet-units").then().statusCode(200);
    }

    @ParameterizedTest
    @ValueSource(strings = {"general_manager", "operations_manager"})
    void listFleetUnits_withAManagerRole_returns200(String role) {
        given().header("Authorization", "Bearer " + fabricateAccessToken("mgr_test", role))
        .when().get("/fleet-units").then().statusCode(200);
    }

    // ---------- fixtures ---------------------------------------------------------

    /** Placas sin los numeros que se buscan en las descripciones. */
    private Map<String, Integer> seedOneTrailerPerFamilyAndDetail() {
        String[][] trailers = {
            {"ZF0101", "PLATAFORMA", null}, {"ZF0102", "PLATAFORMA_EXTENSIBLE", null},
            {"ZF0103", "PLATAFORMA_CONTAINERA", null}, {"ZF0104", "CAMABAJA", null},
            {"ZF0105", "CAMABAJA", "containera 40"}, {"ZF0106", "CAMABAJA", "modular extensible"},
            {"ZF0107", "CAMABAJA", "palote"}, {"ZF0108", "CAMACUNA", null},
            {"ZF0109", "CAMACUNA", "c/ motor 45"}, {"ZF0110", "CAMACUNA", "extensible"},
            {"ZF0111", "CAMACUNA", "c/ motor 35"}, {"ZF0112", "CAMACUNA", "c/ motor 35 / containera 20"},
            {"ZF0113", "CAMACUNA", "containera 20"}, {"ZF0114", "CAMACUNA", "pilotera"},
            {"ZF0116", "MODULAR", null}};
        Map<String, Integer> ids = new java.util.LinkedHashMap<>();
        for (String[] trailer : trailers) {
            ids.put(trailer[0], fixtures.seedTrailer(trailer[0], trailer[1], trailer[2],
                trailer[0].equals("ZF0114") ? "Randon" : null));
        }
        return ids;
    }

    /** Las placas de las carretas sembradas que trae la busqueda, en su orden; la base compartida puede tener otras. */
    private static List<String> found(String token, Map<String, Integer> fleet, String q) {
        Map<Integer, String> plateOf = new java.util.HashMap<>();
        fleet.forEach((plate, id) -> plateOf.put(id, plate));
        return given().header("Authorization", "Bearer " + token)
            .queryParam("kind", "TRAILER").queryParam("q", q)
        .when().get("/fleet-units")
        .then().statusCode(200).extract().jsonPath().getList("id", Integer.class).stream()
            .filter(plateOf::containsKey).map(plateOf::get).toList();
    }

    private static List<Integer> idsFound(String token, String kind, String q, int seeded) {
        return given().header("Authorization", "Bearer " + token).queryParam("kind", kind).queryParam("q", q)
        .when().get("/fleet-units")
        .then().statusCode(200).extract().jsonPath().getList("id", Integer.class).stream()
            .filter(id -> id == seeded).toList();
    }

    private static Map<String, Object> withoutNulls(Map<String, Object> unit) {
        Map<String, Object> present = new java.util.LinkedHashMap<>(unit);
        present.values().removeIf(java.util.Objects::isNull);
        return present;
    }
}
