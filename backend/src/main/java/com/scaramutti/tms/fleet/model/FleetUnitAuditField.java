package com.scaramutti.tms.fleet.model;

public enum FleetUnitAuditField {

    PLATE ("plate", "Placa"),
    BRAND ("brand", "Marca"),
    MODEL ("model", "Modelo"),
    YEAR ("year", "Año"),
    FAMILY ("family", "Tipo de carreta"),
    DETAIL ("detail", "Descripción"),
    IS_ACTIVE ("isActive", "Unidad");

    private final String fieldName;
    private final String label;

    FleetUnitAuditField(String fieldName, String label) {
        this.fieldName = fieldName;
        this.label = label;
    }

    public String fieldName() {
        return fieldName;
    }

    public String label() {
        return label;
    }
}
