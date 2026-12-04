package com.scaramutti.tms.support;

import io.quarkus.narayana.jta.QuarkusTransaction;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;

import static com.scaramutti.tms.support.TestAuth.fabricateTokenForUser;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

/**
 * Cuentas de prueba con un id que no es el de su trabajador: en una base recien creada las dos secuencias
 * pueden ir a la par, y entonces escribir una columna por la otra no se notaria.
 */
@ApplicationScoped
public class TestWriters {

    public record Writer(int userId, int workerId, String token) {}

    @Inject WarehouseTestData fixtures;
    @Inject EntityManager entityManager;

    public Writer writer(String role, String suffix) {
        int worker = fixtures.seedWorker("ZTESTA" + suffix, "Actor", role.replace('_', ' '), role, true);
        if (nextUserId() == worker) {
            worker = fixtures.seedWorker("ZTESTA" + suffix + "B", "Actor", role.replace('_', ' '), role, true);
        }
        String username = "ztestuser" + suffix.toLowerCase();
        int userId = fixtures.seedUserFor(worker, username, role);
        assertNotEquals(userId, worker);
        return new Writer(userId, worker, fabricateTokenForUser(userId, username, role));
    }

    public void disable(Writer writer, String what) {
        switch (what) {
            case "trabajador" -> fixtures.setWorkerActive(writer.workerId(), false);
            case "cuenta" -> fixtures.setUserActive(writer.userId(), false);
            case "cargo" -> fixtures.setUserRole(writer.userId(), "sales");
            default -> throw new IllegalArgumentException(what);
        }
    }

    private long nextUserId() {
        return QuarkusTransaction.requiringNew().call(() -> ((Number) entityManager.createNativeQuery(
                "SELECT CASE WHEN is_called THEN last_value + 1 ELSE last_value END FROM public.users_id_seq")
            .getSingleResult()).longValue());
    }
}
