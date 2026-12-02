package com.scaramutti.tms.fleet.model;

/**
 * La familia de una carreta: el dominio que la columna cierra con su restriccion, guardado por su
 * nombre. Los nombres van en castellano porque son terminos del negocio sin traduccion segura.
 */
public enum TrailerFamily {
    PLATAFORMA,
    PLATAFORMA_EXTENSIBLE,
    PLATAFORMA_CONTAINERA,
    CAMABAJA,
    CAMACUNA,
    MODULAR
}
