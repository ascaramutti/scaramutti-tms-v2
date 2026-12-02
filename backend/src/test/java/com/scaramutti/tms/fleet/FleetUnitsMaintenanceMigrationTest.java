package com.scaramutti.tms.fleet;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.postgresql.util.PSQLException;

import javax.sql.DataSource;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Savepoint;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static com.scaramutti.tms.support.LockWaiters.UNTIL_IT_ARRIVES_MILLIS;
import static com.scaramutti.tms.support.LockWaiters.awaitWaiters;
import static com.scaramutti.tms.support.LockWaiters.backendPid;
import static com.scaramutti.tms.support.MigrationLocks.awaitRetry;
import static com.scaramutti.tms.support.MigrationLocks.firstStatementOf;
import static com.scaramutti.tms.support.MigrationLocks.lockWaitSamples;
import static com.scaramutti.tms.support.MigrationLocks.tablesLockedBy;
import static com.scaramutti.tms.support.TrailerFamilyUndo.undoTrailerFamily;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Cubre la migracion que prepara las tablas de la flota: las columnas, lo que deja en las unidades
 * ya cargadas, cada restriccion, el disparador de la placa, el rastro, el bloqueo y sus abortos.
 *
 * <p>Los casos del archivo deshacen la migracion y la vuelven a correr dentro de una transaccion
 * que termina en {@code rollback}: asi se mide el archivo y no lo que dejo Flyway.
 */
@QuarkusTest
class FleetUnitsMaintenanceMigrationTest {

    private static final String MIGRATION = "db/migration/V020__public_fleet_units_maintenance.sql";
    private static final List<String> TABLES = List.of("tractors", "trailers", "escort_vehicles");
    private static final String AVAILABLE =
        "(SELECT min(id) FROM public.resource_statuses WHERE lower(name) = 'available')";
    private static final String ANY_ACCOUNT = "(SELECT min(id) FROM public.users)";
    private static final String PLATE_IN_ANOTHER_UNIT = "la placa ya existe en otra unidad de la flota";

    @Inject
    DataSource dataSource;

    /** Lo que dejo Flyway. */
    @Test
    void theMigration_isAppliedExactlyOnce() throws SQLException {
        inRollback(connection -> assertEquals(1, intOf(connection,
            "SELECT count(*) FROM flyway_schema_history WHERE version = '020' AND success")));
    }

    // ---------- columnas y unidades ya cargadas ----------------------------------------

    /** Lo que suma el archivo a cada tabla, y nada mas. */
    @Test
    void theFile_addsExactlyTheseColumnsToEachTable() throws SQLException {
        inRollback(connection -> {
            undoTheMigration(connection);
            Map<String, List<String>> before = columnsByTable(connection);
            runMigration(connection);
            Map<String, List<String>> added = columnsByTable(connection);
            added.forEach((table, columns) -> columns.removeAll(before.get(table)));

            List<String> shared = List.of("created_by|integer|YES|-",
                "deactivated_at|timestamp with time zone|YES|-", "deactivated_by|integer|YES|-",
                "deactivation_reason|character varying(200)|YES|-", "detail|character varying(100)|YES|-");
            String updatedAt = "updated_at|timestamp with time zone|NO|CURRENT_TIMESTAMP";
            assertEquals(with(shared, updatedAt, "updated_by|integer|YES|-"), added.get("tractors"));
            assertEquals(with(with(List.of("brand|character varying(50)|YES|-"), shared.toArray(String[]::new)),
                updatedAt, "updated_by|integer|YES|-"), added.get("trailers"));
            assertEquals(with(shared, "updated_by|integer|YES|-"), added.get("escort_vehicles"));
            for (String table : TABLES) {
                assertEquals(List.of("created_by", "deactivated_by", "updated_by"),
                    foreignKeysOf(connection, table, "users"), table);
            }
        });
    }

    /**
     * Ninguna fila ya cargada cambia: ni su placa, tampoco la de seis letras sin digitos, ni otro
     * dato. Lo nuevo nace vacio, la marca de cambio de tractos y carretas es la de su alta, y la
     * migracion no escribe ninguna fila de rastro.
     */
    @Test
    void theFile_leavesEveryLoadedUnitAsItWas_withTheNewColumnsEmpty() throws SQLException {
        inRollback(connection -> {
            undoTheMigration(connection);
            execute(connection, "INSERT INTO public.tractors (plate, brand, model, year, status_id, is_active,"
                + " created_at) VALUES ('ZM0001', 'ZTEST', 'ZTEST', 2010, " + AVAILABLE + ", true,"
                + " TIMESTAMPTZ '2024-01-01 00:00:00+00')");
            execute(connection, "INSERT INTO public.trailers (plate, type, status_id, is_active, created_at)"
                + " VALUES ('ZMIGRA', 'ZTEST', " + AVAILABLE + ", true, TIMESTAMPTZ '2024-01-02 00:00:00+00'),"
                + " ('ZMIGRB', 'ZTEST', " + AVAILABLE + ", false, TIMESTAMPTZ '2024-01-03 00:00:00+00')");
            execute(connection, "INSERT INTO public.escort_vehicles (plate, status_id, is_active, created_at,"
                + " updated_at) VALUES ('ZM0002', " + AVAILABLE + ", true, TIMESTAMPTZ '2024-01-04 00:00:00+00',"
                + " TIMESTAMPTZ '2024-02-04 00:00:00+00')");
            Map<String, String> before = loadedRows(connection);
            runMigration(connection);

            assertEquals(before, loadedRows(connection));
            assertEquals(2, intOf(connection,
                "SELECT count(*) FROM public.trailers WHERE plate IN ('ZMIGRA', 'ZMIGRB')"));
            for (String table : TABLES) {
                assertEquals(0, intOf(connection, "SELECT count(*) FROM public." + table
                    + " WHERE num_nonnulls(detail, created_by, updated_by, deactivation_reason, deactivated_at,"
                    + " deactivated_by) > 0"), table);
            }
            assertEquals(0, intOf(connection, "SELECT count(*) FROM public.trailers WHERE brand IS NOT NULL"));
            assertEquals(0, intOf(connection, "SELECT (SELECT count(*) FROM public.tractors"
                + " WHERE updated_at <> created_at) + (SELECT count(*) FROM public.trailers"
                + " WHERE updated_at <> created_at)"));
            assertEquals(0, intOf(connection, "SELECT count(*) FROM public.fleet_unit_audit_logs"));
        });
    }

    // ---------- el catalogo de disponibilidad --------------------------------------------

    @Test
    void theFile_seedsTheThreeStatuses_whereTheCatalogHasNone() throws SQLException {
        inRollback(connection -> {
            undoTheMigration(connection);
            execute(connection, "UPDATE public.resource_statuses SET name = 'zold_' || id");
            runMigration(connection);

            assertEquals(List.of("available|true", "maintenance|true", "not_available|true"), textsOf(connection,
                "SELECT name || '|' || is_active FROM public.resource_statuses WHERE name NOT LIKE 'zold\\_%'"
                    + " ORDER BY name"));
        });
    }

    /** Un nombre que ya esta, en cualquier caja y aunque este inactivo, no se repite. */
    @Test
    void theFile_doesNotRepeatAStatus_writtenInAnotherCase() throws SQLException {
        inRollback(connection -> {
            undoTheMigration(connection);
            execute(connection, "UPDATE public.resource_statuses SET name = 'zold_' || id");
            execute(connection, "INSERT INTO public.resource_statuses (name, is_active) VALUES ('AVAILABLE', false)");
            runMigration(connection);

            assertEquals(List.of("AVAILABLE", "maintenance", "not_available"), textsOf(connection,
                "SELECT name FROM public.resource_statuses WHERE name NOT LIKE 'zold\\_%' ORDER BY lower(name)"));
        });
    }

    // ---------- restricciones ---------------------------------------------------------------

    /** Seis letras o numeros en mayusculas, tambien sin ningun digito; nada mas. */
    @ParameterizedTest
    @ValueSource(strings = {"tractors", "trailers", "escort_vehicles"})
    void thePlate_isSixUppercaseLettersOrDigits(String table) throws SQLException {
        inFreshMigration(connection -> {
            for (String plate : List.of("zm0003", "ZM003", "ZM-003", "ZM 003", "ZM\n003", "ZMÑ003")) {
                PSQLException rejected = rejected(connection, insertUnit(table, plate, "", ""));
                assertEquals("23514", rejected.getSQLState(), plate);
                assertEquals("chk_" + table + "_plate_format", rejected.getServerErrorMessage().getConstraint(), plate);
            }
            execute(connection, insertUnit(table, "ZM0003", "", ""));
            execute(connection, insertUnit(table, "ZMIGRC", "", ""));
            execute(connection, insertUnit(table, "900003", "", ""));
        });
    }

    /** La descripcion nace vacia, admite 100 caracteres y rechaza 101, la vacia y la de solo espacios. */
    @ParameterizedTest
    @ValueSource(strings = {"tractors", "trailers", "escort_vehicles"})
    void theDetail_isOptional_holdsAHundredCharacters_andIsNeverBlank(String table) throws SQLException {
        inFreshMigration(connection -> {
            execute(connection, insertUnit(table, "ZM0003", "", ""));
            assertEquals(1, intOf(connection,
                "SELECT count(*) FROM public." + table + " WHERE plate = 'ZM0003' AND detail IS NULL"));
            execute(connection, insertUnit(table, "ZM0004", ", detail", ", repeat('x', 100)"));

            assertEquals("22001",
                rejected(connection, insertUnit(table, "ZM0005", ", detail", ", repeat('x', 101)")).getSQLState());
            for (String blank : List.of("", "   ")) {
                PSQLException rejected = rejected(connection,
                    insertUnit(table, "ZM0005", ", detail", ", '" + blank + "'"));
                assertEquals("23514", rejected.getSQLState());
                assertEquals("chk_" + table + "_detail", rejected.getServerErrorMessage().getConstraint());
            }
        });
    }

    /** Una unidad activa no guarda motivo, fecha ni autor de baja; una de baja puede tenerlos o no. */
    @ParameterizedTest
    @ValueSource(strings = {"tractors", "trailers", "escort_vehicles"})
    void anActiveUnit_holdsNoDeactivationData(String table) throws SQLException {
        inFreshMigration(connection -> {
            for (String column : List.of("deactivation_reason|'ZTEST'", "deactivated_at|now()",
                "deactivated_by|" + ANY_ACCOUNT)) {
                String[] parts = column.split("\\|");
                PSQLException rejected = rejected(connection,
                    insertUnit(table, "ZM0003", ", " + parts[0], ", " + parts[1]));
                assertEquals("23514", rejected.getSQLState(), parts[0]);
                assertEquals("chk_" + table + "_deactivation", rejected.getServerErrorMessage().getConstraint());
            }
            execute(connection, insertUnit(table, "ZM0003", "", "").replace(", true", ", false"));
            execute(connection, insertUnit(table, "ZM0004", ", deactivation_reason, deactivated_at, deactivated_by",
                ", 'ZTEST', now(), " + ANY_ACCOUNT).replace(", true", ", false"));
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"tractors", "escort_vehicles"})
    void theYear_isOptional_andStaysBetween1950And2100(String table) throws SQLException {
        inFreshMigration(connection -> {
            for (int year : List.of(1949, 2101)) {
                PSQLException rejected = rejected(connection, insertUnit(table, "ZM0003", ", year", ", " + year));
                assertEquals("23514", rejected.getSQLState());
                assertEquals("chk_" + table + "_year", rejected.getServerErrorMessage().getConstraint());
            }
            execute(connection, insertUnit(table, "ZM0003", ", year", ", 1950"));
            execute(connection, insertUnit(table, "ZM0004", ", year", ", 2100"));
            execute(connection, insertUnit(table, "ZM0005", ", year", ", NULL"));
        });
    }

    // ---------- la placa entre las tres tablas ------------------------------------------------

    /** Al cargarla o al cambiarla, tambien contra una unidad de baja, y sin la placa en el mensaje. */
    @ParameterizedTest
    @CsvSource({"tractors,trailers", "tractors,escort_vehicles", "trailers,tractors",
        "trailers,escort_vehicles", "escort_vehicles,tractors", "escort_vehicles,trailers"})
    void aPlateOfAnotherTable_isRejectedAsAUniqueViolation(String table, String other) throws SQLException {
        inFreshMigration(connection -> {
            execute(connection, insertUnit(other, "ZM0003", "", ""));
            execute(connection, insertUnit(other, "ZM0005", "", "").replace(", true", ", false"));
            execute(connection, insertUnit(table, "ZM0004", "", ""));

            for (String taken : List.of("ZM0003", "ZM0005")) {
                for (String write : List.of(insertUnit(table, taken, "", ""),
                    "UPDATE public." + table + " SET plate = '" + taken + "' WHERE plate = 'ZM0004'")) {
                    PSQLException rejected = rejected(connection, write);
                    assertEquals("23505", rejected.getSQLState(), write);
                    assertEquals("fleet_units_plate_key", rejected.getServerErrorMessage().getConstraint(), write);
                    assertEquals(PLATE_IN_ANOTHER_UNIT, rejected.getServerErrorMessage().getMessage(), write);
                }
            }
        });
    }

    /** Dentro de su tabla la placa choca con su unico, y una unidad no choca consigo misma. */
    @ParameterizedTest
    @ValueSource(strings = {"tractors", "trailers", "escort_vehicles"})
    void aPlateOfTheSameTable_isLeftToItsOwnUnique(String table) throws SQLException {
        inFreshMigration(connection -> {
            execute(connection, insertUnit(table, "ZM0003", "", ""));
            execute(connection, "UPDATE public." + table + " SET plate = plate WHERE plate = 'ZM0003'");

            PSQLException rejected = rejected(connection, insertUnit(table, "ZM0003", "", ""));
            assertEquals("23505", rejected.getSQLState());
            assertEquals(table + "_plate_key", rejected.getServerErrorMessage().getConstraint());
        });
    }

    /**
     * El disparador toma un bloqueo por placa hasta el fin de la transaccion, y solo cuando la
     * sentencia nombra la placa: un cambio de otro dato no lo toma.
     */
    @ParameterizedTest
    @ValueSource(strings = {"tractors", "trailers", "escort_vehicles"})
    void aWriteOfThePlate_holdsItsLock_andAWriteOfAnotherColumnDoesNot(String table) throws SQLException {
        String heldLocks = "SELECT count(*) FROM pg_locks WHERE pid = pg_backend_pid() AND locktype = 'advisory'";
        String lockOfThePlate = heldLocks + " AND ((classid::bigint << 32) | objid::bigint)"
            + " = hashtextextended('public.fleet_plate:ZM0003', 0) AND mode = 'ExclusiveLock'";
        inRollback(connection -> {
            undoTheMigration(connection);
            execute(connection, insertUnit(table, "ZM0003", "", ""));
            runMigration(connection);

            execute(connection, "UPDATE public." + table + " SET is_active = false WHERE plate = 'ZM0003'");
            assertEquals(0, intOf(connection, heldLocks));

            execute(connection, "UPDATE public." + table + " SET plate = plate WHERE plate = 'ZM0003'");
            assertEquals(1, intOf(connection, lockOfThePlate));
            assertEquals(1, intOf(connection, heldLocks));

            execute(connection, insertUnit(table, "ZM0004", "", ""));
            assertEquals(2, intOf(connection, heldLocks));
        });
    }

    /**
     * Lo que dejo Flyway, con dos sesiones: la primera carga una placa y no confirma; la segunda la
     * carga en otra tabla y espera a la primera hasta su tope. Sin el bloqueo entraria, porque no ve
     * la fila sin confirmar.
     */
    @Test
    void aSecondSession_waitsForTheFirstOne_beforeLoadingTheSamePlateInAnotherTable() throws SQLException {
        try (Connection first = dataSource.getConnection(); Connection second = dataSource.getConnection()) {
            first.setAutoCommit(false);
            second.setAutoCommit(false);
            try {
                execute(first, "SET LOCAL lock_timeout = '5s'");
                execute(first, insertUnit("tractors", "ZM0003", "", ""));
                execute(second, "SET LOCAL lock_timeout = '300ms'");

                PSQLException gaveUp = assertThrows(PSQLException.class,
                    () -> execute(second, insertTrailerWithItsFamily("ZM0003")));
                assertEquals("55P03", gaveUp.getSQLState());

                first.rollback();
                second.rollback();
                assertEquals(0, intOf(first,
                    "SELECT count(*) FROM pg_locks WHERE pid = pg_backend_pid() AND locktype = 'advisory'"));
                execute(second, "SET LOCAL lock_timeout = '300ms'");
                assertDoesNotThrow(() -> execute(second, insertTrailerWithItsFamily("ZM0003")));
            } finally {
                first.rollback();
                second.rollback();
                execute(first, "SELECT pg_advisory_unlock_all()");
                first.rollback();
            }
        }
    }

    /**
     * Lo que dejo Flyway, con la primera sesion confirmando mientras la segunda espera: al soltarse
     * el bloqueo, la segunda ve la placa y la rechaza. La fila confirmada lleva una placa del rango
     * que barre la limpieza de la flota de prueba, por si el caso se corta antes de borrarla.
     */
    @Test
    void aSecondSession_isRejected_onceTheFirstOneConfirmsThePlateInAnotherTable() throws Exception {
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try (Connection first = dataSource.getConnection();
             Connection second = dataSource.getConnection();
             Connection observer = dataSource.getConnection()) {
            first.setAutoCommit(false);
            second.setAutoCommit(false);
            try {
                deleteTheConfirmedPlate(first);
                execute(first, "SET LOCAL lock_timeout = '5s'");
                execute(first, insertUnit("tractors", "ZF9901", "", ""));
                execute(second, "SET LOCAL statement_timeout = '20s'");
                Future<PSQLException> waiting = executor.submit(() -> {
                    try {
                        execute(second, insertTrailerWithItsFamily("ZF9901"));
                        return null;
                    } catch (PSQLException rejected) {
                        return rejected;
                    }
                });
                assertTrue(awaitWaiters(observer, backendPid(first), 1, waiting, UNTIL_IT_ARRIVES_MILLIS),
                    "la segunda sesion tiene que estar esperando a la primera");
                first.commit();

                PSQLException rejected = waiting.get(10, TimeUnit.SECONDS);
                assertNotNull(rejected, "la segunda sesion cargo la placa que la primera ya habia confirmado");
                assertEquals("23505", rejected.getSQLState());
                assertEquals("fleet_units_plate_key", rejected.getServerErrorMessage().getConstraint());
            } finally {
                second.rollback();
                first.rollback();
                deleteTheConfirmedPlate(first);
            }
        } finally {
            executor.shutdownNow();
            if (!executor.awaitTermination(10, TimeUnit.SECONDS)) {
                System.err.println("AVISO: quedo un hilo vivo del caso de la placa confirmada");
            }
        }
    }

    /**
     * Fuera de READ COMMITTED quien espera el bloqueo no veria la fila que confirmo la primera
     * sesion, y la placa quedaria en dos tablas: el disparador rechaza la escritura de la placa.
     */
    @ParameterizedTest
    @ValueSource(strings = {"READ UNCOMMITTED", "REPEATABLE READ", "SERIALIZABLE"})
    void aWriteOfThePlate_isRejectedOutsideReadCommitted(String isolation) throws SQLException {
        try (Connection connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            try {
                execute(connection, "SET TRANSACTION ISOLATION LEVEL " + isolation);
                undoTheMigration(connection);
                for (String table : TABLES) {
                    execute(connection, insertUnit(table, "ZM000" + (3 + TABLES.indexOf(table)), "", ""));
                }
                runMigration(connection);

                for (String table : TABLES) {
                    for (String write : List.of(insertUnit(table, "ZM0009", "", ""),
                        "UPDATE public." + table + " SET plate = plate WHERE plate LIKE 'ZM000_'")) {
                        PSQLException rejected = rejected(connection, write);
                        assertEquals("0A000", rejected.getSQLState(), write);
                        assertEquals("la placa de una unidad de flota se escribe en READ COMMITTED",
                            rejected.getServerErrorMessage().getMessage(), write);
                    }
                    execute(connection, "UPDATE public." + table + " SET is_active = false WHERE plate LIKE 'ZM000_'");
                }
            } finally {
                connection.rollback();
            }
        }
    }

    // ---------- el rastro -----------------------------------------------------------------------

    @Test
    void theFile_leavesTheTrailTable() throws SQLException {
        inFreshMigration(connection -> {
            assertEquals(List.of("change_type|character varying(30)|NO|-", "changed_by|integer|NO|-",
                "escort_vehicle_id|integer|YES|-", "field_label|character varying(100)|YES|-",
                "field_name|character varying(50)|YES|-",
                "id|bigint|NO|nextval('fleet_unit_audit_logs_id_seq'::regclass)",
                "logged_at|timestamp with time zone|NO|now()", "new_value|text|YES|-", "old_value|text|YES|-",
                "reason|text|YES|-", "tractor_id|integer|YES|-", "trailer_id|integer|YES|-"),
                columnsByTable(connection, "fleet_unit_audit_logs").get("fleet_unit_audit_logs"));
            assertEquals("PRIMARY KEY (id)", textOf(connection, "SELECT pg_get_constraintdef(oid) FROM pg_constraint"
                + " WHERE conrelid = 'public.fleet_unit_audit_logs'::regclass AND contype = 'p'"));
            assertEquals(List.of("changed_by"), foreignKeysOf(connection, "fleet_unit_audit_logs", "users"));
            assertEquals(List.of("tractor_id"), foreignKeysOf(connection, "fleet_unit_audit_logs", "tractors"));
            assertEquals(List.of("trailer_id"), foreignKeysOf(connection, "fleet_unit_audit_logs", "trailers"));
            assertEquals(List.of("escort_vehicle_id"),
                foreignKeysOf(connection, "fleet_unit_audit_logs", "escort_vehicles"));
            assertEquals(List.of(
                "CREATE INDEX idx_fleet_unit_audit_escort ON public.fleet_unit_audit_logs USING btree"
                    + " (escort_vehicle_id) WHERE (escort_vehicle_id IS NOT NULL)",
                "CREATE INDEX idx_fleet_unit_audit_tractor ON public.fleet_unit_audit_logs USING btree"
                    + " (tractor_id) WHERE (tractor_id IS NOT NULL)",
                "CREATE INDEX idx_fleet_unit_audit_trailer ON public.fleet_unit_audit_logs USING btree"
                    + " (trailer_id) WHERE (trailer_id IS NOT NULL)"),
                textsOf(connection, "SELECT indexdef FROM pg_indexes WHERE schemaname = 'public'"
                    + " AND tablename = 'fleet_unit_audit_logs' AND indexname <> 'fleet_unit_audit_logs_pkey'"
                    + " ORDER BY indexname"));
        });
    }

    /** Cada fila del rastro es de una unidad, y de una sola. */
    @Test
    void aTrailRow_belongsToExactlyOneUnit() throws SQLException {
        inFreshMigration(connection -> {
            for (String table : TABLES) {
                execute(connection, insertUnit(table, "ZM000" + (3 + TABLES.indexOf(table)), "", ""));
            }
            String tractor = "(SELECT id FROM public.tractors WHERE plate = 'ZM0003')";
            String trailer = "(SELECT id FROM public.trailers WHERE plate = 'ZM0004')";
            String escort = "(SELECT id FROM public.escort_vehicles WHERE plate = 'ZM0005')";

            for (String units : List.of("NULL, NULL, NULL", tractor + ", " + trailer + ", NULL",
                tractor + ", NULL, " + escort, "NULL, " + trailer + ", " + escort)) {
                PSQLException rejected = rejected(connection, insertTrailRow(units, "'CREATED'", ANY_ACCOUNT));
                assertEquals("23514", rejected.getSQLState(), units);
                assertEquals("chk_fleet_unit_audit_one_unit", rejected.getServerErrorMessage().getConstraint());
            }
            execute(connection, insertTrailRow(tractor + ", NULL, NULL", "'CREATED'", ANY_ACCOUNT));
            execute(connection, insertTrailRow("NULL, " + trailer + ", NULL", "'CREATED'", ANY_ACCOUNT));
            execute(connection, insertTrailRow("NULL, NULL, " + escort, "'CREATED'", ANY_ACCOUNT));
        });
    }

    @Test
    void aTrailRow_takesTheFiveTypesOfThisVersion_andAlwaysHasAnAuthor() throws SQLException {
        inFreshMigration(connection -> {
            execute(connection, insertUnit("tractors", "ZM0003", "", ""));
            String units = "(SELECT id FROM public.tractors WHERE plate = 'ZM0003'), NULL, NULL";
            for (String type : List.of("CREATED", "FIELD_EDIT", "PLATE_CHANGED", "DEACTIVATED", "REACTIVATED")) {
                execute(connection, insertTrailRow(units, "'" + type + "'", ANY_ACCOUNT));
            }

            PSQLException outside = rejected(connection, insertTrailRow(units, "'DOCUMENT_CORRECTED'", ANY_ACCOUNT));
            assertEquals("23514", outside.getSQLState());
            assertEquals("chk_fleet_unit_audit_change", outside.getServerErrorMessage().getConstraint());
            PSQLException unsigned = rejected(connection, insertTrailRow(units, "'CREATED'", "NULL"));
            assertEquals("23502", unsigned.getSQLState());
            assertEquals("changed_by", unsigned.getServerErrorMessage().getColumn());
        });
    }

    // ---------- los abortos por lo ya cargado ----------------------------------------------------

    @ParameterizedTest
    @CsvSource({"tractors,plate,zm0003,plate_format", "tractors,plate,ZM-003,plate_format",
        "tractors,plate,ZM003,plate_format", "trailers,plate,zm0003,plate_format",
        "trailers,plate,ZM-003,plate_format", "trailers,plate,ZM003,plate_format",
        "escort_vehicles,plate,zm0003,plate_format", "escort_vehicles,plate,ZM-003,plate_format",
        "escort_vehicles,plate,ZM003,plate_format", "tractors,year,1900,year", "tractors,year,2200,year",
        "escort_vehicles,year,1900,year", "escort_vehicles,year,2200,year"})
    void theFile_aborts_whenALoadedUnitBreaksARule(String table, String column, String value, String rule)
            throws SQLException {
        inRollback(connection -> {
            undoTheMigration(connection);
            execute(connection, insertUnit(table, "ZM0003", "", ""));
            execute(connection, "UPDATE public." + table + " SET " + column + " = '" + value
                + "' WHERE plate = 'ZM0003'");

            PSQLException aborted = assertThrows(PSQLException.class, () -> runMigration(connection));
            assertEquals("23514", aborted.getSQLState());
            assertEquals("chk_" + table + "_" + rule, aborted.getServerErrorMessage().getConstraint());
        });
    }

    /** La segunda unidad esta de baja: su placa cuenta igual. */
    @ParameterizedTest
    @CsvSource({"tractors,trailers", "tractors,escort_vehicles", "trailers,tractors",
        "trailers,escort_vehicles", "escort_vehicles,tractors", "escort_vehicles,trailers"})
    void theFile_aborts_whenAPlateIsLoadedInTwoTables(String table, String other) throws SQLException {
        inRollback(connection -> {
            undoTheMigration(connection);
            execute(connection, insertUnit(table, "ZM0003", "", ""));
            execute(connection, insertUnit(other, "ZM0003", "", "").replace(", true", ", false"));

            PSQLException aborted = assertThrows(PSQLException.class, () -> runMigration(connection));
            assertEquals("P0001", aborted.getSQLState());
            assertEquals("hay 1 placa(s) repetida(s) entre tractos, carretas y escoltas",
                aborted.getServerErrorMessage().getMessage());
        });
    }

    // ---------- el bloqueo -------------------------------------------------------------------------

    @Test
    void theLockOfTheFile_takesTheThreeFleetTables_andUsersInTheModeOfAForeignKey() throws IOException {
        String lockBlock = firstStatementOf(MIGRATION);

        assertEquals(List.of("public.tractors", "public.trailers", "public.escort_vehicles"),
            tablesLockedBy(lockBlock));
        assertTrue(lockBlock.contains("IN ACCESS EXCLUSIVE MODE NOWAIT;\n"
            + "            LOCK TABLE public.users IN SHARE ROW EXCLUSIVE MODE NOWAIT;"), lockBlock);
    }

    /**
     * El bloqueo cubre todo lo que el archivo toma de lo que ya existe: corrido entero, no queda
     * tomada ninguna otra tabla, salvo el catalogo de disponibilidad, donde solo inserta, y la del
     * rastro, que nadie ve hasta que confirma.
     */
    @Test
    void theWholeFile_takesNoOtherTableThanTheFleet_users_theStatuses_andItsOwn() throws SQLException {
        inFreshMigration(connection -> assertEquals(List.of("escort_vehicles", "fleet_unit_audit_logs",
            "resource_statuses", "tractors", "trailers", "users"), textsOf(connection,
            "SELECT DISTINCT c.relname FROM pg_locks l JOIN pg_class c ON c.oid = l.relation"
                + " WHERE l.pid = pg_backend_pid() AND c.relkind = 'r' AND c.relnamespace <> 'pg_catalog'::regnamespace"
                + " ORDER BY 1")));
    }

    /**
     * Contra una sesion que sostiene una de las tablas: la migracion reintenta sin hacer cola y entre
     * dos intentos no retiene ninguna, asi que una lectura nueva de tractos no la espera. La ultima
     * fila sostiene {@code users} como quien la escribe, que es lo que frena al segundo bloqueo.
     */
    @ParameterizedTest
    @ValueSource(strings = {"SELECT count(*) FROM public.tractors", "SELECT count(*) FROM public.escort_vehicles",
        "LOCK TABLE public.users IN ROW EXCLUSIVE MODE"})
    void theLockOfTheFile_retriesWithoutQueueing_whileAnotherSessionHoldsATable(String held) throws Exception {
        String lockBlock = firstStatementOf(MIGRATION);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try (Connection holder = dataSource.getConnection();
             Connection migration = dataSource.getConnection();
             Connection observer = dataSource.getConnection();
             Connection newReader = dataSource.getConnection()) {
            holder.setAutoCommit(false);
            migration.setAutoCommit(false);
            newReader.setAutoCommit(false);
            try {
                execute(holder, "SET LOCAL lock_timeout = '3s'");
                execute(holder, held);
                // Tope de sentencia y no de bloqueo: el bloque atrapa el fin de un lock_timeout y lo
                // reintenta. Asi, un bloqueo que vuelva a hacer cola hace fallar el caso, no la suite.
                execute(migration, "SET LOCAL statement_timeout = '20s'");
                int migrationPid = backendPid(migration);

                Future<?> locked = executor.submit(() -> {
                    execute(migration, lockBlock);
                    return null;
                });
                assertTrue(awaitRetry(observer, migrationPid, locked),
                    "la migracion tiene que estar reintentando antes de la lectura nueva");
                assertEquals(0, lockWaitSamples(observer, migrationPid, 300),
                    "la migracion espero en la cola en vez de reintentar");

                execute(newReader, "SET LOCAL lock_timeout = '3s'");
                long startNanos = System.nanoTime();
                assertDoesNotThrow(() -> execute(newReader, "SELECT count(*) FROM public.tractors"));
                long waitedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
                assertTrue(waitedMillis < 1000, "la lectura nueva espero " + waitedMillis + " ms");
                newReader.rollback();
                holder.rollback();
                assertDoesNotThrow(() -> locked.get(10, TimeUnit.SECONDS));
            } finally {
                newReader.rollback();
                holder.rollback();
                migration.rollback();
            }
        } finally {
            executor.shutdownNow();
            if (!executor.awaitTermination(10, TimeUnit.SECONDS)) {
                System.err.println("AVISO: quedo un hilo vivo del caso del bloqueo de la V020");
            }
        }
    }

    /** Solo se reintenta el bloqueo no disponible: otro error sale en el acto con su causa. */
    @Test
    void theLockOfTheFile_retriesOnlyTheLockNotAvailable() throws Exception {
        String missingTable = shortLockBlock()
            .replace("LOCK TABLE public.users IN", "LOCK TABLE public.ztest_missing IN");
        try (Connection migration = dataSource.getConnection()) {
            migration.setAutoCommit(false);
            try {
                execute(migration, "SET LOCAL statement_timeout = '20s'");

                PSQLException failed = assertThrows(PSQLException.class, () -> execute(migration, missingTable));
                assertEquals("42P01", failed.getSQLState(), failed.getServerErrorMessage().getMessage());
            } finally {
                migration.rollback();
            }
        }
    }

    /** Si una tabla sigue tomada, el bloque se rinde con su mensaje en vez de seguir de largo. */
    @ParameterizedTest
    @ValueSource(strings = {"SELECT count(*) FROM public.trailers", "LOCK TABLE public.users IN ROW EXCLUSIVE MODE"})
    void theLockOfTheFile_givesUpWithItsMessage_whenATableStaysTaken(String held) throws Exception {
        String lockBlock = firstStatementOf(MIGRATION);
        // 600 intentos con 50 ms entre uno y otro son los 30 s que dice el mensaje.
        assertTrue(lockBlock.contains("FOR attempt IN 1..600 LOOP"), "el tope del archivo cambio");
        assertTrue(lockBlock.contains("PERFORM pg_sleep(0.05);"), "la pausa del archivo cambio");
        try (Connection holder = dataSource.getConnection();
             Connection migration = dataSource.getConnection()) {
            holder.setAutoCommit(false);
            migration.setAutoCommit(false);
            try {
                execute(holder, held);
                execute(migration, "SET LOCAL statement_timeout = '20s'");

                PSQLException gaveUp = assertThrows(PSQLException.class, () -> execute(migration, shortLockBlock()));
                assertEquals("P0001", gaveUp.getSQLState());
                assertEquals("no se pudieron tomar las tablas de flota en 30 s",
                    gaveUp.getServerErrorMessage().getMessage());
            } finally {
                migration.rollback();
                holder.rollback();
            }
        }
    }

    // ---------- fixtures ------------------------------------------------------------------------

    private static void deleteTheConfirmedPlate(Connection connection) throws SQLException {
        execute(connection, "SET LOCAL lock_timeout = '5s'");
        execute(connection, "DELETE FROM public.tractors WHERE plate = 'ZF9901'");
        execute(connection, "DELETE FROM public.trailers WHERE plate = 'ZF9901'");
        connection.commit();
    }

    /** Deshace la migracion y corre el archivo entero, en la transaccion del caso. */
    private void inFreshMigration(SqlBlock block) throws SQLException {
        inRollback(connection -> {
            undoTheMigration(connection);
            runMigration(connection);
            block.run(connection);
        });
    }

    /** El bloque del bloqueo del archivo con tres intentos en vez de seiscientos. */
    private static String shortLockBlock() throws IOException {
        return firstStatementOf(MIGRATION).replace("FOR attempt IN 1..600 LOOP", "FOR attempt IN 1..3 LOOP");
    }

    /**
     * Deshace el archivo, salvo las filas del catalogo de disponibilidad, que pueden estar en uso.
     * Antes deshace la migracion que vino despues: el archivo se mide sobre el esquema en que corre.
     */
    private void undoTheMigration(Connection connection) throws SQLException {
        undoTrailerFamily(connection);
        execute(connection, "SET LOCAL lock_timeout = '5s'");
        execute(connection, "DROP TABLE public.fleet_unit_audit_logs");
        for (String table : TABLES) {
            boolean hasYear = !table.equals("trailers");
            execute(connection, "DROP TRIGGER " + table + "_plate_unique ON public." + table);
            execute(connection, "ALTER TABLE public." + table
                + " DROP CONSTRAINT chk_" + table + "_plate_format, DROP CONSTRAINT chk_" + table + "_detail,"
                + " DROP CONSTRAINT chk_" + table + "_deactivation,"
                + (hasYear ? " DROP CONSTRAINT chk_" + table + "_year," : " DROP COLUMN brand,")
                + (table.equals("escort_vehicles") ? "" : " DROP COLUMN updated_at,")
                + " DROP COLUMN detail, DROP COLUMN created_by, DROP COLUMN updated_by,"
                + " DROP COLUMN deactivation_reason, DROP COLUMN deactivated_at, DROP COLUMN deactivated_by");
        }
        execute(connection, "DROP FUNCTION public.fleet_plate_unique()");
    }

    private void runMigration(Connection connection) throws SQLException {
        try (InputStream in = Thread.currentThread().getContextClassLoader().getResourceAsStream(MIGRATION)) {
            assertNotNull(in, "no se encontro " + MIGRATION);
            execute(connection, new String(in.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new SQLException(e);
        }
    }

    /** Un alta por SQL con lo minimo de cada tabla, activa y disponible, mas las columnas del caso. */
    private static String insertUnit(String table, String plate, String moreColumns, String moreValues) {
        boolean trailer = table.equals("trailers");
        return "INSERT INTO public." + table + " (plate, " + (trailer ? "type, " : "") + "status_id, is_active"
            + moreColumns + ") VALUES ('" + plate + "', " + (trailer ? "'ZTEST', " : "") + AVAILABLE + ", true"
            + moreValues + ")";
    }

    /** Para los casos que escriben sobre lo que dejo Flyway, donde la carreta ya lleva familia. */
    private static String insertTrailerWithItsFamily(String plate) {
        return insertUnit("trailers", plate, ", family", ", 'PLATAFORMA'");
    }

    private static String insertTrailRow(String units, String changeType, String changedBy) {
        return "INSERT INTO public.fleet_unit_audit_logs (tractor_id, trailer_id, escort_vehicle_id, change_type,"
            + " changed_by) VALUES (" + units + ", " + changeType + ", " + changedBy + ")";
    }

    /** Las filas de cada tabla, con las columnas que ya tenia antes del archivo. */
    private static Map<String, String> loadedRows(Connection connection) throws SQLException {
        Map<String, String> rows = new LinkedHashMap<>();
        rows.put("tractors", textOf(connection, "SELECT string_agg(ROW(id, plate, brand, model, year, status_id,"
            + " is_active, created_at)::text, ';' ORDER BY id) FROM public.tractors"));
        rows.put("trailers", textOf(connection, "SELECT string_agg(ROW(id, plate, type, status_id, is_active,"
            + " created_at)::text, ';' ORDER BY id) FROM public.trailers"));
        rows.put("escort_vehicles", textOf(connection, "SELECT string_agg(ROW(id, plate, brand, model, year,"
            + " status_id, is_active, created_at, updated_at)::text, ';' ORDER BY id) FROM public.escort_vehicles"));
        return rows;
    }

    private static Map<String, List<String>> columnsByTable(Connection connection) throws SQLException {
        return columnsByTable(connection, TABLES.toArray(String[]::new));
    }

    /** Cada columna con su tipo, si admite nulo y su valor por omision, por nombre. */
    private static Map<String, List<String>> columnsByTable(Connection connection, String... tables)
            throws SQLException {
        Map<String, List<String>> columns = new LinkedHashMap<>();
        for (String table : tables) {
            columns.put(table, textsOf(connection, "SELECT column_name || '|' || data_type"
                + " || coalesce('(' || character_maximum_length || ')', '') || '|' || is_nullable || '|'"
                + " || coalesce(column_default, '-') FROM information_schema.columns WHERE table_schema = 'public'"
                + " AND table_name = '" + table + "' ORDER BY column_name COLLATE \"C\""));
        }
        return columns;
    }

    /**
     * Las columnas de la tabla con clave foranea de una columna hacia el id de la otra, por nombre.
     * Solo las que frenan el borrado y el cambio de la fila referida: ninguna arrastra en cascada.
     */
    private static List<String> foreignKeysOf(Connection connection, String table, String referenced)
            throws SQLException {
        return textsOf(connection, "SELECT a.attname FROM pg_constraint k"
            + " JOIN pg_attribute a ON a.attrelid = k.conrelid AND a.attnum = k.conkey[1]"
            + " WHERE k.contype = 'f' AND k.conrelid = 'public." + table + "'::regclass"
            + " AND k.confrelid = 'public." + referenced + "'::regclass AND cardinality(k.conkey) = 1"
            + " AND k.confdeltype = 'a' AND k.confupdtype = 'a'"
            + " AND k.confkey = ARRAY[(SELECT attnum FROM pg_attribute WHERE attrelid = 'public." + referenced
            + "'::regclass AND attname = 'id')] ORDER BY 1");
    }

    private static List<String> with(List<String> values, String... more) {
        List<String> all = new ArrayList<>(values);
        all.addAll(List.of(more));
        all.sort(null);
        return all;
    }

    /** Corre la sentencia esperando su rechazo y deja la transaccion donde estaba. */
    private static PSQLException rejected(Connection connection, String sql) throws SQLException {
        Savepoint before = connection.setSavepoint();
        PSQLException rejected = assertThrows(PSQLException.class, () -> execute(connection, sql), sql);
        connection.rollback(before);
        return rejected;
    }

    private void inRollback(SqlBlock block) throws SQLException {
        try (Connection connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            try {
                block.run(connection);
            } finally {
                connection.rollback();
            }
        }
    }

    @FunctionalInterface
    private interface SqlBlock {
        void run(Connection connection) throws SQLException;
    }

    private static void execute(Connection connection, String sql) throws SQLException {
        try (Statement st = connection.createStatement()) {
            st.execute(sql);
        }
    }

    private static int intOf(Connection connection, String sql) throws SQLException {
        try (Statement st = connection.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            assertTrue(rs.next(), "sin resultado: " + sql);
            int value = rs.getInt(1);
            assertFalse(rs.wasNull(), "nulo: " + sql);
            return value;
        }
    }

    private static String textOf(Connection connection, String sql) throws SQLException {
        try (Statement st = connection.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            assertTrue(rs.next(), "sin resultado: " + sql);
            return rs.getString(1);
        }
    }

    private static List<String> textsOf(Connection connection, String sql) throws SQLException {
        List<String> values = new ArrayList<>();
        try (Statement st = connection.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                values.add(rs.getString(1));
            }
        }
        return values;
    }
}
