package com.scaramutti.tms.fleet;

import com.scaramutti.tms.fleet.model.FleetUnitAuditChangeType;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** El tipo del rastro de la flota en dos lugares: el enum del modulo y el CHECK de la columna. */
@QuarkusTest
class FleetUnitAuditChangeTypeTest {

    @Inject EntityManager entityManager;

    @Test
    void theEnum_isExactlyTheCheckOfTheColumn() {
        Set<String> allowed = new TreeSet<>();
        Matcher quoted = Pattern.compile("'([A-Z_]+)'").matcher((String) entityManager.createNativeQuery(
                "SELECT pg_get_constraintdef(oid) FROM pg_constraint WHERE conname = 'chk_fleet_unit_audit_change'")
            .getSingleResult());
        while (quoted.find()) {
            allowed.add(quoted.group(1));
        }

        assertEquals(allowed, Arrays.stream(FleetUnitAuditChangeType.values()).map(Enum::name)
            .collect(Collectors.toCollection(TreeSet::new)));
    }
}
