package com.scaramutti.tms.fleet.model;

import static com.scaramutti.tms.fleet.model.FleetDocumentRequirement.NOT_APPLICABLE;
import static com.scaramutti.tms.fleet.model.FleetDocumentRequirement.OPTIONAL;
import static com.scaramutti.tms.fleet.model.FleetDocumentRequirement.REQUIRED;

/**
 * Los documentos de una unidad que vencen, guardados por su nombre. Cada uno dice si un tracto, una
 * carreta y un escolta lo llevan: la restriccion de la tabla repite solo el "no aplica".
 */
public enum FleetDocumentType {
    SOAT("SOAT", REQUIRED, NOT_APPLICABLE, REQUIRED),
    TECHNICAL_INSPECTION("Certificado de revisión técnica", REQUIRED, REQUIRED, REQUIRED),
    CIRCULATION_CARD("Tarjeta de circulación", REQUIRED, REQUIRED, OPTIONAL),
    TINTED_WINDOWS_PERMIT("Permiso de lunas", NOT_APPLICABLE, NOT_APPLICABLE, OPTIONAL);

    private final String label;
    private final FleetDocumentRequirement forTractors;
    private final FleetDocumentRequirement forTrailers;
    private final FleetDocumentRequirement forEscorts;

    FleetDocumentType(String label, FleetDocumentRequirement forTractors, FleetDocumentRequirement forTrailers,
            FleetDocumentRequirement forEscorts) {
        this.label = label;
        this.forTractors = forTractors;
        this.forTrailers = forTrailers;
        this.forEscorts = forEscorts;
    }

    public String label() {
        return label;
    }

    public FleetDocumentRequirement requirementFor(FleetUnitKind kind) {
        return switch (kind) {
            case TRACTOR -> forTractors;
            case TRAILER -> forTrailers;
            case ESCORT -> forEscorts;
        };
    }
}
