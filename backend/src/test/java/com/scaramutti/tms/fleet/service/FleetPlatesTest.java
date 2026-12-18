package com.scaramutti.tms.fleet.service;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

class FleetPlatesTest {

    @ParameterizedTest
    @CsvSource({"ABC123,true", "ABCDE1,true", "1ABCDE,true", "AB1CDE,true", "123456,true", "ABCDEF,false"})
    void aPlate_isOfficial_whenItHasAnyDigit(String plate, boolean official) {
        assertEquals(official, FleetPlates.hasOfficialPlate(plate));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"abc-123|ABC123", "' a b c 1 2 3 '|ABC123", "AbC123|ABC123", "--abc123--|ABC123",
        "abc###|", "abcdef|ABCDEF"})
    void normalize_removesSpacesAndHyphens_andUppercases(String raw, String normalized) {
        assertEquals(Optional.ofNullable(normalized), FleetPlates.normalize(raw));
    }

    @ParameterizedTest
    @ValueSource(strings = {"abc\t123", "abc\n123", "abc\u00A0123", "abc\u2007123", "abc\r\n123", "abc\u2028123", "abc\u0085123"})
    void normalize_removesEverySpace(String raw) {
        assertEquals(Optional.of("ABC123"), FleetPlates.normalize(raw));
    }

    /** La forma se mide antes de pasar a mayusculas: ninguna letra de otro alfabeto se vuelve latina. */
    @ParameterizedTest
    @ValueSource(strings = {"abc12\u0131", "abc1\u00DF", "abc1\uFB00", "abc12\u0130", "ABC12", "ABC1234", "ABC.12", "ABC_12",
        "ABC\u2013123", "", "\u0661\u0662\u0663ABC", "abc\u200B123"})
    void normalize_aPlateThatDoesNotEndInSixLettersOrDigits_isEmpty(String raw) {
        assertEquals(Optional.empty(), FleetPlates.normalize(raw));
    }
}
