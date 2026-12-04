package com.scaramutti.tms.fleet.service;

import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Una unidad tiene placa oficial cuando su placa lleva algun digito; si no, lo que tiene es el codigo
 * con que se la identifica. Se calcula y no se guarda.
 */
public final class FleetPlates {

    private static final Pattern SPACES_AND_HYPHENS = Pattern.compile("[\\s\\p{Z}\\x85-]");
    private static final Pattern PLATE_SHAPE = Pattern.compile("[A-Za-z0-9]{6}");

    private FleetPlates() {
    }

    public static boolean hasOfficialPlate(String plate) {
        return plate.chars().anyMatch(Character::isDigit);
    }

    /**
     * La placa sin espacios ni el guion y en mayusculas, o vacio si no queda en seis letras o numeros. La
     * forma se mide antes de pasar a mayusculas: una letra de otro alfabeto no se vuelve latina.
     */
    public static Optional<String> normalize(String rawPlate) {
        String compact = SPACES_AND_HYPHENS.matcher(rawPlate).replaceAll("");
        return PLATE_SHAPE.matcher(compact).matches()
            ? Optional.of(compact.toUpperCase(Locale.ROOT))
            : Optional.empty();
    }
}
