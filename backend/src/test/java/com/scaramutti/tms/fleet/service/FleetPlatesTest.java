package com.scaramutti.tms.fleet.service;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;

class FleetPlatesTest {

    @ParameterizedTest
    @CsvSource({"ABC123,true", "ABCDE1,true", "1ABCDE,true", "AB1CDE,true", "123456,true", "ABCDEF,false"})
    void aPlate_isOfficial_whenItHasAnyDigit(String plate, boolean official) {
        assertEquals(official, FleetPlates.hasOfficialPlate(plate));
    }
}
