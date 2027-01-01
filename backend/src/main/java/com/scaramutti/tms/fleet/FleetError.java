package com.scaramutti.tms.fleet;

import com.scaramutti.tms.shared.exception.ApiError;

public enum FleetError implements ApiError {

    NOT_FOUND              ("FLT-001", 404, "Not Found",
        "Unidad no encontrada"),
    PLATE_TAKEN            ("FLT-002", 409, "Conflict",
        "Ya existe una unidad con esa placa"),
    PLATE_CHANGE_REASON_REQUIRED ("FLT-003", 400, "Bad Request",
        "Cambiar la placa exige un motivo de al menos 3 caracteres"),
    DEACTIVATION_REASON_REQUIRED ("FLT-004", 400, "Bad Request",
        "Dar de baja exige un motivo de al menos 3 caracteres"),
    TRAILER_FAMILY_UNKNOWN ("FLT-005", 400, "Bad Request",
        "El tipo de carreta no está en la lista"),
    DOCUMENT_NOT_APPLICABLE ("FLT-006", 400, "Bad Request",
        "Ese documento no corresponde a este tipo de unidad"),
    UNIT_BUSY              ("FLT-007", 409, "Conflict",
        "La unidad está siendo modificada por otra operación"),
    DOCUMENT_NOT_FOUND     ("FLT-008", 404, "Not Found",
        "Documento no encontrado"),
    DOCUMENT_NOT_CURRENT   ("FLT-009", 409, "Conflict",
        "Solo se puede corregir el documento vigente"),
    DOCUMENTS_OF_INACTIVE_UNIT ("FLT-010", 409, "Conflict",
        "La unidad está de baja: no se pueden registrar ni corregir sus documentos");

    private final String code;
    private final int status;
    private final String title;
    private final String detail;

    FleetError(String code, int status, String title, String detail) {
        this.code = code;
        this.status = status;
        this.title = title;
        this.detail = detail;
    }

    @Override public String code()   { return code; }
    @Override public int    status() { return status; }
    @Override public String title()  { return title; }
    @Override public String detail() { return detail; }
}
