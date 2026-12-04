package com.scaramutti.tms.fleet;

import com.scaramutti.tms.shared.util.DateUtils;
import com.scaramutti.tms.support.HermeticTestData;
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
import org.junit.jupiter.api.BeforeEach;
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
 * PUT /fleet-units/{kind}/{id}. Hermetico: las placas son del rango de prueba, salvo el codigo de seis
 * letras de una unidad sin placa oficial, que se borra por su id. Donde importa quien escribe, es una
 * cuenta de prueba con un id que no es el de su trabajador.
 */
@QuarkusTest
class FleetUnitUpdateResourceTest {

    private static final String CODE = "ZFQAAD";

    @Inject WarehouseTestData fixtures;
    @Inject HermeticTestData hermeticFixtures;
    @Inject TestWriters testWriters;
    @Inject EntityManager entityManager;
    @Inject DataSource dataSource;

    /** El residuo de una corrida cortada: el codigo no entra en el barrido por patron. */
    @BeforeEach
    void deleteTheCodeLeftByACutRun() {
        QuarkusTransaction.requiringNew().run(() -> {
            entityManager.createNativeQuery("DELETE FROM public.fleet_unit_audit_logs WHERE trailer_id IN "
                + "(SELECT id FROM public.trailers WHERE plate = ?1)").setParameter(1, CODE).executeUpdate();
            entityManager.createNativeQuery("DELETE FROM public.trailers WHERE plate = ?1").setParameter(1, CODE)
                .executeUpdate();
        });
    }

    @AfterEach
    void cleanupFixtures() {
        QuarkusTransaction.requiringNew().run(() -> fixtures.deleteTestFleet());
        fixtures.deleteTestWorkerDependents();
        QuarkusTransaction.requiringNew().run(() -> fixtures.deleteTestWorkers());
        hermeticFixtures.cleanup();
    }

    // ---------- cada dato cambia, se escribe y deja su fila ---------------------------------

    @Test
    void update_aTractor_writesEveryField_andLeavesOneRowPerField() {
        int id = fixtures.seedTractor("ZF0701", "Volvo", "FH", 2015, "brazo grúa");
        String updatedAtBefore = updatedAtOf("public.tractors", id);
        Writer writer = testWriters.writer("general_manager", "F701");

        JsonPath unit = update(writer.token(), "TRACTOR", id, body("ZF0701", Map.of("brand", "Scania", "model", "R450",
            "year", 2020, "detail", "cama larga"))).statusCode(200).extract().jsonPath();

        assertEquals(List.of("Scania", "R450", 2020, "cama larga"), Arrays.asList(unit.get("brand"),
            unit.get("model"), unit.get("year"), unit.get("detail")));
        assertEquals(writer.userId(), unit.getInt("updatedBy.id"));
        assertNotEquals(updatedAtBefore, updatedAtOf("public.tractors", id));
        assertNotEquals(unit.getString("createdAt"), unit.getString("updatedAt"));
        assertEquals("ZF0701|Scania|R450|2020|cama larga|true|null|" + writer.userId() + "|available",
            rowOf("public.tractors", "brand || '|' || model || '|' || year || '|' || detail", id));
        assertEquals(List.of(
            "FIELD_EDIT|brand|Marca|Volvo|Scania|null|" + writer.userId(),
            "FIELD_EDIT|model|Modelo|FH|R450|null|" + writer.userId(),
            "FIELD_EDIT|year|Año|2015|2020|null|" + writer.userId(),
            "FIELD_EDIT|detail|Descripción|brazo grúa|cama larga|null|" + writer.userId()), trailOf("tractor_id", id));
    }

    @Test
    void update_anEscort_writesEveryField_andLeavesOneRowPerField() {
        int id = fixtures.seedEscortVehicle("ZF0702", "Toyota", "Hilux", 2018, "con baliza");
        Writer writer = testWriters.writer("finance_manager", "F702");

        update(writer.token(), "ESCORT", id, body("ZF0702", Map.of("brand", "Nissan", "model", "Frontier", "year", 2022,
            "detail", "con radio"))).statusCode(200);

        assertEquals("ZF0702|Nissan|Frontier|2022|con radio|true|null|" + writer.userId() + "|available",
            rowOf("public.escort_vehicles", "brand || '|' || model || '|' || year || '|' || detail", id));
        assertEquals(List.of(
            "FIELD_EDIT|brand|Marca|Toyota|Nissan|null|" + writer.userId(),
            "FIELD_EDIT|model|Modelo|Hilux|Frontier|null|" + writer.userId(),
            "FIELD_EDIT|year|Año|2018|2022|null|" + writer.userId(),
            "FIELD_EDIT|detail|Descripción|con baliza|con radio|null|" + writer.userId()), trailOf("escort_vehicle_id", id));
    }

    @Test
    void update_aTrailer_writesItsFamilyBrandAndDescription_andLeavesOneRowPerField() {
        int id = fixtures.seedTrailer("ZF0703", "CAMACUNA", "c/ motor 45", "Randon");
        Writer writer = testWriters.writer("operations_manager", "F703");

        JsonPath unit = update(writer.token(), "TRAILER", id, body("ZF0703", Map.of("trailerFamily", "CAMABAJA",
            "brand", "Facchini", "detail", "palote"))).statusCode(200).extract().jsonPath();

        assertEquals(List.of("CAMABAJA", "Facchini", "palote"), Arrays.asList(unit.get("trailerFamily"),
            unit.get("brand"), unit.get("detail")));
        assertEquals("ZF0703|CAMABAJA|Facchini|palote|true|null|" + writer.userId() + "|available",
            rowOf("public.trailers", "family || '|' || brand || '|' || detail", id));
        assertEquals(List.of(
            "FIELD_EDIT|brand|Marca|Randon|Facchini|null|" + writer.userId(),
            "FIELD_EDIT|family|Tipo de carreta|CAMACUNA|CAMABAJA|null|" + writer.userId(),
            "FIELD_EDIT|detail|Descripción|c/ motor 45|palote|null|" + writer.userId()), trailOf("trailer_id", id));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "TRACTOR|brand|Scania|brand|Marca|Volvo|Scania",
        "TRACTOR|model|R450|model|Modelo|FH|R450",
        "TRACTOR|year|2020|year|Año|2015|2020",
        "TRACTOR|detail|cama larga|detail|Descripción|brazo grúa|cama larga",
        "TRAILER|trailerFamily|MODULAR|family|Tipo de carreta|CAMACUNA|MODULAR",
        "TRAILER|brand|Facchini|brand|Marca|Randon|Facchini",
        "TRAILER|detail|palote|detail|Descripción|c/ motor 45|palote",
    })
    void update_oneField_leavesOnlyItsRow(String kind, String field, String value, String column, String label,
            String before, String after) {
        boolean trailer = kind.equals("TRAILER");
        int id = trailer ? fixtures.seedTrailer("ZF0704", "CAMACUNA", "c/ motor 45", "Randon")
            : fixtures.seedTractor("ZF0704", "Volvo", "FH", 2015, "brazo grúa");
        Map<String, Object> request = trailer
            ? body("ZF0704", Map.of("trailerFamily", "CAMACUNA", "brand", "Randon", "detail", "c/ motor 45"))
            : body("ZF0704", Map.of("brand", "Volvo", "model", "FH", "year", 2015, "detail", "brazo grúa"));
        request.put(field, field.equals("year") ? Integer.valueOf(value) : value);

        update(adminToken(), kind, id, request).statusCode(200);

        assertEquals(List.of("FIELD_EDIT|" + column + "|" + label + "|" + before + "|" + after + "|null|"
            + fixtures.adminId()), trailOf(trailer ? "trailer_id" : "tractor_id", id));
    }

    @ParameterizedTest
    @CsvSource({"TRACTOR, public.tractors", "ESCORT, public.escort_vehicles"})
    void update_theOptionalsThatDoNotCome_areEmptied(String kind, String table) {
        int id = kind.equals("TRACTOR") ? fixtures.seedTractor("ZF0705", "Volvo", "FH", 2015, "brazo grúa")
            : fixtures.seedEscortVehicle("ZF0705", "Volvo", "FH", 2015, "brazo grúa");

        update(adminToken(), kind, id, body("ZF0705", Map.of())).statusCode(200)
            .body("brand", nullValue()).body("model", nullValue()).body("year", nullValue()).body("detail", nullValue());

        assertEquals("ZF0705|null|null|null|null|true|null|" + fixtures.adminId() + "|available",
            rowOf(table, "coalesce(brand, 'null') || '|' || coalesce(model, 'null') || '|' "
                + "|| coalesce(year::text, 'null') || '|' || coalesce(detail, 'null')", id));
        assertEquals(List.of(
            "FIELD_EDIT|brand|Marca|Volvo|null|null|" + fixtures.adminId(),
            "FIELD_EDIT|model|Modelo|FH|null|null|" + fixtures.adminId(),
            "FIELD_EDIT|year|Año|2015|null|null|" + fixtures.adminId(),
            "FIELD_EDIT|detail|Descripción|brazo grúa|null|null|" + fixtures.adminId()), trailOf(columnOf(kind), id));
    }

    @Test
    void update_theOptionalsThatDoNotCome_areEmptied_inATrailer() {
        int id = fixtures.seedTrailer("ZF0775", "CAMACUNA", "c/ motor 45", "Randon");

        update(adminToken(), "TRAILER", id, body("ZF0775", Map.of("trailerFamily", "CAMACUNA"))).statusCode(200)
            .body("brand", nullValue()).body("detail", nullValue());

        assertEquals("ZF0775|null|null|true|null|" + fixtures.adminId() + "|available",
            rowOf("public.trailers", "coalesce(brand, 'null') || '|' || coalesce(detail, 'null')", id));
        assertEquals(List.of(
            "FIELD_EDIT|brand|Marca|Randon|null|null|" + fixtures.adminId(),
            "FIELD_EDIT|detail|Descripción|c/ motor 45|null|null|" + fixtures.adminId()), trailOf("trailer_id", id));
    }

    @ParameterizedTest
    @CsvSource({"TRACTOR, tractor_id", "TRAILER, trailer_id", "ESCORT, escort_vehicle_id"})
    void update_aBlankDescription_isStoredNull_andLeavesItsRow(String kind, String column) {
        int id = seedWithDetail(kind, "ZF0706", "con baliza");
        Map<String, Object> extra = new LinkedHashMap<>();
        if (kind.equals("TRAILER")) {
            extra.put("trailerFamily", "PLATAFORMA");
        }
        extra.put("detail", " \t\n\u3000");

        update(adminToken(), kind, id, body("ZF0706", extra)).statusCode(200).body("detail", nullValue());

        assertEquals(List.of("FIELD_EDIT|detail|Descripción|con baliza|null|null|" + fixtures.adminId()),
            trailOf(column, id));
    }

    @Test
    void update_trimsTheTexts_soTheSameTextWithSpacesIsNoChange() {
        int id = fixtures.seedTractor("ZF0707", "Volvo", "FH", 2015, "brazo grúa");

        update(adminToken(), "TRACTOR", id, body("ZF0707", Map.of("brand", " Volvo\u00A0", "model", "FH ",
            "year", 2015, "detail", "\u200Bbrazo grúa "))).statusCode(200);

        assertEquals(List.of(), trailOf("tractor_id", id));
    }

    /** "VOLVO" y "Volvo" son dos textos: quien lo escribio pidio el cambio y el rastro lo muestra. */
    @Test
    void update_aChangeOfCase_isAChange() {
        int id = fixtures.seedTractor("ZF0708", "Volvo", null, null, null);

        update(adminToken(), "TRACTOR", id, body("ZF0708", Map.of("brand", "VOLVO"))).statusCode(200);

        assertEquals(List.of("FIELD_EDIT|brand|Marca|Volvo|VOLVO|null|" + fixtures.adminId()),
            trailOf("tractor_id", id));
    }

    // ---------- sin cambios -------------------------------------------------------------

    @Test
    void update_withoutChanges_returns200_withoutRows_andWithoutMovingTheAuthorship() {
        int id = fixtures.seedTrailer("ZF0709", "CAMACUNA", "c/ motor 45", "Randon");
        String updatedAtBefore = updatedAtOf("public.trailers", id);
        Writer writer = testWriters.writer("general_manager", "F709");

        JsonPath unit = update(writer.token(), "TRAILER", id, body("zf-0709", Map.of("trailerFamily", "CAMACUNA",
            "brand", "Randon", "detail", "c/ motor 45", "plateChangeReason", "nada cambia")))
            .statusCode(200).extract().jsonPath();

        assertEquals(Arrays.asList("ZF0709", null), Arrays.asList(unit.get("plate"), unit.get("updatedBy")));
        assertEquals(unit.getString("createdAt"), unit.getString("updatedAt"));
        assertEquals("ZF0709|CAMACUNA|true|null|null|available", rowOf("public.trailers", "family", id));
        assertEquals(updatedAtBefore, updatedAtOf("public.trailers", id));
        assertEquals(List.of(), trailOf("trailer_id", id));
    }

    // ---------- el cambio de placa --------------------------------------------------------

    @Test
    void update_changingThePlateWithAReason_leavesOneRowWithBothPlatesTheReasonAndTheAuthor() {
        int id = fixtures.seedTractor("ZF0710", "Volvo", null, null, null);
        Writer writer = testWriters.writer("operations_manager", "F710");

        update(writer.token(), "TRACTOR", id, body("zf-0711", Map.of("brand", "Volvo",
            "plateChangeReason", "  se corrigio la tarjeta  "))).statusCode(200)
            .body("plate", equalTo("ZF0711")).body("hasOfficialPlate", equalTo(true))
            .body("updatedBy.id", equalTo(writer.userId()));

        assertEquals("ZF0711|Volvo|true|null|" + writer.userId() + "|available",
            rowOf("public.tractors", "brand", id));
        assertEquals(List.of("PLATE_CHANGED|plate|Placa|ZF0710|ZF0711|se corrigio la tarjeta|" + writer.userId()),
            trailOf("tractor_id", id));
    }

    @Test
    void update_changingThePlateAndAField_leavesTheirTwoRows() {
        int id = fixtures.seedEscortVehicle("ZF0712", "Toyota", null, null, null);

        update(adminToken(), "ESCORT", id, body("ZF0713", Map.of("brand", "Nissan", "plateChangeReason", "placa nueva")))
            .statusCode(200);

        assertEquals("ZF0713|Nissan|true|null|" + fixtures.adminId() + "|available",
            rowOf("public.escort_vehicles", "brand", id));
        assertEquals(List.of(
            "PLATE_CHANGED|plate|Placa|ZF0712|ZF0713|placa nueva|" + fixtures.adminId(),
            "FIELD_EDIT|brand|Marca|Toyota|Nissan|null|" + fixtures.adminId()), trailOf("escort_vehicle_id", id));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "ab", "  ab  ", "\t", "\u3000ab\u200B"})
    void update_changingThePlateWithoutAReasonOfThree_returns400Flt003_andWritesNothing(String reason) {
        int id = fixtures.seedTrailer("ZF0714", "CAMACUNA", null, null);

        update(adminToken(), "TRAILER", id, body("ZF0715", Map.of("trailerFamily", "CAMABAJA", "plateChangeReason",
            reason))).statusCode(400).body("code", equalTo("FLT-003"))
            .body("detail", equalTo("Cambiar la placa exige un motivo de al menos 3 caracteres"));

        assertEquals("ZF0714|CAMACUNA|true|null|null|available", rowOf("public.trailers", "family", id));
        assertEquals(List.of(), trailOf("trailer_id", id));
    }

    @Test
    void update_changingThePlateWithoutReason_returns400Flt003() {
        int id = fixtures.seedTractor("ZF0716", null, null, null, null);

        update(adminToken(), "TRACTOR", id, body("ZF0717", Map.of())).statusCode(400).body("code", equalTo("FLT-003"));
        assertEquals(0, unitsWithPlate("ZF0717"));
    }

    @Test
    void update_aReasonOfThree_isEnough() {
        int id = fixtures.seedTractor("ZF0718", null, null, null, null);

        update(adminToken(), "TRACTOR", id, body("ZF0719", Map.of("plateChangeReason", "abc"))).statusCode(200)
            .body("plate", equalTo("ZF0719"));
    }

    /** El tope del motivo se mide en el cuerpo, aunque la placa no cambie y el motivo se ignore. */
    @Test
    void update_aReasonOver200_returns400Com001_evenWithoutAPlateChange() {
        int id = fixtures.seedTractor("ZF0720", null, null, null, null);

        update(adminToken(), "TRACTOR", id, body("ZF0720", Map.of("plateChangeReason", "m".repeat(201))))
            .statusCode(400).body("code", equalTo("COM-001")).body("errors[0].field", equalTo("plateChangeReason"));
        update(adminToken(), "TRACTOR", id, body("ZF0721", Map.of("plateChangeReason", "m".repeat(200))))
            .statusCode(200);
        assertEquals(List.of("PLATE_CHANGED|plate|Placa|ZF0720|ZF0721|" + "m".repeat(200) + "|" + fixtures.adminId()),
            trailOf("tractor_id", id));
    }

    @Test
    void update_aReasonWithTheNullCharacter_returns400Com001() {
        int id = fixtures.seedTractor("ZF0722", null, null, null, null);

        update(adminToken(), "TRACTOR", id, body("ZF0723", Map.of("plateChangeReason", "placa\u0000nueva")))
            .statusCode(400).body("code", equalTo("COM-001")).body("errors[0].field", equalTo("plateChangeReason"));
        assertEquals(0, unitsWithPlate("ZF0723"));
    }

    @ParameterizedTest
    @CsvSource({
        "tractor, TRACTOR, tractor, true",
        "trailer, TRACTOR, tractor, true",
        "escort,  TRAILER, trailer, true",
        "tractor, ESCORT,  escort,  false",
    })
    void update_aPlateThatAnotherUnitHas_returns409Flt002_andWritesNothing(String existing, String kind,
            String edited, boolean otherIsActive) {
        seed(existing, "ZF0724", otherIsActive);
        int id = seed(edited, "ZF0725", true);
        Map<String, Object> extra = new LinkedHashMap<>(Map.of("plateChangeReason", "placa repetida", "brand", "Volvo"));
        if (kind.equals("TRAILER")) {
            extra.put("trailerFamily", "PLATAFORMA");
        }

        Response response = update(adminToken(), kind, id, body("ZF0724", extra)).extract().response();

        assertConflict(response, "FLT-002", "Ya existe una unidad con esa placa");
        assertEquals(1, unitsWithPlate("ZF0724"));
        assertEquals(1, unitsWithPlate("ZF0725"));
        assertEquals(List.of(), trailOf(columnOf(kind), id));
    }

    // ---------- la unidad sin placa oficial --------------------------------------------------

    @Test
    void update_aUnitWithoutOfficialPlate_sendingItsCode_isEditedWithoutReasonNorDigit() {
        int id = fixtures.seedTrailer(CODE, "MODULAR", null, null);

        update(adminToken(), "TRAILER", id, body("zfq-aad", Map.of("trailerFamily", "MODULAR", "brand", "Goldhofer")))
            .statusCode(200).body("plate", equalTo(CODE)).body("hasOfficialPlate", equalTo(false))
            .body("brand", equalTo("Goldhofer"));

        assertEquals(List.of("FIELD_EDIT|brand|Marca|null|Goldhofer|null|" + fixtures.adminId()),
            trailOf("trailer_id", id));
    }

    @Test
    void update_aUnitWithoutOfficialPlate_receivesItsPlate_withOneRow() {
        int id = fixtures.seedTrailer(CODE, "MODULAR", null, null);

        update(adminToken(), "TRAILER", id, body("ZF0726", Map.of("trailerFamily", "MODULAR",
            "plateChangeReason", "Llegó la placa del trámite"))).statusCode(200)
            .body("plate", equalTo("ZF0726")).body("hasOfficialPlate", equalTo(true));

        assertEquals(List.of("PLATE_CHANGED|plate|Placa|" + CODE + "|ZF0726|Llegó la placa del trámite|"
            + fixtures.adminId()), trailOf("trailer_id", id));
    }

    /** Sin camino inverso: un codigo nuevo sin digitos es una placa sin digito, con motivo o sin el. */
    @ParameterizedTest
    @ValueSource(strings = {"", "otro codigo"})
    void update_aUnitWithoutOfficialPlate_toAnotherCodeWithoutDigits_returns400Com001(String reason) {
        int id = fixtures.seedTrailer(CODE, "MODULAR", null, null);

        update(adminToken(), "TRAILER", id, body("ZFQAAB", Map.of("trailerFamily", "MODULAR",
            "plateChangeReason", reason))).statusCode(400).body("code", equalTo("COM-001"))
            .body("detail", equalTo("La placa tiene que llevar al menos un número"));

        assertEquals(CODE + "|MODULAR|true|null|null|available", rowOf("public.trailers", "family", id));
    }

    @Test
    void update_aPlateWithoutDigits_onAUnitWithAPlate_returns400Com001() {
        int id = fixtures.seedTractor("ZF0727", null, null, null, null);

        update(adminToken(), "TRACTOR", id, body("ZFQAAC", Map.of("plateChangeReason", "sin placa")))
            .statusCode(400).body("code", equalTo("COM-001"));
        assertEquals(0, unitsWithPlate("ZFQAAC"));
    }

    // ---------- la placa y los campos de cada tipo ------------------------------------------

    @ParameterizedTest
    @ValueSource(strings = {"ZF072", "ZF07280", "ZF.728", "", "ZF0728ZF0728ZF0728ZF0"})
    void update_aPlateOutOfShape_returns400Com001(String plate) {
        int id = fixtures.seedTractor("ZF0728", null, null, null, null);

        update(adminToken(), "TRACTOR", id, body(plate, Map.of("plateChangeReason", "otra forma")))
            .statusCode(400).body("code", equalTo("COM-001"));
        assertEquals("ZF0728|null|true|null|null|available", rowOf("public.tractors", "coalesce(brand, 'null')", id));
    }

    @Test
    void update_withoutAPlate_returns400Com001() {
        int id = fixtures.seedTractor("ZF0729", null, null, null, null);
        Map<String, Object> request = body("ZF0729", Map.of("brand", "Volvo"));
        request.remove("plate");

        update(adminToken(), "TRACTOR", id, request).statusCode(400).body("code", equalTo("COM-001"));
        assertEquals(List.of(), trailOf("tractor_id", id));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "TRAILER|model|FH",
        "TRAILER|year|2019",
        "TRACTOR|trailerFamily|CAMACUNA",
        "ESCORT|trailerFamily|CAMACUNA",
    })
    void update_aFieldThatIsNotOfTheKind_returns400Com001(String kind, String field, String value) {
        int id = seed(kind.toLowerCase(), "ZF0730", true);
        Map<String, Object> extra = new LinkedHashMap<>();
        if (kind.equals("TRAILER")) {
            extra.put("trailerFamily", "CAMACUNA");
        }
        extra.put(field, field.equals("year") ? Integer.valueOf(value) : value);

        update(adminToken(), kind, id, body("ZF0730", extra)).statusCode(400).body("code", equalTo("COM-001"));
        assertEquals(List.of(), trailOf(columnOf(kind), id));
    }

    @Test
    void update_aTrailerWithoutFamily_returns400Com001() {
        int id = fixtures.seedTrailer("ZF0731", "CAMACUNA", null, null);

        update(adminToken(), "TRAILER", id, body("ZF0731", Map.of())).statusCode(400).body("code", equalTo("COM-001"));
        assertEquals("ZF0731|CAMACUNA|true|null|null|available", rowOf("public.trailers", "family", id));
    }

    @ParameterizedTest
    @ValueSource(strings = {"CARRETA", "camacuna", ""})
    void update_aFamilyOutOfTheList_returns400Flt005(String family) {
        int id = fixtures.seedTrailer("ZF0732", "CAMACUNA", null, null);

        update(adminToken(), "TRAILER", id, body("ZF0732", Map.of("trailerFamily", family))).statusCode(400)
            .body("code", equalTo("FLT-005"));
        assertEquals("ZF0732|CAMACUNA|true|null|null|available", rowOf("public.trailers", "family", id));
    }

    @Test
    void update_theYears_atAndOutOfTheBorders() {
        int id = fixtures.seedTractor("ZF0733", null, null, null, null);
        int nextYear = Year.now(DateUtils.LIMA).getValue() + 1;

        update(adminToken(), "TRACTOR", id, body("ZF0733", Map.of("year", 1950))).statusCode(200)
            .body("year", equalTo(1950));
        update(adminToken(), "TRACTOR", id, body("ZF0733", Map.of("year", nextYear))).statusCode(200)
            .body("year", equalTo(nextYear));
        update(adminToken(), "TRACTOR", id, body("ZF0733", Map.of("year", 1949))).statusCode(400)
            .body("code", equalTo("COM-001"));
        update(adminToken(), "TRACTOR", id, body("ZF0733", Map.of("year", nextYear + 1))).statusCode(400)
            .body("code", equalTo("COM-001"));
    }

    @ParameterizedTest
    @CsvSource({"detail, 101", "brand, 51", "model, 51"})
    void update_aTextOverItsMaximum_returns400Com001(String field, int letters) {
        int id = fixtures.seedTractor("ZF0734", null, null, null, null);

        update(adminToken(), "TRACTOR", id, body("ZF0734", Map.of(field, "x".repeat(letters)))).statusCode(400)
            .body("code", equalTo("COM-001")).body("errors[0].field", equalTo(field));
    }

    @ParameterizedTest
    @ValueSource(strings = {"brand", "model", "detail"})
    void update_aTextWithTheNullCharacter_returns400Com001(String field) {
        int id = fixtures.seedTractor("ZF0735", null, null, null, null);

        update(adminToken(), "TRACTOR", id, body("ZF0735", Map.of(field, "brazo\u0000grua"))).statusCode(400)
            .body("code", equalTo("COM-001")).body("errors[0].field", equalTo(field));
    }

    // ---------- lo que la edicion no toca ------------------------------------------------------

    @Test
    void update_aDeactivatedUnit_isEdited_andStaysDeactivated() {
        int id = fixtures.seedTrailer("ZF0736", "CAMACUNA", null, null, false);

        update(adminToken(), "TRAILER", id, body("ZF0736", Map.of("trailerFamily", "CAMABAJA"))).statusCode(200)
            .body("isActive", equalTo(false)).body("trailerFamily", equalTo("CAMABAJA"));
        assertEquals("ZF0736|CAMABAJA|false|null|" + fixtures.adminId() + "|available",
            rowOf("public.trailers", "family", id));
    }

    @Test
    void update_theAvailabilityAndTheServerFields_areNotTouched() {
        int id = fixtures.seedTractor("ZF0737", true, "Volvo", null, WarehouseTestData.STATUS_MAINTENANCE);
        Map<String, Object> extra = new LinkedHashMap<>();
        extra.put("brand", "Scania");
        extra.put("isActive", false);
        extra.put("hasOfficialPlate", false);
        extra.put("status", "AVAILABLE");
        extra.put("createdBy", fixtures.adminId());
        extra.put("updatedBy", Integer.MAX_VALUE);
        extra.put("id", Integer.MAX_VALUE);
        extra.put("kind", "TRAILER");
        extra.put("deactivationReason", "vendida");

        update(adminToken(), "TRACTOR", id, body("ZF0737", extra)).statusCode(200)
            .body("id", equalTo(id)).body("updatedBy.id", equalTo(fixtures.adminId())).body("kind", equalTo("TRACTOR")).body("isActive", equalTo(true)).body("hasOfficialPlate", equalTo(true))
            .body("createdBy", nullValue()).body("deactivationReason", nullValue());

        assertEquals("ZF0737|Scania|true|null|" + fixtures.adminId() + "|maintenance",
            rowOf("public.tractors", "brand", id));
    }

    @Test
    void update_theEditedUnit_isReadByTheListAndItsDetail() {
        int id = fixtures.seedTrailer("ZF0738", "CAMACUNA", null, null);

        update(adminToken(), "TRAILER", id, body("ZF0739", Map.of("trailerFamily", "MODULAR",
            "plateChangeReason", "placa corregida"))).statusCode(200);

        given().header("Authorization", "Bearer " + adminToken()).when().get("/fleet-units?kind=TRAILER")
            .then().statusCode(200).body("plate", hasItem("ZF0739"));
        given().header("Authorization", "Bearer " + adminToken()).when().get("/fleet-units/TRAILER/" + id)
            .then().statusCode(200).body("plate", equalTo("ZF0739")).body("trailerFamily", equalTo("MODULAR"));
    }

    /** Tambien las claves que vienen nulas: la respuesta es la ficha publicada. */
    @Test
    void update_responseKeys_areTheOnesOfTheDetailInThePublishedContract() {
        int id = fixtures.seedEscortVehicle("ZF0740", null, null, null, null);

        Map<String, Object> unit = update(adminToken(), "ESCORT", id, body("ZF0740", Map.of())).statusCode(200)
            .extract().jsonPath().getMap("");
        Map<String, Object> published = given().basePath("/").when().get("/openapi?format=json")
            .then().statusCode(200).extract().jsonPath()
            .getMap("components.schemas.FleetUnitDetailResponse.properties");

        assertEquals(published.keySet(), unit.keySet());
    }

    // ---------- la unidad que no existe y la ruta mal formada ---------------------------------

    @ParameterizedTest
    @CsvSource({"TRACTOR, 2147483647", "TRAILER, 0", "ESCORT, -1"})
    void update_aUnitThatDoesNotExist_returns404Flt001(String kind, int id) {
        Map<String, Object> extra = kind.equals("TRAILER") ? Map.of("trailerFamily", "CAMACUNA") : Map.of();

        update(adminToken(), kind, id, body("ZF0741", extra)).statusCode(404).body("code", equalTo("FLT-001"))
            .body("detail", equalTo("Unidad no encontrada"));
        assertEquals(0, unitsWithPlate("ZF0741"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/fleet-units/CARRETA/1", "/fleet-units/tractor/1", "/fleet-units/TRACTOR/abc",
        "/fleet-units/TRACTOR/2147483648"})
    void update_aMalformedPath_returns404WithoutBody_beforeTheValidation(String path) {
        given().header("Authorization", "Bearer " + adminToken()).contentType("application/json").body(Map.of())
            .when().put(path).then().statusCode(404).body(equalTo(""));
    }

    /** El cuerpo se lee antes de convertir la ruta: uno ilegible sale antes que el 404 sin cuerpo. */
    @Test
    void update_anUnreadableBody_returns400WithoutProblem_evenOnAMalformedPath() {
        given().header("Authorization", "Bearer " + adminToken()).contentType("application/json")
            .body("{\"plate\":\"ZF0743\",\"year\":\"dos mil\"}")
            .when().put("/fleet-units/CARRETA/1").then().statusCode(400).body("code", nullValue());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "null"})
    void update_withoutBody_returns400Com001(String requestBody) {
        int id = fixtures.seedTractor("ZF0744", null, null, null, null);

        given().header("Authorization", "Bearer " + adminToken()).contentType("application/json").body(requestBody)
            .when().put("/fleet-units/TRACTOR/" + id).then().statusCode(400).body("code", equalTo("COM-001"));
    }

    // ---------- el orden -------------------------------------------------------------------

    @Test
    void update_aPlateOutOfShape_answersBeforeAnUnknownFamily() {
        int id = fixtures.seedTrailer("ZF0745", "CAMACUNA", null, null);

        update(adminToken(), "TRAILER", id, body("zf", Map.of("trailerFamily", "CARRETA"))).statusCode(400)
            .body("code", equalTo("COM-001"));
        update(adminToken(), "TRAILER", id, body("ZF0745", Map.of("trailerFamily", "CARRETA", "year", 2019)))
            .statusCode(400).body("code", equalTo("COM-001"));
    }

    @Test
    void update_theBodyErrors_answerBeforeAUnitThatDoesNotExist() {
        update(adminToken(), "TRAILER", Integer.MAX_VALUE, body("ZF0746", Map.of("trailerFamily", "CARRETA")))
            .statusCode(400).body("code", equalTo("FLT-005"));
        update(adminToken(), "TRACTOR", Integer.MAX_VALUE, body("zf", Map.of())).statusCode(400)
            .body("code", equalTo("COM-001"));
    }

    @Test
    void update_aUnitThatDoesNotExist_answersBeforeAWriterNoLongerEnabled() {
        Writer writer = testWriters.writer("general_manager", "F747");
        testWriters.disable(writer, "trabajador");

        update(writer.token(), "TRACTOR", Integer.MAX_VALUE, body("ZF0747", Map.of())).statusCode(404)
            .body("code", equalTo("FLT-001"));
    }

    /** Quien ya no escribe no llega a la placa guardada: ni al digito, ni al motivo, ni a la repetida. */
    @Test
    void update_aWriterNoLongerEnabled_answersBeforeWhatDependsOnTheStoredPlate() {
        Writer writer = testWriters.writer("general_manager", "F748");
        testWriters.disable(writer, "trabajador");
        int id = fixtures.seedTractor("ZF0748", null, null, null, null);
        fixtures.seedTrailer("ZF0749");

        update(writer.token(), "TRACTOR", id, body("ZFQAAA", Map.of("plateChangeReason", "sin digito")))
            .statusCode(403).body("code", equalTo("COM-003"));
        update(writer.token(), "TRACTOR", id, body("ZF0750", Map.of())).statusCode(403)
            .body("code", equalTo("COM-003"));
        update(writer.token(), "TRACTOR", id, body("ZF0749", Map.of("plateChangeReason", "repetida")))
            .statusCode(403).body("code", equalTo("COM-003"));
    }

    @Test
    void update_aNewPlateWithoutADigit_answersBeforeTheMissingReason() {
        int id = fixtures.seedTractor("ZF0751", null, null, null, null);

        update(adminToken(), "TRACTOR", id, body("ZFQAAA", Map.of())).statusCode(400).body("code", equalTo("COM-001"))
            .body("detail", equalTo("La placa tiene que llevar al menos un número"));
    }

    @Test
    void update_theMissingReason_answersBeforeATakenPlate() {
        fixtures.seedTrailer("ZF0752");
        int id = fixtures.seedTractor("ZF0753", null, null, null, null);

        update(adminToken(), "TRACTOR", id, body("ZF0752", Map.of())).statusCode(400).body("code", equalTo("FLT-003"));
    }

    // ---------- quien escribe -----------------------------------------------------------------

    @ParameterizedTest
    @CsvSource({"general_manager, F754", "operations_manager, F755", "finance_manager, F756"})
    void update_eachOfTheFourRoles_returns200(String role, String suffix) {
        int id = fixtures.seedTractor("ZF0754", null, null, null, null);
        Writer writer = testWriters.writer(role, suffix);

        update(writer.token(), "TRACTOR", id, body("ZF0754", Map.of("brand", role))).statusCode(200)
            .body("updatedBy.id", equalTo(writer.userId()));
    }

    @Test
    void update_admin_returns200() {
        int id = fixtures.seedTractor("ZF0757", null, null, null, null);

        update(adminToken(), "TRACTOR", id, body("ZF0757", Map.of("brand", "Volvo"))).statusCode(200)
            .body("updatedBy.id", equalTo(fixtures.adminId()));
    }

    /** Con un cuerpo invalido y una unidad que no existe: el 403 de un cargo de lectura va antes. */
    @ParameterizedTest
    @CsvSource({"warehouse_keeper, F758", "dispatcher, F759", "sales, F760"})
    void update_aReadOnlyRole_returns403Com003_beforeTheValidation_andWritesNothing(String role, String suffix) {
        Writer reader = testWriters.writer(role, suffix);
        int id = fixtures.seedTractor("ZF0758", "Volvo", null, null, null);

        update(reader.token(), "TRACTOR", id, body("ZF0758", Map.of("brand", "Scania"))).statusCode(403)
            .body("code", equalTo("COM-003"));
        update(reader.token(), "TRACTOR", Integer.MAX_VALUE, body("zf", Map.of())).statusCode(403)
            .body("code", equalTo("COM-003"));
        assertEquals(List.of(), trailOf("tractor_id", id));
        assertEquals("ZF0758|Volvo|true|null|null|available", rowOf("public.tractors", "brand", id));
    }

    @Test
    void update_aReadOnlyRole_answersBeforeAMalformedPath() {
        Writer reader = testWriters.writer("sales", "F776");

        given().header("Authorization", "Bearer " + reader.token()).contentType("application/json").body(Map.of())
            .when().put("/fleet-units/CARRETA/1").then().statusCode(403).body("code", equalTo("COM-003"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"driver", "escort", "assistant", "operator"})
    void update_aRoleOutsideTheSeven_returns403Com003(String role) {
        update(fabricateTokenForUser(fixtures.adminId(), "ztestfleet" + role, role), "TRACTOR", 1, body("zf", Map.of()))
            .statusCode(403).body("code", equalTo("COM-003"));
    }

    @Test
    void update_withoutToken_returns401() {
        int id = fixtures.seedTractor("ZF0761", "Volvo", null, null, null);

        given().contentType("application/json").body(body("ZF0761", Map.of()))
            .when().put("/fleet-units/TRACTOR/" + id).then().statusCode(401);
        assertEquals("ZF0761|Volvo|true|null|null|available", rowOf("public.tractors", "brand", id));
    }

    /** El token vale hasta que vence; quien escribe se relee de la base antes de tomar la fila. */
    @ParameterizedTest
    @CsvSource({"trabajador, F762", "cuenta, F763", "cargo, F764"})
    void update_aWriterNoLongerEnabled_returns403Com003_andWritesNothing(String what, String suffix) {
        Writer writer = testWriters.writer("general_manager", suffix);
        testWriters.disable(writer, what);
        int id = fixtures.seedTractor("ZF0762", "Volvo", null, null, null);

        update(writer.token(), "TRACTOR", id, body("ZF0762", Map.of("brand", "Scania"))).statusCode(403)
            .body("code", equalTo("COM-003"));
        assertEquals("ZF0762|Volvo|true|null|null|available", rowOf("public.tractors", "brand", id));
        assertEquals(List.of(), trailOf("tractor_id", id));
    }

    // ---------- lo que retiene la unidad o la placa ---------------------------------------------

    /** Sin hilos: otra edicion tiene la fila y no termina dentro del tope. */
    @Test
    void update_aRowThatAnotherOperationHolds_returns409Flt007_andWritesNothing() throws Exception {
        int id = fixtures.seedTractor("ZF0765", "Volvo", null, null, null);

        Response response = whileHeld("SELECT id FROM public.tractors WHERE id = ? FOR NO KEY UPDATE", id,
            () -> update(adminToken(), "TRACTOR", id, body("ZF0765", Map.of("brand", "Scania"))).extract().response());

        assertConflict(response, "FLT-007", "La unidad está siendo modificada por otra operación");
        assertEquals("ZF0765|Volvo|true|null|null|available", rowOf("public.tractors", "brand", id));
        assertEquals(List.of(), trailOf("tractor_id", id));
    }

    /** Sin cambios no hay nada que volcar: solo la toma de la fila espera, y en los tres tipos. */
    @ParameterizedTest
    @CsvSource({"TRACTOR, public.tractors", "TRAILER, public.trailers", "ESCORT, public.escort_vehicles"})
    void update_withoutChanges_onARowThatAnotherOperationHolds_returns409Flt007(String kind, String table)
            throws Exception {
        int id = kind.equals("TRAILER") ? fixtures.seedTrailer("ZF0777", "CAMACUNA", null, "Volvo")
            : seedWithBrand(kind, "ZF0777", "Volvo");
        Map<String, Object> request = body("ZF0777", Map.of("brand", "Volvo"));
        if (kind.equals("TRAILER")) {
            request.put("trailerFamily", "CAMACUNA");
        }

        Response response = whileHeld("SELECT id FROM " + table + " WHERE id = ? FOR NO KEY UPDATE", id,
            () -> update(adminToken(), kind, id, request).extract().response());

        assertConflict(response, "FLT-007", "La unidad está siendo modificada por otra operación");
    }

    /** Medidos contra una placa leida sin tomar la fila, otra edicion podria cambiarla en medio. */
    @ParameterizedTest
    @ValueSource(strings = {"ZF0779", "ZFQAAA"})
    void update_aPlateChangeThatWouldBeRejected_onARowThatAnotherOperationHolds_returns409Flt007(String plate)
            throws Exception {
        int id = fixtures.seedTractor("ZF0778", null, null, null, null);

        Response response = whileHeld("SELECT id FROM public.tractors WHERE id = ? FOR NO KEY UPDATE", id,
            () -> update(adminToken(), "TRACTOR", id, body(plate, Map.of())).extract().response());

        assertConflict(response, "FLT-007", "La unidad está siendo modificada por otra operación");
    }

    /** Lo que retiene una asignacion que se esta guardando: no choca con un cambio de datos, si con uno de placa. */
    @Test
    void update_whileAnAssignmentHoldsTheUnit_aChangeOfDataEnters() throws Exception {
        int id = fixtures.seedTrailer("ZF0766", "CAMACUNA", null, "Randon");

        Response response = whileHeld("SELECT id FROM public.trailers WHERE id = ? FOR KEY SHARE", id,
            () -> update(adminToken(), "TRAILER", id, body("ZF0766", Map.of("trailerFamily", "CAMABAJA",
                "brand", "Facchini"))).extract().response());

        assertEquals(200, response.statusCode());
        assertEquals("ZF0766|CAMABAJA|Facchini|true|null|" + fixtures.adminId() + "|available",
            rowOf("public.trailers", "family || '|' || brand", id));
    }

    @Test
    void update_whileAnAssignmentHoldsTheUnit_aChangeOfPlate_returns409Flt007_andWritesNothing() throws Exception {
        int id = fixtures.seedTrailer("ZF0767", "CAMACUNA", null, "Randon");

        Response response = whileHeld("SELECT id FROM public.trailers WHERE id = ? FOR KEY SHARE", id,
            () -> update(adminToken(), "TRAILER", id, body("ZF0768", Map.of("trailerFamily", "CAMACUNA",
                "brand", "Randon", "plateChangeReason", "placa nueva"))).extract().response());

        assertConflict(response, "FLT-007", "La unidad está siendo modificada por otra operación");
        assertEquals("ZF0767|CAMACUNA|true|null|null|available", rowOf("public.trailers", "family", id));
        assertEquals(List.of(), trailOf("trailer_id", id));
    }

    /** Otra operacion esta escribiendo la placa nueva en otra tabla: la edicion la espera hasta el tope. */
    @Test
    void update_toAPlateThatAnotherOperationIsWriting_returns409Flt007() throws Exception {
        int id = fixtures.seedTractor("ZF0769", null, null, null, null);
        int status = fixtures.resourceStatusId();

        Response response = whileHeld("INSERT INTO public.escort_vehicles (plate, status_id, is_active) "
                + "VALUES ('ZF0770', ?, true)", status,
            () -> update(adminToken(), "TRACTOR", id, body("ZF0770", Map.of("plateChangeReason", "placa nueva")))
                .extract().response());

        assertConflict(response, "FLT-007", "La unidad está siendo modificada por otra operación");
        assertEquals(0, unitsWithPlate("ZF0770"));
        assertEquals(List.of(), trailOf("tractor_id", id));
    }

    /**
     * Un cambio de placa sin confirmar retiene la placa NUEVA: el alta de esa placa en otra tabla espera,
     * y entra cuando el cambio se deshace.
     */
    @Test
    void aPlateChangeNotYetCommitted_holdsTheNewPlate_forACreateInAnotherTable() throws Exception {
        int trailer = fixtures.seedTrailer("ZF0771", "CAMACUNA", null, null);

        Response response = whileHeld("UPDATE public.trailers SET plate = 'ZF0772' WHERE id = ?", trailer,
            () -> given().header("Authorization", "Bearer " + adminToken()).contentType("application/json")
                .body(Map.of("kind", "TRACTOR", "plate", "ZF0772")).when().post("/fleet-units").then()
                .extract().response());

        assertConflict(response, "FLT-007", "La unidad está siendo modificada por otra operación");
        given().header("Authorization", "Bearer " + adminToken()).contentType("application/json")
            .body(Map.of("kind", "TRACTOR", "plate", "ZF0772")).when().post("/fleet-units").then().statusCode(201);
    }

    // ---------- cabeceras -----------------------------------------------------------------------

    @Test
    void update_isNotStored() {
        int id = fixtures.seedTractor("ZF0773", null, null, null, null);

        update(adminToken(), "TRACTOR", id, body("ZF0773", Map.of())).statusCode(200)
            .header("Cache-Control", "no-store").header("Vary", "Authorization");
    }

    @Test
    void update_anError_isNotMarkedAsNotStored() {
        int id = fixtures.seedTractor("ZF0774", null, null, null, null);

        Response response = update(adminToken(), "TRACTOR", id, body("zf", Map.of())).extract().response();

        assertEquals(400, response.statusCode());
        assertNotSent(response, "Cache-Control", "Vary");
    }

    // ---------- fixtures ---------------------------------------------------------------------

    private interface HeldCall {
        Response call();
    }

    /**
     * Corre el pedido mientras otra conexion sostiene la sentencia sin confirmar. Si el pedido no respetara el
     * tope, el motor corta al titular a los cinco segundos y el caso falla por la respuesta, sin colgarse.
     */
    private Response whileHeld(String holderSql, int parameter, HeldCall call) throws SQLException {
        try (Connection holder = dataSource.getConnection()) {
            holder.setAutoCommit(false);
            try {
                try (Statement statement = holder.createStatement()) {
                    statement.execute("SET LOCAL idle_in_transaction_session_timeout = '5s'");
                }
                try (PreparedStatement statement = holder.prepareStatement(holderSql)) {
                    statement.setInt(1, parameter);
                    statement.execute();
                }
                return call.call();
            } finally {
                rollbackUnlessTerminated(holder);
            }
        }
    }

    private static Map<String, Object> body(String plate, Map<String, Object> extra) {
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("plate", plate);
        request.putAll(extra);
        return request;
    }

    private ValidatableResponse update(String token, String kind, int id, Map<String, Object> request) {
        return given().header("Authorization", "Bearer " + token).contentType("application/json").body(request)
            .when().put("/fleet-units/" + kind + "/" + id).then();
    }

    private int seed(String kind, String plate, boolean isActive) {
        return switch (kind) {
            case "tractor" -> fixtures.seedTractor(plate, isActive);
            case "trailer" -> fixtures.seedTrailer(plate, isActive);
            case "escort" -> fixtures.seedEscortVehicle(plate, isActive);
            default -> throw new IllegalArgumentException(kind);
        };
    }

    private int seedWithBrand(String kind, String plate, String brand) {
        return kind.equals("TRACTOR") ? fixtures.seedTractor(plate, brand, null, null, null)
            : fixtures.seedEscortVehicle(plate, brand, null, null, null);
    }

    private int seedWithDetail(String kind, String plate, String detail) {
        return switch (kind) {
            case "TRACTOR" -> fixtures.seedTractor(plate, null, null, null, detail);
            case "TRAILER" -> fixtures.seedTrailer(plate, "PLATAFORMA", detail, null);
            default -> fixtures.seedEscortVehicle(plate, null, null, null, detail);
        };
    }

    private static String columnOf(String kind) {
        return switch (kind) {
            case "TRACTOR" -> "tractor_id";
            case "TRAILER" -> "trailer_id";
            default -> "escort_vehicle_id";
        };
    }

    private static void assertConflict(Response response, String code, String detail) {
        assertEquals(409, response.statusCode());
        assertEquals(List.of(code, detail), List.of(response.jsonPath().getString("code"),
            response.jsonPath().getString("detail")));
    }

    /** La placa, los datos pedidos, si esta activa, quien la creo, quien la modifico y su disponibilidad. */
    private String rowOf(String table, String data, int id) {
        return QuarkusTransaction.requiringNew().call(() -> (String) entityManager.createNativeQuery(
                "SELECT unit.plate || '|' || " + data + " || '|' || unit.is_active || '|' || "
                    + "coalesce(unit.created_by::text, 'null') || '|' || coalesce(unit.updated_by::text, 'null') "
                    + "|| '|' || lower(status.name) FROM " + table + " unit "
                    + "JOIN public.resource_statuses status ON status.id = unit.status_id WHERE unit.id = ?1")
            .setParameter(1, id).getSingleResult());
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

    private int unitsWithPlate(String plate) {
        return QuarkusTransaction.requiringNew().call(() -> ((Number) entityManager.createNativeQuery(
                "SELECT (SELECT count(*) FROM public.tractors WHERE plate = ?1) "
                    + "+ (SELECT count(*) FROM public.trailers WHERE plate = ?1) "
                    + "+ (SELECT count(*) FROM public.escort_vehicles WHERE plate = ?1)")
            .setParameter(1, plate).getSingleResult()).intValue());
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
