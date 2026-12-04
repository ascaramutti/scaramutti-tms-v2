package com.scaramutti.tms.fleet;

import com.scaramutti.tms.shared.entity.EscortVehicle;
import com.scaramutti.tms.shared.entity.Tractor;
import com.scaramutti.tms.shared.entity.Trailer;
import com.scaramutti.tms.support.WarehouseTestData;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Una asignacion en curso sostiene la unidad con {@code FOR KEY SHARE}. Un cambio que no toca la placa
 * entra igual; uno que la toca espera, y es el control de que la fila esta sostenida. Sin hilos: la otra
 * conexion la sostiene mientras el caso escribe, con un tope para no colgar la suite.
 */
@QuarkusTest
class FleetUnitDynamicUpdateTest {

    @Inject WarehouseTestData fixtures;
    @Inject EntityManager entityManager;
    @Inject DataSource dataSource;

    @AfterEach
    void cleanupFixtures() {
        QuarkusTransaction.requiringNew().run(() -> fixtures.deleteTestFleet());
    }

    @ParameterizedTest
    @ValueSource(strings = {"public.tractors", "public.trailers", "public.escort_vehicles"})
    void aChangeThatDoesNotTouchThePlate_entersWhileAnAssignmentHoldsTheUnit(String table) throws Exception {
        int id = seed(table, "ZF0701");

        holding(table, id, () -> QuarkusTransaction.requiringNew().run(() -> {
            entityManager.createNativeQuery("SET LOCAL lock_timeout = '2s'").executeUpdate();
            changeBrand(table, id, "Otra");
        }));

        assertEquals("Otra|ZF0701", QuarkusTransaction.requiringNew().call(() -> entityManager.createNativeQuery(
                "SELECT brand || '|' || plate FROM " + table + " WHERE id = ?1")
            .setParameter(1, id).getSingleResult()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"public.tractors", "public.trailers", "public.escort_vehicles"})
    void aChangeOfThePlate_waitsForTheAssignmentThatHoldsTheUnit(String table) throws Exception {
        int id = seed(table, "ZF0702");

        holding(table, id, () -> {
            RuntimeException waited = assertThrows(RuntimeException.class,
                () -> QuarkusTransaction.requiringNew().run(() -> {
                    entityManager.createNativeQuery("SET LOCAL lock_timeout = '300ms'").executeUpdate();
                    changePlate(table, id, "ZF0703");
                    entityManager.flush();
                }));
            assertEquals("55P03", sqlStateOf(waited));
        });
    }

    private int seed(String table, String plate) {
        return switch (table) {
            case "public.tractors" -> fixtures.seedTractor(plate);
            case "public.trailers" -> fixtures.seedTrailer(plate);
            default -> fixtures.seedEscortVehicle(plate);
        };
    }

    private void changeBrand(String table, int id, String brand) {
        switch (table) {
            case "public.tractors" -> entityManager.find(Tractor.class, id).brand = brand;
            case "public.trailers" -> entityManager.find(Trailer.class, id).brand = brand;
            default -> entityManager.find(EscortVehicle.class, id).brand = brand;
        }
    }

    private void changePlate(String table, int id, String plate) {
        switch (table) {
            case "public.tractors" -> entityManager.find(Tractor.class, id).plate = plate;
            case "public.trailers" -> entityManager.find(Trailer.class, id).plate = plate;
            default -> entityManager.find(EscortVehicle.class, id).plate = plate;
        }
    }

    private interface Body {
        void run() throws Exception;
    }

    /** Si algo cuelga, el motor corta al titular a los cinco segundos y la conexion vuelve sin nada pendiente. */
    private void holding(String table, int id, Body body) throws Exception {
        try (Connection holder = dataSource.getConnection()) {
            holder.setAutoCommit(false);
            try {
                try (Statement statement = holder.createStatement()) {
                    statement.execute("SET LOCAL idle_in_transaction_session_timeout = '5s'");
                }
                try (PreparedStatement statement = holder.prepareStatement(
                        "SELECT 1 FROM " + table + " WHERE id = ? FOR KEY SHARE")) {
                    statement.setInt(1, id);
                    statement.execute();
                }
                body.run();
            } finally {
                try {
                    holder.rollback();
                } catch (SQLException rollbackFailed) {
                    if (holder.isValid(1)) {
                        throw rollbackFailed;
                    }
                }
            }
        }
    }

    private static String sqlStateOf(Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sqlException && sqlException.getSQLState() != null) {
                return sqlException.getSQLState();
            }
        }
        return null;
    }
}
