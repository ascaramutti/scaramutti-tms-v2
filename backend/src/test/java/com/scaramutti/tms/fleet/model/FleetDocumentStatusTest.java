package com.scaramutti.tms.fleet.model;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class FleetDocumentStatusTest {

    private static final LocalDate TODAY = LocalDate.parse("2030-12-21");

    @ParameterizedTest
    @CsvSource({"25577,VALID", "31,VALID", "30,EXPIRING", "29,EXPIRING", "1,EXPIRING", "0,EXPIRING", "-1,EXPIRED",
        "-2,EXPIRED", "-11312,EXPIRED"})
    void aRegisteredDocument_isValidBeyondThirtyDays_expiringUpToItsDay_andExpiredAfter(int days,
            FleetDocumentStatus expected) {
        LocalDate expiresOn = TODAY.plusDays(days);

        assertEquals(expected, FleetDocumentStatus.of(FleetDocumentRequirement.REQUIRED, expiresOn, TODAY));
        assertEquals(expected, FleetDocumentStatus.of(FleetDocumentRequirement.OPTIONAL, expiresOn, TODAY));
    }

    @ParameterizedTest
    @CsvSource({"REQUIRED,UNREGISTERED", "OPTIONAL,OPTIONAL_UNREGISTERED", "NOT_APPLICABLE,NOT_APPLICABLE"})
    void withoutADocument_onlyTheRequiredOneIsMissing(FleetDocumentRequirement requirement,
            FleetDocumentStatus expected) {
        assertEquals(expected, FleetDocumentStatus.of(requirement, null, TODAY));
    }

    @ParameterizedTest
    @ValueSource(ints = {31, 30, 0, -1})
    void aDocumentTheUnitDoesNotCarry_isNotApplicable_whateverItsDate(int days) {
        assertEquals(FleetDocumentStatus.NOT_APPLICABLE,
            FleetDocumentStatus.of(FleetDocumentRequirement.NOT_APPLICABLE, TODAY.plusDays(days), TODAY));
    }

    @Test
    void theStatus_needsItsRequirement() {
        assertThrows(NullPointerException.class, () -> FleetDocumentStatus.of(null, null, TODAY));
        assertThrows(NullPointerException.class, () -> FleetDocumentStatus.of(null, TODAY, TODAY));
    }

    @ParameterizedTest
    @CsvSource({"2030-12-21,2030-12-21,0", "2030-12-21,2030-12-22,1", "2030-12-21,2030-12-20,-1",
        "2030-12-21,2031-01-20,30", "2030-12-21,2031-01-21,31", "2028-02-28,2028-03-01,2",
        "2029-02-28,2029-03-01,1", "2030-12-21,2029-12-21,-365", "2030-12-21,2100-12-31,25577",
        "2030-12-21,2000-01-01,-11312"})
    void theDaysUntilExpiry_areTheExpiryMinusToday_inCalendarDays(LocalDate today, LocalDate expiresOn, int days) {
        assertEquals(days, FleetDocumentStatus.daysUntilExpiry(expiresOn, today));
    }

    @Test
    void theDaysUntilExpiry_ofNoDocument_areNull() {
        assertNull(FleetDocumentStatus.daysUntilExpiry(null, TODAY));
    }

    @ParameterizedTest
    @CsvSource({"2030-12-21,2031-01-20,EXPIRING", "2030-12-21,2031-01-21,VALID", "2028-01-30,2028-02-29,EXPIRING",
        "2028-01-30,2028-03-01,VALID", "2029-01-30,2029-03-01,EXPIRING", "2029-01-30,2029-03-02,VALID"})
    void theThreshold_countsCalendarDays_acrossTheEndOfAMonthOrAYear(LocalDate today, LocalDate expiresOn,
            FleetDocumentStatus expected) {
        assertEquals(expected, FleetDocumentStatus.of(FleetDocumentRequirement.REQUIRED, expiresOn, today));
    }
}
