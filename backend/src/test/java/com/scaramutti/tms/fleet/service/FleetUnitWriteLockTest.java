package com.scaramutti.tms.fleet.service;

import com.scaramutti.tms.shared.entity.Trailer;
import com.scaramutti.tms.shared.exception.ApiException;
import com.scaramutti.tms.shared.repository.RowLockSupport;
import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.event.Observes;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceException;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InOrder;
import org.mockito.Mockito;
import org.postgresql.util.PSQLException;
import org.postgresql.util.ServerErrorMessage;

import java.io.InputStream;
import java.time.Duration;
import java.util.Optional;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FleetUnitWriteLockTest {

    private static final char END_OF_FIELD = (char) 0;

    private static FleetUnitWriteLock lockWith(int lockTimeoutMillis, Duration poolWait) {
        FleetUnitWriteLock lock = new FleetUnitWriteLock();
        lock.lockTimeoutMillis = lockTimeoutMillis;
        lock.poolAcquisitionTimeout = poolWait;
        lock.rowLockSupport = Mockito.mock(RowLockSupport.class);
        lock.entityManager = Mockito.mock(EntityManager.class);
        return lock;
    }

    private static FleetUnitWriteLock lockFromTheFile(String profilePrefix) throws Exception {
        Properties config = new Properties();
        try (InputStream file = FleetUnitWriteLockTest.class.getResourceAsStream("/application.properties")) {
            config.load(file);
        }
        return lockWith(Integer.parseInt(config.getProperty(profilePrefix + "app.fleet.lock-timeout-ms")),
            Duration.parse("PT" + config.getProperty(profilePrefix + "quarkus.datasource.jdbc.acquisition-timeout")
                .toUpperCase()));
    }

    @Test
    void theProductionAndTestConfigurations_passTheGuard() throws Exception {
        assertEquals(300, lockFromTheFile("").requireUsableLockTimeout());
        assertEquals(500, lockFromTheFile("%test.").requireUsableLockTimeout());
    }

    @Test
    void requireUsableLockTimeout_multipliesByFourteenWaits() {
        assertEquals(14, FleetUnitWriteLock.MAX_LOCK_WAITS_PER_TRANSACTION);
        assertThrows(IllegalStateException.class,
            () -> lockWith(358, Duration.ofSeconds(5)).requireUsableLockTimeout());
        assertEquals(357, lockWith(357, Duration.ofSeconds(5)).requireUsableLockTimeout());
    }

    @Test
    void validateLockTimeoutOnStartup_rejectsAValueOutsideTheBand_andIsWiredToTheStartupEvent() throws Exception {
        assertThrows(IllegalStateException.class,
            () -> lockWith(0, Duration.ofSeconds(5)).validateLockTimeoutOnStartup(null));
        assertDoesNotThrow(() -> lockWith(300, Duration.ofSeconds(5)).validateLockTimeoutOnStartup(null));
        var method = FleetUnitWriteLock.class.getDeclaredMethod("validateLockTimeoutOnStartup", StartupEvent.class);
        assertTrue(method.getParameters()[0].isAnnotationPresent(Observes.class),
            "sin @Observes el metodo existe y nadie lo llama al arrancar");
    }

    @Test
    void insertTranslatingConflicts_setsTheTimeoutFirst_thenInsertsAndFlushes() {
        FleetUnitWriteLock lock = lockWith(300, Duration.ofSeconds(5));
        Runnable inserts = Mockito.mock(Runnable.class);

        assertEquals(7, lock.insertTranslatingConflicts(() -> {
            inserts.run();
            return 7;
        }));

        InOrder order = Mockito.inOrder(lock.rowLockSupport, inserts, lock.entityManager);
        order.verify(lock.rowLockSupport).applyLockTimeout(300);
        order.verify(inserts).run();
        order.verify(lock.entityManager).flush();
    }

    @Test
    void insertTranslatingConflicts_aFlushThatFails_isTranslatedToo() {
        FleetUnitWriteLock lock = lockWith(300, Duration.ofSeconds(5));
        Mockito.doThrow(violationOf("fleet_units_plate_key")).when(lock.entityManager).flush();

        assertEquals("FLT-002", assertThrows(ApiException.class, () -> lock.insertTranslatingConflicts(() -> 1)).code());
    }

    // ---------- lo que choca en el alta ---------------------------------------------

    @ParameterizedTest
    @ValueSource(strings = {"tractors_plate_key", "trailers_plate_key", "escort_vehicles_plate_key",
        "fleet_units_plate_key"})
    void insertTranslatingConflicts_aTakenPlate_isFlt002(String constraint) {
        ApiException conflict = assertThrows(ApiException.class,
            () -> lockWith(300, Duration.ofSeconds(5)).insertTranslatingConflicts(() -> {
                throw violationOf(constraint);
            }));

        assertEquals("FLT-002", conflict.code());
    }

    /** Una restriccion que ninguna placa repetida alcanza es un error de verdad: sale como llego. */
    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"chk_tractors_plate_format", "chk_trailers_detail", "trailers_status_id_fkey",
        "tractors_pkey"})
    void insertTranslatingConflicts_anyOtherViolation_propagatesAsIs(String constraint) {
        ConstraintViolationException violation = violationOf(constraint);

        assertSame(violation, assertThrows(ConstraintViolationException.class,
            () -> lockWith(300, Duration.ofSeconds(5)).insertTranslatingConflicts(() -> {
                throw violation;
            })));
    }

    @ParameterizedTest
    @ValueSource(strings = {"55P03", "40P01", "40001"})
    void insertTranslatingConflicts_aLockThatCouldNotBeTaken_isFlt007(String sqlState) {
        ApiException conflict = assertThrows(ApiException.class,
            () -> lockWith(300, Duration.ofSeconds(5)).insertTranslatingConflicts(() -> {
                throw new PersistenceException(serverError(sqlState, "canceling statement due to lock timeout", null));
            }));

        assertEquals("FLT-007", conflict.code());
    }

    @Test
    void insertTranslatingConflicts_anErrorThatIsNeitherAViolationNorALock_propagatesAsIs() {
        PersistenceException error = new PersistenceException(serverError("22021", "invalid byte sequence", null));

        assertSame(error, assertThrows(PersistenceException.class,
            () -> lockWith(300, Duration.ofSeconds(5)).insertTranslatingConflicts(() -> {
                throw error;
            })));
    }

    // ---------- la edicion -----------------------------------------------------------

    @Test
    void lockThenFind_takesTheRowWithTheFleetTimeout() {
        FleetUnitWriteLock lock = lockWith(300, Duration.ofSeconds(5));
        Trailer trailer = new Trailer();
        Mockito.when(lock.rowLockSupport.lockThenFind(Trailer.class, 9, 300)).thenReturn(Optional.of(trailer));

        assertSame(trailer, lock.lockThenFind(Trailer.class, 9).orElseThrow());
    }

    @ParameterizedTest
    @ValueSource(strings = {"55P03", "40P01", "40001"})
    void lockThenFind_aRowThatCouldNotBeTaken_isFlt007(String sqlState) {
        FleetUnitWriteLock lock = lockWith(300, Duration.ofSeconds(5));
        Mockito.when(lock.rowLockSupport.lockThenFind(Trailer.class, 9, 300))
            .thenThrow(new PersistenceException(serverError(sqlState, "canceling statement due to lock timeout", null)));

        assertEquals("FLT-007", assertThrows(ApiException.class, () -> lock.lockThenFind(Trailer.class, 9)).code());
    }

    @Test
    void writeTranslatingConflicts_runsTheChangesThenFlushes() {
        FleetUnitWriteLock lock = lockWith(300, Duration.ofSeconds(5));
        Runnable changes = Mockito.mock(Runnable.class);

        lock.writeTranslatingConflicts(changes);

        InOrder order = Mockito.inOrder(changes, lock.entityManager);
        order.verify(changes).run();
        order.verify(lock.entityManager).flush();
    }

    /** Un cambio de placa choca al volcarse: la placa tomada y la fila que retiene una asignacion. */
    @ParameterizedTest
    @ValueSource(strings = {"tractors_plate_key", "trailers_plate_key", "escort_vehicles_plate_key",
        "fleet_units_plate_key", "55P03", "40P01", "40001"})
    void writeTranslatingConflicts_whatAFlushHitsIsTranslated(String constraintOrSqlState) {
        FleetUnitWriteLock lock = lockWith(300, Duration.ofSeconds(5));
        boolean violation = constraintOrSqlState.endsWith("_key");
        Mockito.doThrow(violation ? violationOf(constraintOrSqlState)
                : new PersistenceException(serverError(constraintOrSqlState, "canceling statement", null)))
            .when(lock.entityManager).flush();

        assertEquals(violation ? "FLT-002" : "FLT-007",
            assertThrows(ApiException.class, () -> lock.writeTranslatingConflicts(() -> { })).code());
    }

    @Test
    void writeTranslatingConflicts_aDocumentThatTheTableRejectsForTheUnit_isFlt006() {
        FleetUnitWriteLock lock = lockWith(300, Duration.ofSeconds(5));

        assertEquals("FLT-006", assertThrows(ApiException.class, () -> lock.writeTranslatingConflicts(() -> {
            throw violationOf("chk_fleet_documents_applies");
        })).code());
    }

    @ParameterizedTest
    @ValueSource(strings = {"chk_fleet_documents_one_unit", "chk_fleet_documents_expires_on",
        "fleet_documents_registered_by_fkey"})
    void writeTranslatingConflicts_anyOtherViolationOfADocument_propagatesAsIs(String constraint) {
        ConstraintViolationException violation = violationOf(constraint);

        assertSame(violation, assertThrows(ConstraintViolationException.class,
            () -> lockWith(300, Duration.ofSeconds(5)).writeTranslatingConflicts(() -> {
                throw violation;
            })));
    }

    @Test
    void writeTranslatingConflicts_anyOtherViolation_propagatesAsIs() {
        FleetUnitWriteLock lock = lockWith(300, Duration.ofSeconds(5));
        ConstraintViolationException violation = violationOf("chk_trailers_detail");
        Mockito.doThrow(violation).when(lock.entityManager).flush();

        assertSame(violation, assertThrows(ConstraintViolationException.class,
            () -> lock.writeTranslatingConflicts(() -> { })));
    }

    /** Hibernate sin el nombre, como con el motor en otro idioma: el del protocolo decide. */
    private static ConstraintViolationException violationOf(String constraint) {
        String sqlState = constraint == null || constraint.endsWith("_key") || constraint.endsWith("_pkey") ? "23505"
            : constraint.endsWith("_fkey") ? "23503" : "23514";
        return new ConstraintViolationException("violacion de prueba", serverError(sqlState, "violacion", constraint),
            null);
    }

    /** Un error como llega por el cable: cada campo con su letra y cerrado por el byte cero. */
    private static PSQLException serverError(String sqlState, String message, String constraint) {
        StringBuilder wire = new StringBuilder()
            .append('S').append("ERROR").append(END_OF_FIELD)
            .append('C').append(sqlState).append(END_OF_FIELD)
            .append('M').append(message).append(END_OF_FIELD);
        if (constraint != null) {
            wire.append('n').append(constraint).append(END_OF_FIELD);
        }
        return new PSQLException(new ServerErrorMessage(wire.toString()));
    }
}
