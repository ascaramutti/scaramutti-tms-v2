package com.scaramutti.tms.fleet.model;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

/** El estado de un documento de una unidad. No se guarda: sale del requisito, del vencimiento y del dia. */
public enum FleetDocumentStatus {
    VALID,
    EXPIRING,
    EXPIRED,
    UNREGISTERED,
    OPTIONAL_UNREGISTERED,
    NOT_APPLICABLE;

    public static final int EXPIRING_WITHIN_DAYS = 30;

    /** {@code expiresOn} es el vencimiento del vigente, o nulo si la unidad no tiene ninguno de ese tipo. */
    public static FleetDocumentStatus of(FleetDocumentRequirement requirement, LocalDate expiresOn, LocalDate today) {
        return switch (requirement) {
            case NOT_APPLICABLE -> NOT_APPLICABLE;
            case REQUIRED -> expiresOn == null ? UNREGISTERED : ofARegisteredDocument(expiresOn, today);
            case OPTIONAL -> expiresOn == null ? OPTIONAL_UNREGISTERED : ofARegisteredDocument(expiresOn, today);
        };
    }

    /** Cero el dia del vencimiento, negativo despues; nulo sin documento. */
    public static Integer daysUntilExpiry(LocalDate expiresOn, LocalDate today) {
        return expiresOn == null ? null : Math.toIntExact(ChronoUnit.DAYS.between(today, expiresOn));
    }

    private static FleetDocumentStatus ofARegisteredDocument(LocalDate expiresOn, LocalDate today) {
        int days = daysUntilExpiry(expiresOn, today);
        if (days < 0) {
            return EXPIRED;
        }
        return days > EXPIRING_WITHIN_DAYS ? VALID : EXPIRING;
    }
}
