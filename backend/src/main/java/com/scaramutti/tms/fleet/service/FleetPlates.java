package com.scaramutti.tms.fleet.service;

/**
 * Una unidad tiene placa oficial cuando su placa lleva algun digito; si no, lo que tiene es el codigo
 * con que se la identifica. Se calcula y no se guarda.
 */
public final class FleetPlates {

    private FleetPlates() {
    }

    public static boolean hasOfficialPlate(String plate) {
        return plate.chars().anyMatch(Character::isDigit);
    }
}
