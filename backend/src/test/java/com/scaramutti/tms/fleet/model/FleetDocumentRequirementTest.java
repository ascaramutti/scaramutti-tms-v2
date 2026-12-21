package com.scaramutti.tms.fleet.model;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;

class FleetDocumentRequirementTest {

    /** Contra literales escritos aca: la tabla del negocio, una celda por documento y tipo de unidad. */
    @ParameterizedTest
    @CsvSource({
        "SOAT,TRACTOR,REQUIRED", "SOAT,TRAILER,NOT_APPLICABLE", "SOAT,ESCORT,REQUIRED",
        "TECHNICAL_INSPECTION,TRACTOR,REQUIRED", "TECHNICAL_INSPECTION,TRAILER,REQUIRED",
        "TECHNICAL_INSPECTION,ESCORT,REQUIRED",
        "CIRCULATION_CARD,TRACTOR,REQUIRED", "CIRCULATION_CARD,TRAILER,REQUIRED", "CIRCULATION_CARD,ESCORT,OPTIONAL",
        "TINTED_WINDOWS_PERMIT,TRACTOR,NOT_APPLICABLE", "TINTED_WINDOWS_PERMIT,TRAILER,NOT_APPLICABLE",
        "TINTED_WINDOWS_PERMIT,ESCORT,OPTIONAL"})
    void eachKindOfUnit_carriesItsDocuments(FleetDocumentType type, FleetUnitKind kind,
            FleetDocumentRequirement expected) {
        assertEquals(expected, type.requirementFor(kind));
    }

    /** Un documento o un tipo de unidad nuevo sin su fila arriba lo pone en rojo. */
    @Test
    void theTable_hasNoCellBeyondTheOnesOfThisTest() {
        assertEquals(12, FleetDocumentType.values().length * FleetUnitKind.values().length);
    }
}
