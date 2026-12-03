package com.scaramutti.tms.fleet;

import com.scaramutti.tms.shared.util.DateUtils;
import com.scaramutti.tms.support.HermeticTestData;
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
import java.time.Year;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.scaramutti.tms.support.ResponseHeaders.assertNotSent;
import static com.scaramutti.tms.support.TestAuth.adminToken;
import static com.scaramutti.tms.support.TestAuth.fabricateTokenForUser;
import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

/**
 * POST /fleet-units. Hermetico: las placas son del rango de prueba. Donde importa quien escribe, es una
 * cuenta de prueba con un id que no es el de su trabajador.
 */
@QuarkusTest
class FleetUnitCreateResourceTest {

    private static final List<String> DETAIL_KEYS = List.of("kind", "id", "plate", "hasOfficialPlate", "brand",
        "detail", "model", "year", "trailerFamily", "isActive", "deactivationReason", "deactivatedAt",
        "deactivatedBy", "activeServices", "createdBy", "createdAt", "updatedBy", "updatedAt");

    @Inject WarehouseTestData fixtures;
    @Inject HermeticTestData hermeticFixtures;
    @Inject EntityManager entityManager;
    @Inject DataSource dataSource;

    @AfterEach
    void cleanupFixtures() {
        QuarkusTransaction.requiringNew().run(this::deleteStrayPlate);
        QuarkusTransaction.requiringNew().run(() -> fixtures.deleteTestFleet());
        fixtures.deleteTestWorkerDependents();
        QuarkusTransaction.requiringNew().run(() -> fixtures.deleteTestWorkers());
        hermeticFixtures.cleanup();
    }

    // ---------- los tres tipos ---------------------------------------------------

    @Test
    void create_aTractor_returns201WithItsDetail_andStoresEveryField() {
        Writer writer = writer("general_manager", "F601");

        JsonPath unit = create(writer.token(), body("TRACTOR", "ZF0601", Map.of("brand", "Volvo", "model", "FH",
            "year", 2019, "detail", "brazo grúa"))).statusCode(201).extract().jsonPath();

        assertEquals(List.of("TRACTOR", "ZF0601", true, "Volvo", "FH", 2019, "brazo grúa", true),
            Arrays.asList(unit.get("kind"), unit.get("plate"), unit.get("hasOfficialPlate"), unit.get("brand"),
                unit.get("model"), unit.get("year"), unit.get("detail"), unit.get("isActive")));
        assertEquals(writer.userId(), unit.getInt("createdBy.id"));
        assertEquals(List.of(), unit.getList("activeServices"));
        assertEquals("ZF0601|Volvo|FH|2019|brazo grúa|true|" + writer.userId() + "|null|available",
            rowOf("public.tractors", "brand || '|' || model || '|' || year || '|' || detail", unit.getInt("id")));
    }

    @Test
    void create_aTrailer_storesItsFamilyBrandAndDescription_andLeavesTheOldTypeEmpty() {
        Writer writer = writer("operations_manager", "F602");

        JsonPath unit = create(writer.token(), body("TRAILER", "ZF0602", Map.of("trailerFamily", "CAMACUNA",
            "brand", "Randon", "detail", "c/ motor 45"))).statusCode(201).extract().jsonPath();

        assertEquals(List.of("TRAILER", "CAMACUNA", "Randon", "c/ motor 45"), Arrays.asList(unit.get("kind"),
            unit.get("trailerFamily"), unit.get("brand"), unit.get("detail")));
        assertEquals(Arrays.asList(null, null), Arrays.asList(unit.get("model"), unit.get("year")));
        assertEquals("ZF0602|CAMACUNA|Randon|c/ motor 45|null|true|" + writer.userId() + "|null|available",
            rowOf("public.trailers", "family || '|' || brand || '|' || detail || '|' || coalesce(type, 'null')",
                unit.getInt("id")));
    }

    @Test
    void create_anEscort_storesItsDescription() {
        Writer writer = writer("finance_manager", "F603");

        JsonPath unit = create(writer.token(), body("ESCORT", "ZF0603", Map.of("brand", "Toyota", "model", "Hilux",
            "year", 2021, "detail", "con baliza"))).statusCode(201).extract().jsonPath();

        assertEquals("ZF0603|Toyota|Hilux|2021|con baliza|true|" + writer.userId() + "|null|available",
            rowOf("public.escort_vehicles", "brand || '|' || model || '|' || year || '|' || detail",
                unit.getInt("id")));
    }

    @Test
    void create_withOnlyTheRequiredFields_returns201WithTheOptionalsEmpty() {
        JsonPath unit = create(adminToken(), body("TRACTOR", "ZF0604", Map.of())).statusCode(201)
            .extract().jsonPath();

        assertEquals(Arrays.asList(null, null, null, null, null), Arrays.asList(unit.get("brand"), unit.get("model"),
            unit.get("year"), unit.get("detail"), unit.get("trailerFamily")));
    }

    /** Tambien las claves que vienen nulas: la respuesta es la ficha publicada. */
    @Test
    void create_responseKeys_areTheOnesOfTheDetailInThePublishedContract() {
        Map<String, Object> unit = create(adminToken(), body("ESCORT", "ZF0605", Map.of())).statusCode(201)
            .extract().jsonPath().getMap("");
        Map<String, Object> published = given().basePath("/").when().get("/openapi?format=json")
            .then().statusCode(200).extract().jsonPath()
            .getMap("components.schemas.FleetUnitDetailResponse.properties");

        assertEquals(Set.copyOf(DETAIL_KEYS), unit.keySet());
        assertEquals(published.keySet(), unit.keySet());
    }

    @Test
    void create_theNewUnit_isOfferedByTheListOfActiveUnits_andReadByItsDetail() {
        int id = create(adminToken(), body("TRAILER", "ZF0606", Map.of("trailerFamily", "MODULAR")))
            .statusCode(201).extract().jsonPath().getInt("id");

        given().header("Authorization", "Bearer " + adminToken())
            .when().get("/fleet-units?kind=TRAILER&isActive=true")
            .then().statusCode(200).body("plate", hasItem("ZF0606"));
        given().header("Authorization", "Bearer " + adminToken()).when().get("/fleet-units/TRAILER/" + id)
            .then().statusCode(200).body("plate", equalTo("ZF0606")).body("trailerFamily", equalTo("MODULAR"));
    }

    // ---------- la autoria y el rastro ---------------------------------------------

    @Test
    void create_theAuthorIsTheSession_andNobodyModifiedItYet() {
        Writer writer = writer("general_manager", "F607");

        JsonPath unit = create(writer.token(), body("TRACTOR", "ZF0607", Map.of())).statusCode(201)
            .extract().jsonPath();

        assertEquals(writer.userId(), unit.getInt("createdBy.id"));
        assertEquals("ztestuserf607", unit.getString("createdBy.username"));
        assertEquals(Arrays.asList(null, null), Arrays.asList(unit.get("updatedBy"), unit.get("deactivatedBy")));
        assertEquals(unit.getString("createdAt"), unit.getString("updatedAt"));
    }

    @ParameterizedTest
    @CsvSource({"TRACTOR, tractor_id, ZF0608", "TRAILER, trailer_id, ZF0609", "ESCORT, escort_vehicle_id, ZF0610"})
    void create_leavesOneCreatedRowInTheTrail_withThePlateAndTheAuthor(String kind, String column, String plate) {
        Writer writer = writer("finance_manager", "F" + plate.substring(3));
        Map<String, Object> extra = kind.equals("TRAILER") ? Map.of("trailerFamily", "PLATAFORMA") : Map.of();

        int id = create(writer.token(), body(kind, plate.toLowerCase(), extra)).statusCode(201)
            .extract().jsonPath().getInt("id");

        assertEquals(List.of("CREATED|plate|Placa|null|" + plate + "|null|" + writer.userId()),
            trailOf(column, id));
        assertEquals(1, countOf("SELECT count(*) FROM public.fleet_unit_audit_logs WHERE " + column + " = ?1 "
            + "AND num_nonnulls(tractor_id, trailer_id, escort_vehicle_id) = 1", id));
    }

    @Test
    void create_withFieldsTheServerOwns_ignoresThem() {
        Writer writer = writer("operations_manager", "F611");
        Map<String, Object> extra = new LinkedHashMap<>();
        extra.put("isActive", false);
        extra.put("hasOfficialPlate", false);
        extra.put("createdBy", fixtures.adminId());
        extra.put("id", Integer.MAX_VALUE);
        extra.put("status", "MAINTENANCE");
        extra.put("deactivationReason", "vendida");

        JsonPath unit = create(writer.token(), body("TRACTOR", "ZF0611", extra)).statusCode(201)
            .extract().jsonPath();

        assertEquals(List.of(true, true, writer.userId()), List.of(unit.get("isActive"),
            unit.get("hasOfficialPlate"), unit.get("createdBy.id")));
        assertNotEquals(Integer.MAX_VALUE, unit.getInt("id"));
        assertEquals(Arrays.asList(null, null), Arrays.asList(unit.get("deactivationReason"),
            unit.get("deactivatedAt")));
        assertEquals("ZF0611|null|true|" + writer.userId() + "|null|available",
            rowOf("public.tractors", "coalesce(deactivation_reason, 'null')", unit.getInt("id")));
    }

    // ---------- la placa ----------------------------------------------------------

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"zf-0612|ZF0612", "' zf 06 13 '|ZF0613", "Zf\u20140614|", "zf\t0615|ZF0615"})
    void create_normalizesThePlate(String sent, String stored) {
        if (stored == null) {
            create(adminToken(), body("TRACTOR", sent, Map.of())).statusCode(400).body("code", equalTo("COM-001"));
            return;
        }
        create(adminToken(), body("TRACTOR", sent, Map.of())).statusCode(201).body("plate", equalTo(stored));
    }

    @Test
    void create_aPlateWithANoBreakSpace_isNormalizedLikeAnyOtherSpace() {
        create(adminToken(), body("ESCORT", "zf\u00A00616", Map.of())).statusCode(201)
            .body("plate", equalTo("ZF0616"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"ZF061", "ZF06170", "ZF.617", "ZF06_7", "ZFQAAA", "zfqaab", "ZF061\u0131", "ZF061\u00DF", "",
        "ZF0617ZF0617ZF0617ZF0"})
    void create_aPlateOutOfShape_orWithoutADigit_returns400Com001(String plate) {
        create(adminToken(), body("TRACTOR", plate, Map.of())).statusCode(400).body("code", equalTo("COM-001"));

        assertEquals(0, unitsWithPlate("ZFQAAA") + unitsWithPlate("ZFQAAB") + unitsWithPlate("ZF0617"));
    }

    @Test
    void create_withoutAPlate_returns400Com001() {
        Map<String, Object> request = body("TRACTOR", "ZF0618", Map.of());
        request.remove("plate");

        create(adminToken(), request).statusCode(400).body("code", equalTo("COM-001"));
        assertEquals(0, unitsWithPlate("ZF0618"));
    }

    @Test
    void create_aPlateOver20Characters_returns400Com001_evenIfItWouldNormalize() {
        create(adminToken(), body("TRACTOR", "ZF0619" + " ".repeat(15), Map.of())).statusCode(400)
            .body("code", equalTo("COM-001")).body("errors[0].field", equalTo("plate"));
        create(adminToken(), body("TRACTOR", "ZF0619" + " ".repeat(14), Map.of())).statusCode(201)
            .body("plate", equalTo("ZF0619"));
    }

    @ParameterizedTest
    @CsvSource({
        "TRACTOR, tractor, ZF0620",
        "TRAILER, trailer, ZF0621",
        "ESCORT,  escort,  ZF0622",
        "TRAILER, tractor, ZF0623",
        "ESCORT,  trailer, ZF0624",
        "TRACTOR, escort,  ZF0625",
    })
    void create_aPlateThatAnotherUnitHas_returns409Flt002_inTheSameKindAndInAnother(String kind, String existing,
            String plate) {
        seed(existing, plate, true);
        Map<String, Object> extra = kind.equals("TRAILER") ? Map.of("trailerFamily", "CAMABAJA") : Map.of();

        Response response = create(adminToken(), body(kind, plate, extra)).extract().response();

        assertConflict(response, "FLT-002", "Ya existe una unidad con esa placa");
        assertEquals(1, unitsWithPlate(plate));
        assertEquals(0, countOf("SELECT count(*) FROM public.fleet_unit_audit_logs WHERE new_value = ?1", plate));
    }

    @Test
    void create_thePlateOfADeactivatedUnit_returns409Flt002() {
        seed("trailer", "ZF0626", false);

        assertConflict(create(adminToken(), body("TRACTOR", "ZF0626", Map.of())).extract().response(), "FLT-002",
            "Ya existe una unidad con esa placa");
    }

    @Test
    void create_thePlateOfAnotherUnitWrittenAnotherWay_returns409Flt002() {
        seed("escort", "ZF0627", true);

        assertConflict(create(adminToken(), body("TRACTOR", "zf-0627", Map.of())).extract().response(), "FLT-002",
            "Ya existe una unidad con esa placa");
    }

    /** Sin hilos: otra conexion esta escribiendo la placa en otra tabla y no termina dentro del tope. */
    @Test
    void create_aPlateThatAnotherOperationIsWriting_returns409Flt007() throws Exception {
        int status = fixtures.resourceStatusId();
        Response response;
        try (Connection holder = dataSource.getConnection()) {
            holder.setAutoCommit(false);
            try {
                try (Statement statement = holder.createStatement()) {
                    statement.execute("SET LOCAL idle_in_transaction_session_timeout = '5s'");
                }
                try (PreparedStatement statement = holder.prepareStatement(
                        "INSERT INTO public.tractors (plate, status_id, is_active) VALUES ('ZF0628', ?, true)")) {
                    statement.setInt(1, status);
                    statement.execute();
                }
                response = create(adminToken(), body("TRAILER", "ZF0628", Map.of("trailerFamily", "CAMABAJA")))
                    .extract().response();
            } finally {
                rollbackUnlessTerminated(holder);
            }
        }

        assertConflict(response, "FLT-007", "La unidad está siendo modificada por otra operación");
        assertEquals(0, unitsWithPlate("ZF0628"));
    }

    // ---------- los campos de cada tipo ----------------------------------------------

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "TRAILER|model|FH",
        "TRAILER|year|2019",
        "TRACTOR|trailerFamily|CAMACUNA",
        "ESCORT|trailerFamily|CAMACUNA",
        "TRACTOR|trailerFamily|''",
    })
    void create_aFieldThatIsNotOfTheKind_returns400Com001(String kind, String field, String value) {
        Map<String, Object> extra = new LinkedHashMap<>();
        if (kind.equals("TRAILER")) {
            extra.put("trailerFamily", "CAMACUNA");
        }
        extra.put(field, field.equals("year") ? Integer.valueOf(value) : value);

        create(adminToken(), body(kind, "ZF0629", extra)).statusCode(400).body("code", equalTo("COM-001"));
        assertEquals(0, unitsWithPlate("ZF0629"));
    }

    @Test
    void create_aTrailerWithoutFamily_returns400Com001() {
        create(adminToken(), body("TRAILER", "ZF0630", Map.of())).statusCode(400).body("code", equalTo("COM-001"));
        assertEquals(0, unitsWithPlate("ZF0630"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"CARRETA", "camacuna", " CAMACUNA", "", "PLATAFORMA\u0000"})
    void create_aFamilyOutOfTheList_returns400Flt005(String family) {
        create(adminToken(), body("TRAILER", "ZF0631", Map.of("trailerFamily", family))).statusCode(400)
            .body("code", equalTo("FLT-005"))
            .body("detail", equalTo("El tipo de carreta no está en la lista"));
        assertEquals(0, unitsWithPlate("ZF0631"));
    }

    @Test
    void create_eachFamilyOfTheList_isAccepted() {
        List<String> families = List.of("PLATAFORMA", "PLATAFORMA_EXTENSIBLE", "PLATAFORMA_CONTAINERA", "CAMABAJA",
            "CAMACUNA", "MODULAR");
        for (int i = 0; i < families.size(); i++) {
            create(adminToken(), body("TRAILER", "ZF064" + i, Map.of("trailerFamily", families.get(i))))
                .statusCode(201).body("trailerFamily", equalTo(families.get(i)));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"   ", ""})
    void create_aTrailerWithABlankModel_returns201WithoutModel(String model) {
        create(adminToken(), body("TRAILER", "ZF0632", Map.of("trailerFamily", "PLATAFORMA", "model", model)))
            .statusCode(201).body("model", nullValue());
    }

    // ---------- los textos ---------------------------------------------------------

    @ParameterizedTest
    @CsvSource({"TRACTOR, ZF0633", "TRAILER, ZF0634", "ESCORT, ZF0635"})
    void create_aBlankDescription_isStoredNull_inTheThreeKinds(String kind, String plate) {
        Map<String, Object> extra = new LinkedHashMap<>();
        if (kind.equals("TRAILER")) {
            extra.put("trailerFamily", "PLATAFORMA");
        }
        extra.put("detail", " \t\n ");
        extra.put("brand", "");

        int id = create(adminToken(), body(kind, plate, extra)).statusCode(201)
            .body("detail", nullValue()).body("brand", nullValue()).extract().jsonPath().getInt("id");
        assertEquals(plate + "|null|null|true|" + fixtures.adminId() + "|null|available",
            rowOf(tableOf(kind), "coalesce(detail, 'null') || '|' || coalesce(brand, 'null')", id));
    }

    @Test
    void create_textsOfUnicodeSpaces_areStoredNull() {
        int id = create(adminToken(), body("TRACTOR", "ZF0646", Map.of("detail", "\u00A0\u3000\u2029", "brand", "\u2007 \u2028",
            "model", "\u200B\uFEFF\u0085"))).statusCode(201)
            .body("detail", nullValue()).body("brand", nullValue()).body("model", nullValue())
            .extract().jsonPath().getInt("id");
        assertEquals("ZF0646|null|null|null|true|" + fixtures.adminId() + "|null|available",
            rowOf("public.tractors", "coalesce(detail, 'null') || '|' || coalesce(brand, 'null') || '|' "
                + "|| coalesce(model, 'null')", id));
        create(adminToken(), body("TRAILER", "ZF0647", Map.of("trailerFamily", "PLATAFORMA", "model", "\u200B",
            "detail", " \u00A0grúa\u3000\u202E"))).statusCode(201)
            .body("model", nullValue()).body("detail", equalTo("grúa"));
    }

    @Test
    void create_trimsTheTexts_andStoresThemAsTheyCame() {
        create(adminToken(), body("TRACTOR", "ZF0636", Map.of("brand", "  Volvo ", "model", " FH", "detail",
            " grúa  de brazo ")))
            .statusCode(201).body("brand", equalTo("Volvo")).body("model", equalTo("FH"))
            .body("detail", equalTo("grúa  de brazo"));
    }

    @Test
    void create_aDescriptionWithMarkup_isStoredAsText() {
        create(adminToken(), body("ESCORT", "ZF0637", Map.of("detail", "<img src=x onerror=alert(1)>")))
            .statusCode(201).body("detail", equalTo("<img src=x onerror=alert(1)>"));
    }

    @Test
    void create_aBrandAndAModelOf50_returns201() {
        create(adminToken(), body("ESCORT", "ZF0648", Map.of("brand", "b".repeat(50), "model", "m".repeat(50))))
            .statusCode(201).body("brand", equalTo("b".repeat(50))).body("model", equalTo("m".repeat(50)));
    }

    @Test
    void create_aDescriptionOf100_returns201() {
        create(adminToken(), body("TRAILER", "ZF0638", Map.of("trailerFamily", "CAMABAJA", "detail", "d".repeat(100))))
            .statusCode(201).body("detail", equalTo("d".repeat(100)));
    }

    /** El tope se mide sobre el texto tal como llega, antes de recortar. */
    @ParameterizedTest
    @CsvSource({"detail, 101, 0", "detail, 100, 1", "brand, 51, 0", "brand, 50, 1", "model, 51, 0", "model, 50, 1"})
    void create_aTextOverItsMaximum_returns400Com001(String field, int letters, int spaces) {
        create(adminToken(), body("TRACTOR", "ZF0639", Map.of(field, "x".repeat(letters) + " ".repeat(spaces))))
            .statusCode(400).body("code", equalTo("COM-001"))
            .body("errors[0].field", equalTo(field));
        assertEquals(0, unitsWithPlate("ZF0639"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"brand", "model", "detail"})
    void create_aTextWithTheNullCharacter_returns400Com001(String field) {
        create(adminToken(), body("TRACTOR", "ZF0639", Map.of(field, "brazo\u0000grua")))
            .statusCode(400).body("code", equalTo("COM-001")).body("errors[0].field", equalTo(field));
        assertEquals(0, unitsWithPlate("ZF0639"));
    }

    // ---------- el año -------------------------------------------------------------

    @Test
    void create_theYearsAtTheBorders_returns201() {
        int nextYear = Year.now(DateUtils.LIMA).getValue() + 1;
        create(adminToken(), body("TRACTOR", "ZF0650", Map.of("year", 1950))).statusCode(201)
            .body("year", equalTo(1950));
        create(adminToken(), body("ESCORT", "ZF0651", Map.of("year", nextYear))).statusCode(201)
            .body("year", equalTo(nextYear));
    }

    @Test
    void create_aYearOutOfRange_returns400Com001() {
        int afterNextYear = Year.now(DateUtils.LIMA).getValue() + 2;
        create(adminToken(), body("TRACTOR", "ZF0652", Map.of("year", 1949))).statusCode(400)
            .body("code", equalTo("COM-001"));
        create(adminToken(), body("ESCORT", "ZF0652", Map.of("year", afterNextYear))).statusCode(400)
            .body("code", equalTo("COM-001"));
        assertEquals(0, unitsWithPlate("ZF0652"));
    }

    // ---------- cuerpos que no llegan o no se leen -------------------------------------

    @ParameterizedTest
    @ValueSource(strings = {"", "null"})
    void create_withoutBody_returns400Com001(String requestBody) {
        given().header("Authorization", "Bearer " + adminToken()).contentType("application/json").body(requestBody)
            .when().post("/fleet-units").then().statusCode(400).body("code", equalTo("COM-001"));
    }

    @Test
    void create_withoutKind_returns400Com001() {
        Map<String, Object> request = body("TRACTOR", "ZF0653", Map.of());
        request.remove("kind");

        create(adminToken(), request).statusCode(400).body("code", equalTo("COM-001"));
        assertEquals(0, unitsWithPlate("ZF0653"));
    }

    /** El cuerpo no se puede leer: falla antes de la validacion, sin {@code Problem}. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"kind|CARRETA", "year|dos mil"})
    void create_anUnreadableBody_returns400WithoutProblem(String field, String value) {
        Map<String, Object> request = body("TRACTOR", "ZF0654", Map.of());
        request.put(field, value);

        create(adminToken(), request).statusCode(400).body("code", nullValue());
        assertEquals(0, unitsWithPlate("ZF0654"));
    }

    // ---------- el orden -----------------------------------------------------------

    @Test
    void create_aPlateOutOfShape_answersBeforeAnUnknownFamily() {
        create(adminToken(), body("TRAILER", "zf", Map.of("trailerFamily", "CARRETA")))
            .statusCode(400).body("code", equalTo("COM-001"));
        create(adminToken(), body("TRAILER", "ZFQAAA", Map.of("trailerFamily", "CARRETA")))
            .statusCode(400).body("code", equalTo("COM-001"));
    }

    @Test
    void create_aPlateOutOfShape_andAPlateWithoutADigit_sayWhy() {
        create(adminToken(), body("TRACTOR", "ZF061", Map.of())).statusCode(400)
            .body("detail", equalTo("La placa tiene que quedar en 6 letras o números, sin contar espacios ni el guion"));
        create(adminToken(), body("TRACTOR", "ZFQAAA", Map.of())).statusCode(400)
            .body("detail", equalTo("La placa tiene que llevar al menos un número"));
    }

    @Test
    void create_aFieldOfAnotherKind_answersBeforeAnUnknownFamily() {
        create(adminToken(), body("TRAILER", "ZF0655", Map.of("trailerFamily", "CARRETA", "year", 2019)))
            .statusCode(400).body("code", equalTo("COM-001"));
    }

    // ---------- quien escribe --------------------------------------------------------

    @ParameterizedTest
    @CsvSource({"general_manager, F656, ZF0656", "operations_manager, F657, ZF0657", "finance_manager, F658, ZF0658"})
    void create_eachOfTheFourRoles_returns201(String role, String suffix, String plate) {
        create(writer(role, suffix).token(), body("TRACTOR", plate, Map.of())).statusCode(201);
    }

    @Test
    void create_admin_returns201() {
        create(adminToken(), body("TRACTOR", "ZF0659", Map.of())).statusCode(201)
            .body("createdBy.id", equalTo(fixtures.adminId()));
    }

    /**
     * Con un cuerpo invalido: el 403 de un cargo de lectura va antes que la validacion. Sin eso, la
     * relectura de quien escribe lo dejaria en el mismo 403 y la lista de cargos no tendria red.
     */
    @ParameterizedTest
    @CsvSource({"warehouse_keeper, F660", "dispatcher, F661", "sales, F662"})
    void create_aReadOnlyRole_returns403Com003_beforeTheValidation_andWritesNothing(String role, String suffix) {
        Writer reader = writer(role, suffix);

        create(reader.token(), body("TRACTOR", "ZF0660", Map.of())).statusCode(403).body("code", equalTo("COM-003"));
        create(reader.token(), body("TRACTOR", "zf", Map.of())).statusCode(403).body("code", equalTo("COM-003"));
        assertEquals(0, unitsWithPlate("ZF0660"));
        assertEquals(0, countOf("SELECT count(*) FROM public.fleet_unit_audit_logs WHERE changed_by = ?1",
            reader.userId()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"driver", "escort", "assistant", "operator"})
    void create_aRoleOutsideTheSeven_returns403Com003(String role) {
        create(fabricateTokenForUser(fixtures.adminId(), "ztestfleet" + role, role), body("TRACTOR", "zf", Map.of()))
            .statusCode(403).body("code", equalTo("COM-003"));
    }

    @Test
    void create_withoutToken_returns401() {
        given().contentType("application/json").body(body("TRACTOR", "ZF0663", Map.of()))
            .when().post("/fleet-units").then().statusCode(401);
        assertEquals(0, unitsWithPlate("ZF0663"));
    }

    /** El token vale hasta que vence; quien escribe se relee de la base antes de escribir. */
    @ParameterizedTest
    @CsvSource({"trabajador, F664", "cuenta, F665", "cargo, F666"})
    void create_aWriterNoLongerEnabled_returns403Com003_andWritesNothing(String what, String suffix) {
        Writer writer = writer("general_manager", suffix);
        disable(writer, what);

        create(writer.token(), body("TRACTOR", "ZF0664", Map.of())).statusCode(403)
            .body("code", equalTo("COM-003"));
        assertEquals(0, unitsWithPlate("ZF0664"));
    }

    @Test
    void create_aWriterNoLongerEnabled_answersAfterTheBodyAndBeforeTheTakenPlate() {
        Writer writer = writer("general_manager", "F667");
        disable(writer, "trabajador");
        seed("tractor", "ZF0667", true);

        create(writer.token(), body("TRACTOR", "zf", Map.of())).statusCode(400).body("code", equalTo("COM-001"));
        create(writer.token(), body("TRACTOR", "ZFQAAA", Map.of())).statusCode(400).body("code", equalTo("COM-001"));
        create(writer.token(), body("TRACTOR", "ZF0668", Map.of("year", Year.now(DateUtils.LIMA).getValue() + 2)))
            .statusCode(400).body("code", equalTo("COM-001"));
        create(writer.token(), body("TRAILER", "ZF0668", Map.of("trailerFamily", "CARRETA"))).statusCode(400)
            .body("code", equalTo("FLT-005"));
        create(writer.token(), body("TRACTOR", "ZF0667", Map.of())).statusCode(403).body("code", equalTo("COM-003"));
    }

    // ---------- cabeceras --------------------------------------------------------------

    @Test
    void create_isNotStored() {
        create(adminToken(), body("TRACTOR", "ZF0669", Map.of())).statusCode(201)
            .header("Cache-Control", "no-store").header("Vary", "Authorization")
            .header("Location", nullValue());
    }

    @Test
    void create_anError_isNotMarkedAsNotStored() {
        Response response = create(adminToken(), body("TRACTOR", "zf", Map.of())).extract().response();

        assertEquals(400, response.statusCode());
        assertNotSent(response, "Cache-Control", "Vary");
    }

    // ---------- fixtures ---------------------------------------------------------------

    private record Writer(int userId, int workerId, String token) {}

    /**
     * Una cuenta de prueba cuyo id no es el de su trabajador: en una base recien creada las dos
     * secuencias pueden ir a la par, y entonces escribir una columna por la otra no se notaria.
     */
    private Writer writer(String role, String suffix) {
        int worker = fixtures.seedWorker("ZTESTA" + suffix, "Actor", role.replace('_', ' '), role, true);
        if (nextUserId() == worker) {
            worker = fixtures.seedWorker("ZTESTA" + suffix + "B", "Actor", role.replace('_', ' '), role, true);
        }
        String username = "ztestuser" + suffix.toLowerCase();
        int userId = fixtures.seedUserFor(worker, username, role);
        assertNotEquals(userId, worker);
        return new Writer(userId, worker, fabricateTokenForUser(userId, username, role));
    }

    private void disable(Writer writer, String what) {
        switch (what) {
            case "trabajador" -> fixtures.setWorkerActive(writer.workerId(), false);
            case "cuenta" -> fixtures.setUserActive(writer.userId(), false);
            case "cargo" -> fixtures.setUserRole(writer.userId(), "sales");
            default -> throw new IllegalArgumentException(what);
        }
    }

    private long nextUserId() {
        return QuarkusTransaction.requiringNew().call(() -> ((Number) entityManager.createNativeQuery(
                "SELECT CASE WHEN is_called THEN last_value + 1 ELSE last_value END FROM public.users_id_seq")
            .getSingleResult()).longValue());
    }

    private static Map<String, Object> body(String kind, String plate, Map<String, Object> extra) {
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("kind", kind);
        request.put("plate", plate);
        request.putAll(extra);
        return request;
    }

    private ValidatableResponse create(String token, Map<String, Object> request) {
        return given().header("Authorization", "Bearer " + token).contentType("application/json").body(request)
            .when().post("/fleet-units").then();
    }

    private void seed(String kind, String plate, boolean isActive) {
        switch (kind) {
            case "tractor" -> fixtures.seedTractor(plate, isActive);
            case "trailer" -> fixtures.seedTrailer(plate, isActive);
            case "escort" -> fixtures.seedEscortVehicle(plate, isActive);
            default -> throw new IllegalArgumentException(kind);
        }
    }

    private static String tableOf(String kind) {
        return switch (kind) {
            case "TRACTOR" -> "public.tractors";
            case "TRAILER" -> "public.trailers";
            default -> "public.escort_vehicles";
        };
    }

    private static void assertConflict(Response response, String code, String detail) {
        assertEquals(409, response.statusCode());
        assertEquals(List.of(code, detail), List.of(response.jsonPath().getString("code"),
            response.jsonPath().getString("detail")));
    }

    private String rowOf(String table, String data, int id) {
        return QuarkusTransaction.requiringNew().call(() -> (String) entityManager.createNativeQuery(
                "SELECT unit.plate || '|' || " + data + " || '|' || unit.is_active || '|' || "
                    + "coalesce(unit.created_by::text, 'null') || '|' || coalesce(unit.updated_by::text, 'null') "
                    + "|| '|' || lower(status.name) FROM " + table + " unit "
                    + "JOIN public.resource_statuses status ON status.id = unit.status_id WHERE unit.id = ?1")
            .setParameter(1, id).getSingleResult());
    }

    @SuppressWarnings("unchecked")
    private List<String> trailOf(String column, int id) {
        return QuarkusTransaction.requiringNew().call(() -> entityManager.createNativeQuery(
                "SELECT change_type || '|' || field_name || '|' || field_label || '|' || coalesce(old_value, 'null') "
                    + "|| '|' || new_value || '|' || coalesce(reason, 'null') || '|' || changed_by "
                    + "FROM public.fleet_unit_audit_logs WHERE " + column + " = ?1 ORDER BY id")
            .setParameter(1, id).getResultList());
    }

    private int unitsWithPlate(String plate) {
        return countOf("SELECT (SELECT count(*) FROM public.tractors WHERE plate = ?1) "
            + "+ (SELECT count(*) FROM public.trailers WHERE plate = ?1) "
            + "+ (SELECT count(*) FROM public.escort_vehicles WHERE plate = ?1)", plate);
    }

    private int countOf(String sql, Object parameter) {
        return QuarkusTransaction.requiringNew().call(() -> ((Number) entityManager.createNativeQuery(sql)
            .setParameter(1, parameter).getSingleResult()).intValue());
    }

    /** Una placa que la limpieza por rango no alcanza: solo la guarda una version rota de la normalizacion. */
    private void deleteStrayPlate() {
        entityManager.createNativeQuery("DELETE FROM public.fleet_unit_audit_logs WHERE tractor_id IN "
            + "(SELECT id FROM public.tractors WHERE plate = 'ZF061I')").executeUpdate();
        entityManager.createNativeQuery("DELETE FROM public.tractors WHERE plate = 'ZF061I'").executeUpdate();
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
