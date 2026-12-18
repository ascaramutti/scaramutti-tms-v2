package com.scaramutti.tms.fleet.service;

import com.scaramutti.tms.shared.util.MultiWordSearch;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * La busqueda por palabras de la lista de flota: cada palabra de {@code q} tiene que estar contenida
 * en la placa, la familia, la descripcion, la marca o el modelo de la unidad. Va en memoria y no en
 * SQL porque lo escrito y lo guardado tienen que pasar por la misma normalizacion.
 */
public final class FleetUnitSearch {

    /** Solo se ignoran si queda otra palabra: quien escribe "containera" pasa por "con". */
    static final Set<String> IGNORED_WORDS = Set.of("con", "de", "y");

    private static final Pattern UNICODE_SPACES = Pattern.compile("\\p{Zs}");
    private static final Pattern MARKS = Pattern.compile("\\p{M}");
    private static final Pattern DASHES = Pattern.compile("[\\u002D\\u00AD\\u2010-\\u2015\\u2212]");

    private FleetUnitSearch() {
    }

    public static List<String> words(String q) {
        if (q == null) {
            return List.of();
        }
        List<String> words = new ArrayList<>();
        for (String token : MultiWordSearch.tokenize(UNICODE_SPACES.matcher(q).replaceAll(" "))) {
            String word = normalize(token);
            if (!word.isEmpty()) {
                words.add(word);
            }
        }
        List<String> kept = words.stream().filter(word -> !IGNORED_WORDS.contains(word)).toList();
        return kept.isEmpty() ? List.copyOf(words) : kept;
    }

    public static boolean matches(List<String> words, String plate, String family, String detail, String brand,
            String model) {
        String text = normalize(Stream.of(plate, familyAsShown(family), detail, brand, model)
            .filter(Objects::nonNull)
            .collect(Collectors.joining(" ")));
        return words.stream().allMatch(text::contains);
    }

    static String normalize(String text) {
        String withoutMarks = MARKS.matcher(Normalizer.normalize(text, Normalizer.Form.NFD)).replaceAll("");
        return DASHES.matcher(withoutMarks.toLowerCase(Locale.ROOT)).replaceAll("");
    }

    private static String familyAsShown(String family) {
        return family == null ? null : family.replace('_', ' ');
    }
}
