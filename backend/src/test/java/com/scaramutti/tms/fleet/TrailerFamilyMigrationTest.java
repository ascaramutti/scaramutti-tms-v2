package com.scaramutti.tms.fleet;

import com.scaramutti.tms.fleet.model.TrailerFamily;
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
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static com.scaramutti.tms.support.LockWaiters.backendPid;
import static com.scaramutti.tms.support.MigrationLocks.awaitRetry;
import static com.scaramutti.tms.support.MigrationLocks.firstStatementOf;
import static com.scaramutti.tms.support.MigrationLocks.lockWaitSamples;
import static com.scaramutti.tms.support.MigrationLocks.tablesLockedBy;
import static com.scaramutti.tms.support.TrailerFamilyUndo.undoTrailerFamily;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Cubre la migracion que da a cada carreta su familia: la conversion de cada escritura del tipo, lo
 * que deja en la fila, el aborto ante una escritura sin fila, la columna nueva y el bloqueo.
 *
 * <p>Los casos del archivo deshacen la migracion y la vuelven a correr dentro de una transaccion
 * que termina en {@code rollback}: asi se mide el archivo y no lo que dejo Flyway.
 */
@QuarkusTest
class TrailerFamilyMigrationTest {

    private static final String MIGRATION = "db/migration/V021__public_trailers_family.sql";
    private static final String AVAILABLE =
        "(SELECT min(id) FROM public.resource_statuses WHERE lower(name) = 'available')";
    private static final String OURS = " FROM public.trailers WHERE plate LIKE 'ZM%'";

    /** Una flota inventada: cada escritura con cuantas carretas la llevan, su familia y su descripcion. */
    private static final List<String> LOADED_FLEET = List.of(
        "PLATAFORMA|2|PLATAFORMA|-",
        "PLATAFORMA EXTENSIBLE|3|PLATAFORMA_EXTENSIBLE|-",
        "PLATAFORMA CONTAINERA|1|PLATAFORMA_CONTAINERA|-",
        "CAMABAJA|2|CAMABAJA|-",
        "camabaja|1|CAMABAJA|-",
        "CAMABAJA CONTAINERA 40|1|CAMABAJA|containera 40",
        "CAMABAJA MODULAR EXTENSIBLE|1|CAMABAJA|modular extensible",
        "CAMABAJA PALOTE|1|CAMABAJA|palote",
        "CAMACUNA|2|CAMACUNA|-",
        "CAMACUNA C/ MOTOR 45|1|CAMACUNA|c/ motor 45",
        "CAMACUNA EXTENSIBLE|1|CAMACUNA|extensible",
        "CAMACUNA C/ MOTOR 35|1|CAMACUNA|c/ motor 35",
        "CAMACUNA C/ MOTOR 35 / CONTAINERA 20|1|CAMACUNA|c/ motor 35 / containera 20",
        "CAMACUNA CONTAINERA 20|1|CAMACUNA|containera 20",
        "CAMACUNA PILOTERA|1|CAMACUNA|pilotera",
        "MODULAR|4|MODULAR|-");

    @Inject
    DataSource dataSource;

    /** Lo que dejo Flyway. */
    @Test
    void theMigration_isAppliedExactlyOnce() throws SQLException {
        inRollback(connection -> assertEquals(1, intOf(connection,
            "SELECT count(*) FROM flyway_schema_history WHERE version = '021' AND success")));
    }

    // ---------- la conversion ---------------------------------------------------------------------

    /**
     * Cada escritura cae en su familia con su descripcion, este la carreta activa o de baja, y la
     * flota entera da sus totales por familia. De la fila no cambia nada mas: el tipo queda con el
     * texto original.
     */
    @Test
    void theFile_givesEachLoadedTrailerItsFamilyAndItsDetail_andLeavesTheRestOfTheRow() throws SQLException {
        inRollback(connection -> {
            undoTrailerFamily(connection);
            List<String> expected = new ArrayList<>();
            int plate = 1000;
            for (String writing : LOADED_FLEET) {
                String[] parts = writing.split("\\|");
                for (int trailer = 0; trailer < Integer.parseInt(parts[1]); trailer++) {
                    String loaded = insertLoadedTrailer("ZM" + plate, parts[0]);
                    execute(connection, plate++ % 3 == 0 ? loaded.replace(", true,", ", false,") : loaded);
                }
                expected.add(writing);
            }
            String restOfTheRow = "SELECT string_agg(ROW(id, plate, type, brand, status_id, is_active, created_by,"
                + " updated_by, created_at, updated_at, deactivation_reason, deactivated_at, deactivated_by)::text,"
                + " ';' ORDER BY id)" + OURS;
            String before = textOf(connection, restOfTheRow);
            runMigration(connection);

            assertEquals(sorted(expected), sorted(textsOf(connection, "SELECT type || '|' || count(*) || '|'"
                + " || family || '|' || coalesce(detail, '-')" + OURS + " GROUP BY type, family, detail")));
            assertEquals(List.of("CAMABAJA=6", "CAMACUNA=8", "MODULAR=4", "PLATAFORMA=2",
                "PLATAFORMA_CONTAINERA=1", "PLATAFORMA_EXTENSIBLE=3"), sorted(textsOf(connection,
                "SELECT family || '=' || count(*)" + OURS + " GROUP BY family")));
            assertEquals(8, intOf(connection, "SELECT count(*)" + OURS + " AND NOT is_active"));
            assertEquals(before, textOf(connection, restOfTheRow));
        });
    }

    @ParameterizedTest
    @CsvSource({"Cama Baja,CAMABAJA", "Cama Cuna,CAMACUNA", "ZTEST,PLATAFORMA"})
    void aWritingOfADevelopmentBase_orLeftByTheTests_fallsInItsFamily_withoutDetail(String written, String family)
            throws SQLException {
        inRollback(connection -> {
            undoTrailerFamily(connection);
            execute(connection, insertLoadedTrailer("ZM1000", written));
            runMigration(connection);

            assertEquals(written + "|" + family + "|-", textOf(connection,
                "SELECT type || '|' || family || '|' || coalesce(detail, '-')" + OURS));
        });
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"'  CAMABAJA  '|CAMABAJA|-", "plataforma  Extensible|PLATAFORMA_EXTENSIBLE|-",
        "'Camacuna   c/ motor\t45'|CAMACUNA|c/ motor 45", "' camabaja   PALOTE '|CAMABAJA|palote"})
    void aWriting_isComparedInUppercase_withoutEdgeSpaces_andWithSingleSpaces(String written, String family,
            String detail) throws SQLException {
        inRollback(connection -> {
            undoTrailerFamily(connection);
            execute(connection, insertLoadedTrailer("ZM1000", written));
            runMigration(connection);

            assertEquals(written + "|" + family + "|" + detail, textOf(connection,
                "SELECT type || '|' || family || '|' || coalesce(detail, '-')" + OURS));
        });
    }

    /** Una escritura que la tabla ganara de mas dejaria de abortar sin que ningun otro caso lo viera. */
    @Test
    void theConversionTable_holdsTheWritingsOfTheseCases_andNoOther() throws SQLException {
        inFreshMigration(connection -> {
            Set<String> withARow = new TreeSet<>(List.of("CAMA BAJA", "CAMA CUNA", "ZTEST"));
            LOADED_FLEET.forEach(writing -> withARow.add(writing.split("\\|")[0].toUpperCase(Locale.ROOT)));

            assertEquals(List.copyOf(withARow),
                sorted(textsOf(connection, "SELECT written FROM trailer_type_conversion")));
        });
    }

    /** La descripcion que tuviera la carreta se reemplaza por la de su fila, tambien por la vacia. */
    @Test
    void theFile_replacesADetailLoadedBefore_withTheOneOfItsRow() throws SQLException {
        inRollback(connection -> {
            undoTrailerFamily(connection);
            execute(connection, insertLoadedTrailer("ZM1000", "CAMACUNA PILOTERA"));
            execute(connection, insertLoadedTrailer("ZM1001", "MODULAR"));
            execute(connection, "UPDATE public.trailers SET detail = 'cargada antes' WHERE plate LIKE 'ZM%'");
            runMigration(connection);

            assertEquals(List.of("ZM1000|pilotera", "ZM1001|-"), textsOf(connection,
                "SELECT plate || '|' || coalesce(detail, '-')" + OURS + " ORDER BY plate"));
        });
    }

    // ---------- el aborto ---------------------------------------------------------------------------

    /** Una escritura sin fila aborta, y el mensaje nombra cada una tal como esta escrita, una vez. */
    @Test
    void theFile_aborts_namingEveryWritingWithoutARow() throws SQLException {
        inRollback(connection -> {
            undoTrailerFamily(connection);
            execute(connection, insertLoadedTrailer("ZM1000", "CAMABAJA"));
            execute(connection, insertLoadedTrailer("ZM1001", "zb sin fila"));
            execute(connection, insertLoadedTrailer("ZM1002", "ZA SIN  FILA"));
            execute(connection, insertLoadedTrailer("ZM1003", "ZA SIN  FILA"));

            PSQLException aborted = assertThrows(PSQLException.class, () -> runMigration(connection));
            assertEquals("P0001", aborted.getSQLState());
            assertEquals("tipos de carreta sin fila en la tabla de conversion: \"ZA SIN  FILA\", \"zb sin fila\"",
                aborted.getServerErrorMessage().getMessage());
        });
    }

    /** Ninguna escritura cae en una familia por descarte ni por parecido. */
    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "CAMABAJAS", "CAMA", "PLATAFORMA_EXTENSIBLE", "\tCAMABAJA"})
    void theFile_aborts_whenAWritingIsBlank_orOnlyLooksLikeOneOfTheTable(String written) throws SQLException {
        inRollback(connection -> {
            undoTrailerFamily(connection);
            execute(connection, insertLoadedTrailer("ZM1000", written));

            PSQLException aborted = assertThrows(PSQLException.class, () -> runMigration(connection));
            assertEquals("P0001", aborted.getSQLState());
            assertTrue(aborted.getServerErrorMessage().getMessage().contains("\"" + written + "\""),
                aborted.getServerErrorMessage().getMessage());
        });
    }

    // ---------- la columna -------------------------------------------------------------------------

    @Test
    void theFile_addsTheFamily_andLeavesTheTypeOptional() throws SQLException {
        inRollback(connection -> {
            undoTrailerFamily(connection);
            List<String> before = columnsOfTheTrailers(connection);
            List<String> checksBefore = checksOfTheTrailers(connection);
            runMigration(connection);
            List<String> after = columnsOfTheTrailers(connection);
            List<String> checks = checksOfTheTrailers(connection);

            List<String> gone = new ArrayList<>(before);
            gone.removeAll(after);
            after.removeAll(before);
            checks.removeAll(checksBefore);
            assertEquals(List.of("type|character varying(50)|NO|-"), gone);
            assertEquals(List.of("family|character varying(30)|NO|-", "type|character varying(50)|YES|-"), after);
            assertEquals(List.of("chk_trailers_family|validada"), checks);
        });
    }

    @Test
    void theFamily_isMandatory_andOneOfTheListOfTheModule() throws SQLException {
        inFreshMigration(connection -> {
            PSQLException missing = rejected(connection, "INSERT INTO public.trailers (plate, status_id, is_active)"
                + " VALUES ('ZM1000', " + AVAILABLE + ", true)");
            assertEquals("23502", missing.getSQLState());
            assertEquals("family", missing.getServerErrorMessage().getColumn());
            for (String outOfTheList : List.of("camabaja", "CAMA BAJA", "PLATAFORMA EXTENSIBLE", "ZTEST", "")) {
                PSQLException rejected = rejected(connection, insertTrailer("ZM1000", outOfTheList));
                assertEquals("23514", rejected.getSQLState(), outOfTheList);
                assertEquals("chk_trailers_family", rejected.getServerErrorMessage().getConstraint(), outOfTheList);
            }

            int plate = 1000;
            for (TrailerFamily family : TrailerFamily.values()) {
                execute(connection, insertTrailer("ZM" + plate++, family.name()));
            }
            assertEquals(TrailerFamily.values().length, intOf(connection, "SELECT count(*)" + OURS
                + " AND type IS NULL AND detail IS NULL"));
        });
    }

    // ---------- el bloqueo -------------------------------------------------------------------------

    @Test
    void theLockOfTheFile_takesTheTrailers_withoutQueueing() throws IOException {
        String lockBlock = firstStatementOf(MIGRATION);

        assertEquals(List.of("public.trailers"), tablesLockedBy(lockBlock));
        assertTrue(lockBlock.contains("LOCK TABLE public.trailers IN ACCESS EXCLUSIVE MODE NOWAIT;"), lockBlock);
    }

    /**
     * El bloqueo cubre todo lo que el archivo toma de lo que ya existe: corrido entero, ninguna otra
     * tabla queda tomada en un modo que frene una escritura, salvo la temporal, que es de su sesion.
     * Los dos modos de lectura quedan afuera: los toman el alta de la carreta del caso y la clave
     * foranea de las filas que el deshacer reescribio en esta misma transaccion, que la conversion
     * vuelve a comprobar. Ya desplegada no las recomprueba.
     */
    @Test
    void theWholeFile_holdsNoOtherTableAgainstWrites_butTheTrailers_andItsOwnTemporaryOne() throws SQLException {
        inRollback(connection -> {
            execute(connection, insertTrailer("ZM1000", "CAMACUNA"));
            undoTrailerFamily(connection);
            runMigration(connection);

            assertEquals(List.of("temporal trailer_type_conversion", "trailers"), textsOf(connection,
                "SELECT DISTINCT CASE c.relpersistence WHEN 't' THEN 'temporal ' ELSE '' END || c.relname"
                    + " FROM pg_locks l JOIN pg_class c ON c.oid = l.relation WHERE l.pid = pg_backend_pid()"
                    + " AND c.relkind = 'r' AND c.relnamespace <> 'pg_catalog'::regnamespace"
                    + " AND l.mode NOT IN ('AccessShareLock', 'RowShareLock') ORDER BY 1"));
        });
    }

    /**
     * Contra una sesion que lee la tabla: la migracion reintenta sin hacer cola y entre dos intentos
     * no la retiene, asi que una lectura nueva no la espera.
     */
    @Test
    void theLockOfTheFile_retriesWithoutQueueing_whileAnotherSessionHoldsTheTable() throws Exception {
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
                execute(holder, "SELECT count(*) FROM public.trailers");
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
                assertDoesNotThrow(() -> execute(newReader, "SELECT count(*) FROM public.trailers"));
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
                System.err.println("AVISO: quedo un hilo vivo del caso del bloqueo de la V021");
            }
        }
    }

    @Test
    void theLockOfTheFile_retriesOnlyTheLockNotAvailable() throws Exception {
        String missingTable = shortLockBlock().replace("public.trailers", "public.ztest_missing");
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

    @Test
    void theLockOfTheFile_givesUpWithItsMessage_whenTheTableStaysTaken() throws Exception {
        String lockBlock = firstStatementOf(MIGRATION);
        // 600 intentos con 50 ms entre uno y otro son los 30 s que dice el mensaje.
        assertTrue(lockBlock.contains("FOR attempt IN 1..600 LOOP"), "el tope del archivo cambio");
        assertTrue(lockBlock.contains("PERFORM pg_sleep(0.05);"), "la pausa del archivo cambio");
        try (Connection holder = dataSource.getConnection();
             Connection migration = dataSource.getConnection()) {
            holder.setAutoCommit(false);
            migration.setAutoCommit(false);
            try {
                execute(holder, "SELECT count(*) FROM public.trailers");
                execute(migration, "SET LOCAL statement_timeout = '20s'");

                PSQLException gaveUp = assertThrows(PSQLException.class, () -> execute(migration, shortLockBlock()));
                assertEquals("P0001", gaveUp.getSQLState());
                assertEquals("no se pudo tomar public.trailers en 30 s", gaveUp.getServerErrorMessage().getMessage());
            } finally {
                migration.rollback();
                holder.rollback();
            }
        }
    }

    // ---------- el deshacer de los tests -------------------------------------------------------------

    /** Una carreta cargada despues de la migracion no tiene tipo: deshecha y vuelta a correr, sigue en su familia. */
    @Test
    void aTrailerLoadedAfterTheMigration_keepsItsFamily_whenTheFileIsUndoneAndRunAgain() throws SQLException {
        inRollback(connection -> {
            List<String> loaded = new ArrayList<>();
            int plate = 1000;
            for (TrailerFamily family : TrailerFamily.values()) {
                execute(connection, insertTrailer("ZM" + plate, family.name()));
                loaded.add("ZM" + plate++ + "|" + family.name());
            }
            undoTrailerFamily(connection);
            runMigration(connection);

            assertEquals(loaded, textsOf(connection, "SELECT plate || '|' || family" + OURS + " ORDER BY plate"));
        });
    }

    // ---------- fixtures ------------------------------------------------------------------------

    /** Deshace la migracion y corre el archivo entero, en la transaccion del caso. */
    private void inFreshMigration(SqlBlock block) throws SQLException {
        inRollback(connection -> {
            undoTrailerFamily(connection);
            runMigration(connection);
            block.run(connection);
        });
    }

    /** El bloque del bloqueo del archivo con tres intentos en vez de seiscientos. */
    private static String shortLockBlock() throws IOException {
        return firstStatementOf(MIGRATION).replace("FOR attempt IN 1..600 LOOP", "FOR attempt IN 1..3 LOOP");
    }

    private void runMigration(Connection connection) throws SQLException {
        try (InputStream in = Thread.currentThread().getContextClassLoader().getResourceAsStream(MIGRATION)) {
            assertNotNull(in, "no se encontro " + MIGRATION);
            execute(connection, new String(in.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new SQLException(e);
        }
    }

    /** Una carreta como estaba antes del archivo: con su tipo escrito y sin familia. */
    private static String insertLoadedTrailer(String plate, String written) {
        return "INSERT INTO public.trailers (plate, type, status_id, is_active, created_at, updated_at) VALUES ('"
            + plate + "', '" + written + "', " + AVAILABLE + ", true, TIMESTAMPTZ '2024-01-02 00:00:00+00',"
            + " TIMESTAMPTZ '2024-03-04 00:00:00+00')";
    }

    private static String insertTrailer(String plate, String family) {
        return "INSERT INTO public.trailers (plate, family, status_id, is_active) VALUES ('" + plate + "', '"
            + family + "', " + AVAILABLE + ", true)";
    }

    /** Cada columna de la tabla con su tipo, si admite nulo y su valor por omision. */
    private static List<String> columnsOfTheTrailers(Connection connection) throws SQLException {
        return textsOf(connection, "SELECT column_name || '|' || data_type"
            + " || coalesce('(' || character_maximum_length || ')', '') || '|' || is_nullable || '|'"
            + " || coalesce(column_default, '-') FROM information_schema.columns WHERE table_schema = 'public'"
            + " AND table_name = 'trailers' ORDER BY column_name COLLATE \"C\"");
    }

    private static List<String> checksOfTheTrailers(Connection connection) throws SQLException {
        return textsOf(connection, "SELECT conname || CASE WHEN convalidated THEN '|validada' ELSE '|sin validar' END"
            + " FROM pg_constraint WHERE contype = 'c' AND conrelid = 'public.trailers'::regclass ORDER BY 1");
    }

    private static List<String> sorted(List<String> values) {
        List<String> sorted = new ArrayList<>(values);
        sorted.sort(null);
        return sorted;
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
                // Antes de la primera escritura del caso: sin tope, espera lo que dure otra sesion.
                execute(connection, "SET LOCAL lock_timeout = '5s'");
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
            return rs.getInt(1);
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
