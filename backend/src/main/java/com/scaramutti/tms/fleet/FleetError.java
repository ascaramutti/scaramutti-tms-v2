package com.scaramutti.tms.fleet;

import com.scaramutti.tms.shared.exception.ApiError;

public enum FleetError implements ApiError {

    NOT_FOUND ("FLT-001", 404, "Not Found",
        "Unidad no encontrada");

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
