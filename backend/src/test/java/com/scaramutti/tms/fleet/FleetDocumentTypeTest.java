package com.scaramutti.tms.fleet;

import com.scaramutti.tms.fleet.model.FleetDocumentType;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** El tipo de un documento de la flota en dos lugares: el enum del modulo y el CHECK de la columna. */
@QuarkusTest
class FleetDocumentTypeTest {

    @Inject EntityManager entityManager;

    @Test
    void theEnum_isExactlyTheCheckOfTheColumn() {
        Set<String> allowed = new TreeSet<>();
        Matcher quoted = Pattern.compile("'([^']*)'").matcher((String) entityManager.createNativeQuery(
                "SELECT pg_get_constraintdef(oid) FROM pg_constraint WHERE conname = 'chk_fleet_documents_type'")
            .getSingleResult());
        while (quoted.find()) {
            allowed.add(quoted.group(1));
        }

        assertEquals(allowed, Arrays.stream(FleetDocumentType.values()).map(Enum::name)
            .collect(Collectors.toCollection(TreeSet::new)));
    }

    @Test
    void eachType_hasItsNameInSpanish() {
        assertEquals(List.of("SOAT", "Certificado de revisión técnica", "Tarjeta de circulación", "Permiso de lunas"),
            Arrays.stream(FleetDocumentType.values()).map(FleetDocumentType::label).toList());
    }
}
