package com.scaramutti.tms.fleet.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.Locale;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** La busqueda por palabras de la lista de flota, sin base. */
class FleetUnitSearchTest {

    /** Una carreta por cada familia y descripcion que deja la conversion del tipo; placas inventadas. */
    private static final List<Unit> TRAILERS = List.of(
        trailer("ZF0101", "PLATAFORMA", null),
        trailer("ZF0102", "PLATAFORMA_EXTENSIBLE", null),
        trailer("ZF0103", "PLATAFORMA_CONTAINERA", null),
        trailer("ZF0104", "CAMABAJA", null),
        trailer("ZF0105", "CAMABAJA", "containera 40"),
        trailer("ZF0106", "CAMABAJA", "modular extensible"),
        trailer("ZF0107", "CAMABAJA", "palote"),
        trailer("ZF0108", "CAMACUNA", null),
        trailer("ZF0109", "CAMACUNA", "c/ motor 45"),
        trailer("ZF0110", "CAMACUNA", "extensible"),
        trailer("ZF0111", "CAMACUNA", "c/ motor 35"),
        trailer("ZF0112", "CAMACUNA", "c/ motor 35 / containera 20"),
        trailer("ZF0113", "CAMACUNA", "containera 20"),
        trailer("ZF0114", "CAMACUNA", "pilotera"),
        trailer("ZF0116", "MODULAR", null));

    // ---------- los ejemplos de la busqueda ------------------------------------------------------

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "camacuna motor|ZF0109,ZF0111,ZF0112",
        "camacuna|ZF0108,ZF0109,ZF0110,ZF0111,ZF0112,ZF0113,ZF0114",
        "camabaja|ZF0104,ZF0105,ZF0106,ZF0107",
        "extensible|ZF0102,ZF0106,ZF0110"})
    void theSearchExamples_bringExactlyTheseTrailers(String q, String plates) {
        assertEquals(List.of(plates.split(",")), found(q));
    }

    @ParameterizedTest
    @ValueSource(strings = {"CAMACUNA  Motor", "camacúna motor", "CAMACÚNA MOTOR", "camacuna con motor",
        "camacuna de motor", "camacuna y motor", "con camacuna de motor y", "camacuna - motor", "camacuna\u00A0motor",
        "CAMACUNA CON MOTOR", "camacuna Y motor"})
    void aQuery_isTheSameAsCamacunaMotor_withoutCaseAccentsDashesOrIgnoredWords(String q) {
        assertEquals(found("camacuna motor"), found(q));
    }

    // ---------- las palabras -----------------------------------------------------------------------

    @Test
    void aWordOfOneOrTwoLetters_filtersLikeAnyOther() {
        assertEquals(List.of("ZF0109"), found("motor 45"));
        assertEquals(List.of("ZF0109", "ZF0111", "ZF0112"), found("c/ motor"));
    }

    /** "con" sola busca "con": sin esto, quien escribe "containera" veria toda la flota al pasar por ahi. */
    @Test
    void anIgnoredWord_alone_isSearched() {
        assertEquals(List.of("ZF0103", "ZF0105", "ZF0112", "ZF0113"), found("con"));
        assertEquals(List.of("con"), FleetUnitSearch.words("con"));
        assertEquals(List.of("con", "de", "y"), FleetUnitSearch.words("con de y"));
        assertEquals(List.of("motor"), FleetUnitSearch.words("con motor"));
    }

    /** Se ignora la palabra entera: si "containera" cayera por contener "con", se buscaria solo "camacuna". */
    @Test
    void anIgnoredWord_isOnlyTheWholeWord() {
        assertEquals(List.of("ZF0112", "ZF0113"), found("camacuna containera"));
        assertEquals(List.of("ZF0103", "ZF0105", "ZF0112", "ZF0113"), found("conta"));
        assertEquals(List.of("yugo", "delta"), FleetUnitSearch.words("yugo delta"));
    }

    @Test
    void everyWordHasToMatch_andYIsNotOr() {
        assertEquals(List.of(), found("camacuna camabaja"));
        assertEquals(List.of(), found("camacuna y camabaja"));
        assertEquals(List.of(), found("camacuna zz"));
    }

    @Test
    void aWord_isContained_notAtTheStart() {
        assertEquals(List.of("ZF0102", "ZF0106", "ZF0110"), found("tensible"));
    }

    @Test
    void aPlural_findsNothing() {
        assertEquals(List.of(), found("plataformas extensibles"));
    }

    @Test
    void aQuery_onlyOfDashes_isNoSearch() {
        assertEquals(List.of(), FleetUnitSearch.words("- \u2013 \u2014 \u00AD"));
        assertEquals(List.of(), FleetUnitSearch.words(null));
        assertEquals(List.of("camacuna"), FleetUnitSearch.words("camacuna -"));
    }

    @ParameterizedTest
    @MethodSource("unicodeSpaces")
    void aUnicodeSpace_separatesWords(String space) {
        assertEquals(List.of("brazo", "grua"), FleetUnitSearch.words("brazo" + space + "grúa"));
        assertEquals(List.of("a1", "b2", "c3"), FleetUnitSearch.words("a1" + space + "b2" + space + "c3"));
    }

    /** Todos los separadores de espacio de Unicode, no solo los que se pegan mas seguido. */
    static Stream<String> unicodeSpaces() {
        return IntStream.rangeClosed(0, Character.MAX_CODE_POINT)
            .filter(c -> Character.getType(c) == Character.SPACE_SEPARATOR)
            .mapToObj(Character::toString);
    }

    // ---------- la normalizacion -----------------------------------------------------------------

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "abc-123|abc123", "ABC\u2013123|abc123", "ABC\u2014123|abc123", "ABC\u00AD123|abc123", "ABC\u2212123|abc123",
        "ABC\u2010123|abc123", "ABC\u2011123|abc123", "ABC\u2012123|abc123", "ABC\u2015123|abc123",
        "Grúa|grua", "PİLOTERA|pilotera", "Pingüino|pinguino", "Ñandú|nandu"})
    void bothSides_lookTheSame_withoutAccentsCaseOrDashes(String written, String normalized) {
        assertEquals(normalized, FleetUnitSearch.normalize(written));
    }

    /** En una maquina en turco, "I" en minuscula es una i sin punto: la placa no se encontraria. */
    @Test
    void theLowercase_doesNotDependOnTheLanguageOfTheMachine() {
        Locale before = Locale.getDefault();
        try {
            Locale.setDefault(Locale.forLanguageTag("tr"));
            assertTrue(matches("pilotera", "QWE456", "CAMACUNA", "PILOTERA", null, null));
            assertTrue(matches("qwi456", "QWI456", null, null, null, null));
        } finally {
            Locale.setDefault(before);
        }
    }

    // ---------- los campos -------------------------------------------------------------------------

    @Test
    void eachField_isSearched() {
        assertTrue(matches("abc-123", "ABC123", null, null, null, null));
        assertTrue(matches("plataforma extensible", "ZF0102", "PLATAFORMA_EXTENSIBLE", null, null, null));
        assertTrue(matches("brazo grua", "TRK001", null, "con brazo grúa", null, null));
        assertTrue(matches("volvo", "TRK001", null, null, "Volvo", null));
        assertTrue(matches("fh16", "TRK001", null, null, "Volvo", "FH16"));
        assertTrue(matches("mercedesbenz", "TRK001", null, null, "Mercedes-Benz", null));
        assertTrue(matches("randon pilotera", "ZF0114", "CAMACUNA", "pilotera", "Randon", null));
    }

    /** Un campo vacio no entra al texto: si entrara como "null", esa palabra traeria casi toda la flota. */
    @Test
    void anEmptyField_isNotText() {
        assertFalse(matches("null", "ZF0101", "PLATAFORMA", null, null, null));
    }

    /** Juntos sin separador, el final de un campo y el comienzo del siguiente harian una palabra. */
    @Test
    void theFields_doNotRunIntoEachOther() {
        assertFalse(matches("101plataforma", "ZF0101", "PLATAFORMA", null, null, null));
        assertFalse(matches("volvofh", "TRK001", null, null, "Volvo", "FH"));
    }

    /** La familia se busca como se ve en pantalla, con espacio, y no con el nombre de la lista. */
    @Test
    void theFamily_isSearchedAsShown_notAsTheNameOfTheList() {
        assertTrue(matches("plataforma extensible", "ZF0102", "PLATAFORMA_EXTENSIBLE", null, null, null));
        assertFalse(matches("plataforma_extensible", "ZF0102", "PLATAFORMA_EXTENSIBLE", null, null, null));
        assertFalse(matches("formaextensible", "ZF0102", "PLATAFORMA_EXTENSIBLE", null, null, null));
    }

    @Test
    void aWildcardOrAQuote_isText() {
        assertTrue(matches("50%", "TRK001", null, "carga al 50%", null, null));
        assertFalse(matches("a_b", "TRK001", null, "axb", null, null));
        assertTrue(matches("o'higgins", "TRK001", null, "base o'higgins", null, null));
    }

    // ---------- fixtures -----------------------------------------------------------------------------

    private record Unit(String plate, String family, String detail) {
    }

    private static Unit trailer(String plate, String family, String detail) {
        return new Unit(plate, family, detail);
    }

    private static List<String> found(String q) {
        List<String> words = FleetUnitSearch.words(q);
        return TRAILERS.stream()
            .filter(unit -> FleetUnitSearch.matches(words, unit.plate(), unit.family(), unit.detail(), null, null))
            .map(Unit::plate)
            .toList();
    }

    private static boolean matches(String q, String plate, String family, String detail, String brand, String model) {
        return FleetUnitSearch.matches(FleetUnitSearch.words(q), plate, family, detail, brand, model);
    }
}
