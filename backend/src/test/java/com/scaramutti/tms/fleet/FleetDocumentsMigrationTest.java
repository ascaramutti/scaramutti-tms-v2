package com.scaramutti.tms.fleet;

import com.scaramutti.tms.fleet.model.FleetDocumentRequirement;
import com.scaramutti.tms.fleet.model.FleetDocumentType;
import com.scaramutti.tms.fleet.model.FleetUnitKind;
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
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static com.scaramutti.tms.support.LockWaiters.backendPid;
import static com.scaramutti.tms.support.MigrationLocks.awaitRetry;
import static com.scaramutti.tms.support.MigrationLocks.firstStatementOf;
import static com.scaramutti.tms.support.MigrationLocks.lockWaitSamples;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Cubre la migracion de los documentos de la flota: la tabla que deja, cada restriccion, el tipo que
 * suma al rastro y el bloqueo.
 *
 * <p>Los casos del archivo deshacen la migracion y la vuelven a correr dentro de una transaccion
 * que termina en {@code rollback}: asi se mide el archivo y no lo que dejo Flyway.
 */
@QuarkusTest
class FleetDocumentsMigrationTest {

    private static final String MIGRATION = "db/migration/V022__public_fleet_documents.sql";
    private static final String AVAILABLE =
        "(SELECT min(id) FROM public.resource_statuses WHERE lower(name) = 'available')";
    private static final String ANY_ACCOUNT = "(SELECT min(id) FROM public.users)";
    private static final String NO_ACCOUNT = "(SELECT max(id) + 1 FROM public.users)";
    private static final String TRACTOR = "(SELECT id FROM public.tractors WHERE plate = 'ZM2201')";
    private static final String TRAILER = "(SELECT id FROM public.trailers WHERE plate = 'ZM2202')";
    private static final String ESCORT = "(SELECT id FROM public.escort_vehicles WHERE plate = 'ZM2203')";
    private static final String OF_THE_ESCORT = "NULL, NULL, " + ESCORT;
    private static final String WRITE_OF_THE_TRACTORS = "LOCK TABLE public.tractors IN ROW EXCLUSIVE MODE";
    private static final String READ_OF_THE_TRAIL = "SELECT count(*) FROM public.fleet_unit_audit_logs";

    @Inject
    DataSource dataSource;

    /** Lo que dejo Flyway. */
    @Test
    void theMigration_isAppliedExactlyOnce() throws SQLException {
        inRollback(connection -> assertEquals(1, intOf(connection,
            "SELECT count(*) FROM flyway_schema_history WHERE version = '022' AND success")));
    }

    // ---------- la tabla ---------------------------------------------------------------------------

    @Test
    void theFile_leavesTheDocumentsTable() throws SQLException {
        inFreshMigration(connection -> {
            assertEquals(List.of("corrected_at|timestamp with time zone|YES|-", "corrected_by|integer|YES|-",
                "doc_type|character varying(30)|NO|-", "escort_vehicle_id|integer|YES|-", "expires_on|date|NO|-",
                "id|bigint|NO|nextval('fleet_documents_id_seq'::regclass)",
                "registered_at|timestamp with time zone|NO|now()", "registered_by|integer|NO|-",
                "tractor_id|integer|YES|-", "trailer_id|integer|YES|-"),
                columnsOf(connection, "fleet_documents"));
            assertEquals("PRIMARY KEY (id)", textOf(connection, "SELECT pg_get_constraintdef(oid) FROM pg_constraint"
                + " WHERE conrelid = 'public.fleet_documents'::regclass AND contype = 'p'"));
            assertEquals(List.of("corrected_by", "registered_by"), foreignKeysTo(connection, "users"));
            assertEquals(List.of("tractor_id"), foreignKeysTo(connection, "tractors"));
            assertEquals(List.of("trailer_id"), foreignKeysTo(connection, "trailers"));
            assertEquals(List.of("escort_vehicle_id"), foreignKeysTo(connection, "escort_vehicles"));
            assertEquals(5, intOf(connection, "SELECT count(*) FROM pg_constraint WHERE contype = 'f'"
                + " AND conrelid = 'public.fleet_documents'::regclass"));
            assertEquals(List.of("chk_fleet_documents_applies|validada", "chk_fleet_documents_correction|validada",
                "chk_fleet_documents_expires_on|validada", "chk_fleet_documents_one_unit|validada",
                "chk_fleet_documents_type|validada"), textsOf(connection, "SELECT conname"
                + " || CASE WHEN convalidated THEN '|validada' ELSE '|sin validar' END FROM pg_constraint"
                + " WHERE contype = 'c' AND conrelid = 'public.fleet_documents'::regclass ORDER BY 1"));
            assertEquals(List.of(
                "CREATE INDEX idx_fleet_documents_escort ON public.fleet_documents USING btree"
                    + " (escort_vehicle_id, doc_type, id DESC) WHERE (escort_vehicle_id IS NOT NULL)",
                "CREATE INDEX idx_fleet_documents_tractor ON public.fleet_documents USING btree"
                    + " (tractor_id, doc_type, id DESC) WHERE (tractor_id IS NOT NULL)",
                "CREATE INDEX idx_fleet_documents_trailer ON public.fleet_documents USING btree"
                    + " (trailer_id, doc_type, id DESC) WHERE (trailer_id IS NOT NULL)"),
                textsOf(connection, "SELECT indexdef FROM pg_indexes WHERE schemaname = 'public'"
                    + " AND tablename = 'fleet_documents' AND indexname <> 'fleet_documents_pkey'"
                    + " ORDER BY indexname"));
            assertEquals(0, intOf(connection, "SELECT count(*) FROM public.fleet_documents"));
        });
    }

    // ---------- restricciones ---------------------------------------------------------------------

    /** Con un documento que los tres tipos de unidad llevan: asi solo decide la cuenta de unidades. */
    @Test
    void aDocument_belongsToExactlyOneUnit() throws SQLException {
        inFreshMigrationWithUnits(connection -> {
            for (String units : List.of("NULL, NULL, NULL", TRACTOR + ", " + TRAILER + ", NULL",
                TRACTOR + ", NULL, " + ESCORT, "NULL, " + TRAILER + ", " + ESCORT,
                TRACTOR + ", " + TRAILER + ", " + ESCORT)) {
                PSQLException rejected = rejected(connection, insertDocument(units, "'TECHNICAL_INSPECTION'"));
                assertEquals("23514", rejected.getSQLState(), units);
                assertEquals("chk_fleet_documents_one_unit", rejected.getServerErrorMessage().getConstraint(), units);
            }
            for (FleetUnitKind kind : FleetUnitKind.values()) {
                execute(connection, insertDocument(unitOf(kind), "'TECHNICAL_INSPECTION'"));
            }
            assertEquals(3, intOf(connection, "SELECT count(*) FROM public.fleet_documents"));
        });
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"-1, NULL, NULL|tractor_id", "NULL, -1, NULL|trailer_id",
        "NULL, NULL, -1|escort_vehicle_id"})
    void aDocument_belongsToAUnitThatExists(String units, String column) throws SQLException {
        inFreshMigration(connection -> {
            PSQLException rejected = rejected(connection, insertDocument(units, "'TECHNICAL_INSPECTION'"));
            assertEquals("23503", rejected.getSQLState());
            assertEquals("fleet_documents_" + column + "_fkey", rejected.getServerErrorMessage().getConstraint());
        });
    }

    /** Sobre un escolta, que lleva los cuatro: asi solo decide la lista de tipos. */
    @Test
    void theType_isMandatory_andOneOfTheListOfTheModule() throws SQLException {
        inFreshMigrationWithUnits(connection -> {
            PSQLException missing = rejected(connection, insertDocument(OF_THE_ESCORT, "NULL"));
            assertEquals("23502", missing.getSQLState());
            assertEquals("doc_type", missing.getServerErrorMessage().getColumn());
            for (String outOfTheList : List.of("soat", "Soat", "SOAT ", "TECHNICAL INSPECTION", "ZTEST", "")) {
                PSQLException rejected = rejected(connection, insertDocument(OF_THE_ESCORT, "'" + outOfTheList + "'"));
                assertEquals("23514", rejected.getSQLState(), outOfTheList);
                assertEquals("chk_fleet_documents_type", rejected.getServerErrorMessage().getConstraint(),
                    outOfTheList);
            }

            for (FleetDocumentType type : FleetDocumentType.values()) {
                execute(connection, insertDocument(OF_THE_ESCORT, "'" + type.name() + "'"));
            }
            assertEquals(FleetDocumentType.values().length,
                intOf(connection, "SELECT count(DISTINCT doc_type) FROM public.fleet_documents"));
        });
    }

    /** La tabla rechaza justo los documentos que el modulo dice que ese tipo de unidad no lleva. */
    @Test
    void theTable_rejectsTheDocumentsAKindOfUnitDoesNotCarry_andNoOther() throws SQLException {
        inFreshMigrationWithUnits(connection -> {
            List<String> rejectedCells = new ArrayList<>();
            for (FleetDocumentType type : FleetDocumentType.values()) {
                for (FleetUnitKind kind : FleetUnitKind.values()) {
                    String cell = type + " de " + kind;
                    String insert = insertDocument(unitOf(kind), "'" + type.name() + "'");
                    if (type.requirementFor(kind) == FleetDocumentRequirement.NOT_APPLICABLE) {
                        PSQLException rejected = rejected(connection, insert);
                        assertEquals("23514", rejected.getSQLState(), cell);
                        assertEquals("chk_fleet_documents_applies", rejected.getServerErrorMessage().getConstraint(),
                            cell);
                        rejectedCells.add(cell);
                    } else {
                        assertDoesNotThrow(() -> execute(connection, insert), cell);
                    }
                }
            }
            assertEquals(List.of("SOAT de TRAILER", "TINTED_WINDOWS_PERMIT de TRACTOR",
                "TINTED_WINDOWS_PERMIT de TRAILER"), rejectedCells);
            assertEquals(9, intOf(connection, "SELECT count(*) FROM public.fleet_documents"));
        });
    }

    @Test
    void theExpiry_isMandatory_andAnyDateFrom2000To2100_alsoAPastOne() throws SQLException {
        inFreshMigrationWithUnits(connection -> {
            PSQLException missing = rejected(connection, insertDocumentExpiring("NULL"));
            assertEquals("23502", missing.getSQLState());
            assertEquals("expires_on", missing.getServerErrorMessage().getColumn());
            for (String outside : List.of("1999-12-31", "2101-01-01", "0026-12-21", "20260-12-21")) {
                PSQLException rejected = rejected(connection, insertDocumentExpiring("DATE '" + outside + "'"));
                assertEquals("23514", rejected.getSQLState(), outside);
                assertEquals("chk_fleet_documents_expires_on", rejected.getServerErrorMessage().getConstraint(),
                    outside);
            }

            for (String inside : List.of("2000-01-01", "2100-12-31", "2019-05-06")) {
                execute(connection, insertDocumentExpiring("DATE '" + inside + "'"));
            }
            execute(connection, insertDocumentExpiring("CURRENT_DATE - 1"));
            assertEquals(4, intOf(connection, "SELECT count(*) FROM public.fleet_documents"));
        });
    }

    @Test
    void aDocument_alwaysHasWhoRegisteredIt_andIsBornWithItsMoment() throws SQLException {
        inFreshMigrationWithUnits(connection -> {
            PSQLException unsigned = rejected(connection, insertEscortDocument("NULL", "NULL", "NULL"));
            assertEquals("23502", unsigned.getSQLState());
            assertEquals("registered_by", unsigned.getServerErrorMessage().getColumn());
            PSQLException ofNobody = rejected(connection, insertEscortDocument(NO_ACCOUNT, "NULL", "NULL"));
            assertEquals("23503", ofNobody.getSQLState());
            assertEquals("fleet_documents_registered_by_fkey", ofNobody.getServerErrorMessage().getConstraint());

            execute(connection, insertEscortDocument(ANY_ACCOUNT, "NULL", "NULL"));
            assertEquals("t|-|-", textOf(connection, "SELECT concat_ws('|', registered_at = now(),"
                + " coalesce(corrected_by::text, '-'), coalesce(corrected_at::text, '-'))"
                + " FROM public.fleet_documents"));
        });
    }

    @Test
    void aCorrection_hasItsAuthorAndItsMoment_orNeither() throws SQLException {
        inFreshMigrationWithUnits(connection -> {
            for (String half : List.of(insertEscortDocument(ANY_ACCOUNT, ANY_ACCOUNT, "NULL"),
                insertEscortDocument(ANY_ACCOUNT, "NULL", "now()"))) {
                PSQLException rejected = rejected(connection, half);
                assertEquals("23514", rejected.getSQLState(), half);
                assertEquals("chk_fleet_documents_correction", rejected.getServerErrorMessage().getConstraint(),
                    half);
            }
            PSQLException ofNobody = rejected(connection, insertEscortDocument(ANY_ACCOUNT, NO_ACCOUNT, "now()"));
            assertEquals("23503", ofNobody.getSQLState());
            assertEquals("fleet_documents_corrected_by_fkey", ofNobody.getServerErrorMessage().getConstraint());

            execute(connection, insertEscortDocument(ANY_ACCOUNT, ANY_ACCOUNT, "now()"));
            execute(connection, insertEscortDocument(ANY_ACCOUNT, "NULL", "NULL"));
            assertEquals(List.of("f|f", "t|t"), textsOf(connection, "SELECT concat_ws('|', corrected_by IS NULL,"
                + " corrected_at IS NULL) FROM public.fleet_documents ORDER BY id"));
        });
    }

    /** Renovar es insertar: la tabla no pide un solo documento por unidad y tipo, y el vigente es el ultimo. */
    @Test
    void aUnit_holdsSeveralDocumentsOfTheSameType_andTheLastOneHasTheHighestId() throws SQLException {
        inFreshMigrationWithUnits(connection -> {
            execute(connection, insertDocumentExpiring("DATE '2026-01-01'"));
            execute(connection, insertDocumentExpiring("DATE '2027-01-01'"));
            execute(connection, insertDocumentExpiring("DATE '2025-01-01'"));

            assertEquals(List.of("2025-01-01", "2027-01-01", "2026-01-01"), textsOf(connection,
                "SELECT expires_on::text FROM public.fleet_documents WHERE escort_vehicle_id = " + ESCORT
                    + " AND doc_type = 'TECHNICAL_INSPECTION' ORDER BY id DESC"));
        });
    }

    @ParameterizedTest
    @CsvSource({"tractors,tractor_id", "trailers,trailer_id", "escort_vehicles,escort_vehicle_id"})
    void aUnitWithADocument_cannotBeDeleted(String table, String column) throws SQLException {
        inFreshMigrationWithUnits(connection -> {
            for (FleetUnitKind kind : FleetUnitKind.values()) {
                execute(connection, insertDocument(unitOf(kind), "'TECHNICAL_INSPECTION'"));
            }

            PSQLException rejected = rejected(connection, "DELETE FROM public." + table + " WHERE plate LIKE 'ZM22%'");
            assertEquals("23503", rejected.getSQLState());
            assertEquals("fleet_documents_" + column + "_fkey", rejected.getServerErrorMessage().getConstraint());
        });
    }

    // ---------- el rastro -------------------------------------------------------------------------

    /** El campo de una correccion es el tipo de su documento: entran los del modulo. */
    @Test
    void theTrail_takesTheFiveTypesItHad_andTheCorrectionOfADocument_andNoOther() throws SQLException {
        inFreshMigrationWithUnits(connection -> {
            for (String type : List.of("CREATED", "FIELD_EDIT", "PLATE_CHANGED", "DEACTIVATED", "REACTIVATED")) {
                execute(connection, insertTrailRow("'" + type + "'", "NULL"));
            }
            for (FleetDocumentType corrected : FleetDocumentType.values()) {
                execute(connection, insertTrailRow("'DOCUMENT_CORRECTED'", "'" + corrected.name() + "'"));
            }
            assertEquals(6, intOf(connection,
                "SELECT count(DISTINCT change_type) FROM public.fleet_unit_audit_logs WHERE tractor_id = " + TRACTOR));

            for (String outOfTheList : List.of("DOCUMENT_REGISTERED", "document_corrected", "")) {
                PSQLException rejected = rejected(connection, insertTrailRow("'" + outOfTheList + "'", "NULL"));
                assertEquals("23514", rejected.getSQLState(), outOfTheList);
                assertEquals("chk_fleet_unit_audit_change", rejected.getServerErrorMessage().getConstraint(),
                    outOfTheList);
            }
        });
    }

    @Test
    void theFile_leavesTheTrailRowsAsTheyWere() throws SQLException {
        inRollback(connection -> {
            undoTheMigration(connection);
            insertUnits(connection);
            for (String type : List.of("CREATED", "FIELD_EDIT", "PLATE_CHANGED", "DEACTIVATED", "REACTIVATED")) {
                execute(connection, insertTrailRow("'" + type + "'", "'plate'"));
            }
            String rows = "SELECT count(*) || ':' || md5(coalesce(string_agg(t::text, ';' ORDER BY id), ''))"
                + " FROM public.fleet_unit_audit_logs t";
            String before = textOf(connection, rows);
            assertTrue(Integer.parseInt(before.substring(0, before.indexOf(':'))) >= 5, before);
            runMigration(connection);

            assertEquals(before, textOf(connection, rows));
        });
    }

    /**
     * Contra literales y no contra un "antes": lo que el archivo le hiciera de mas al rastro ya estaria
     * en la base del caso, que parte de lo que dejo Flyway.
     */
    @Test
    void theFile_leavesTheTrailTableAsItWas_butForItsTypes() throws SQLException {
        inFreshMigration(connection -> {
            assertEquals(List.of("change_type|character varying(30)|NO|-", "changed_by|integer|NO|-",
                "escort_vehicle_id|integer|YES|-", "field_label|character varying(100)|YES|-",
                "field_name|character varying(50)|YES|-",
                "id|bigint|NO|nextval('fleet_unit_audit_logs_id_seq'::regclass)",
                "logged_at|timestamp with time zone|NO|now()", "new_value|text|YES|-", "old_value|text|YES|-",
                "reason|text|YES|-", "tractor_id|integer|YES|-", "trailer_id|integer|YES|-"),
                columnsOf(connection, "fleet_unit_audit_logs"));
            assertEquals(List.of("chk_fleet_unit_audit_change|validada|-",
                "chk_fleet_unit_audit_one_unit|validada|CHECK ((num_nonnulls(tractor_id, trailer_id,"
                    + " escort_vehicle_id) = 1))",
                "fleet_unit_audit_logs_changed_by_fkey|validada|FOREIGN KEY (changed_by) REFERENCES users(id)",
                "fleet_unit_audit_logs_escort_vehicle_id_fkey|validada|FOREIGN KEY (escort_vehicle_id)"
                    + " REFERENCES escort_vehicles(id)",
                "fleet_unit_audit_logs_pkey|validada|PRIMARY KEY (id)",
                "fleet_unit_audit_logs_tractor_id_fkey|validada|FOREIGN KEY (tractor_id) REFERENCES tractors(id)",
                "fleet_unit_audit_logs_trailer_id_fkey|validada|FOREIGN KEY (trailer_id) REFERENCES trailers(id)"),
                textsOf(connection, "SELECT conname || CASE WHEN convalidated THEN '|validada|' ELSE '|sin validar|'"
                    + " END || CASE conname WHEN 'chk_fleet_unit_audit_change' THEN '-'"
                    + " ELSE pg_get_constraintdef(oid) END FROM pg_constraint"
                    + " WHERE conrelid = 'public.fleet_unit_audit_logs'::regclass ORDER BY conname"));
            assertEquals(List.of(
                "CREATE UNIQUE INDEX fleet_unit_audit_logs_pkey ON public.fleet_unit_audit_logs USING btree (id)",
                "CREATE INDEX idx_fleet_unit_audit_escort ON public.fleet_unit_audit_logs USING btree"
                    + " (escort_vehicle_id) WHERE (escort_vehicle_id IS NOT NULL)",
                "CREATE INDEX idx_fleet_unit_audit_tractor ON public.fleet_unit_audit_logs USING btree"
                    + " (tractor_id) WHERE (tractor_id IS NOT NULL)",
                "CREATE INDEX idx_fleet_unit_audit_trailer ON public.fleet_unit_audit_logs USING btree"
                    + " (trailer_id) WHERE (trailer_id IS NOT NULL)"),
                textsOf(connection, "SELECT indexdef FROM pg_indexes WHERE schemaname = 'public'"
                    + " AND tablename = 'fleet_unit_audit_logs' ORDER BY indexname"));
            assertEquals("0 disparadores|sin seguridad por filas", textOf(connection, "SELECT (SELECT count(*)"
                + " FROM pg_trigger WHERE tgrelid = c.oid AND NOT tgisinternal) || ' disparadores|'"
                + " || CASE WHEN relrowsecurity OR relforcerowsecurity THEN 'con' ELSE 'sin' END"
                + " || ' seguridad por filas' FROM pg_class c"
                + " WHERE c.oid = 'public.fleet_unit_audit_logs'::regclass"));
        });
    }

    /** La restriccion nueva comprueba lo ya escrito: no entra sin validar. */
    @Test
    void theFile_aborts_whenTheTrailHoldsATypeOutsideTheNewList() throws SQLException {
        inRollback(connection -> {
            undoTheMigration(connection);
            insertUnits(connection);
            execute(connection, "ALTER TABLE public.fleet_unit_audit_logs DROP CONSTRAINT chk_fleet_unit_audit_change,"
                + " ADD CONSTRAINT chk_fleet_unit_audit_change CHECK (change_type <> '')");
            execute(connection, insertTrailRow("'ZTEST'", "NULL"));

            PSQLException aborted = assertThrows(PSQLException.class, () -> runMigration(connection));
            assertEquals("23514", aborted.getSQLState());
            assertEquals("chk_fleet_unit_audit_change", aborted.getServerErrorMessage().getConstraint());
        });
    }

    // ---------- el bloqueo -------------------------------------------------------------------------

    /**
     * Las cuatro tablas de las claves foraneas quedan en el modo que frena a quien las escribe y deja
     * leer; el rastro, en exclusivo y despues. Los dos, sin hacer cola.
     */
    @Test
    void theLockOfTheFile_takesTheFourReferencedTablesAgainstWrites_andTheTrailInExclusive() throws Exception {
        String lockBlock = firstStatementOf(MIGRATION);
        assertTrue(lockBlock.replaceAll("\\s+", " ").contains("BEGIN LOCK TABLE public.tractors, public.trailers,"
            + " public.escort_vehicles, public.users IN SHARE ROW EXCLUSIVE MODE NOWAIT; LOCK TABLE"
            + " public.fleet_unit_audit_logs IN ACCESS EXCLUSIVE MODE NOWAIT; RETURN; EXCEPTION WHEN"
            + " lock_not_available THEN"), lockBlock);

        try (Connection migration = dataSource.getConnection()) {
            migration.setAutoCommit(false);
            try {
                execute(migration, "SET LOCAL statement_timeout = '20s'");
                execute(migration, lockBlock);

                assertEquals(List.of("escort_vehicles|ShareRowExclusiveLock",
                    "fleet_unit_audit_logs|AccessExclusiveLock", "tractors|ShareRowExclusiveLock",
                    "trailers|ShareRowExclusiveLock", "users|ShareRowExclusiveLock"), heldTables(migration, true));
            } finally {
                migration.rollback();
            }
        }
    }

    /**
     * Corrido entero, el archivo no deja tomada ninguna tabla fuera de las de su bloqueo y la que crea.
     * Los modos no se miden aca: el deshacer del caso ya toma esas mismas tablas.
     */
    @Test
    void theWholeFile_takesNoOtherTableThanTheOnesOfItsLock_andItsOwn() throws SQLException {
        inFreshMigration(connection -> assertEquals(List.of("escort_vehicles", "fleet_documents",
            "fleet_unit_audit_logs", "tractors", "trailers", "users"), heldTables(connection, false)));
    }

    /**
     * Contra una sesion que sostiene una de las tablas: la migracion reintenta sin hacer cola y entre
     * dos intentos no retiene ninguna, asi que una escritura nueva de tractos no la espera. La ultima
     * fila sostiene el rastro, que frena al segundo bloqueo con el primero ya tomado.
     */
    @ParameterizedTest
    @ValueSource(strings = {WRITE_OF_THE_TRACTORS, "LOCK TABLE public.users IN ROW EXCLUSIVE MODE",
        READ_OF_THE_TRAIL})
    void theLockOfTheFile_retriesWithoutQueueing_whileAnotherSessionHoldsATable(String held) throws Exception {
        String lockBlock = firstStatementOf(MIGRATION);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try (Connection holder = dataSource.getConnection();
             Connection migration = dataSource.getConnection();
             Connection observer = dataSource.getConnection();
             Connection newWriter = dataSource.getConnection()) {
            holder.setAutoCommit(false);
            migration.setAutoCommit(false);
            newWriter.setAutoCommit(false);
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
                    "la migracion tiene que estar reintentando antes de la escritura nueva");
                assertEquals(0, lockWaitSamples(observer, migrationPid, 300),
                    "la migracion espero en la cola en vez de reintentar");

                execute(newWriter, "SET LOCAL lock_timeout = '3s'");
                long startNanos = System.nanoTime();
                assertDoesNotThrow(() -> execute(newWriter, WRITE_OF_THE_TRACTORS));
                assertDoesNotThrow(() -> execute(newWriter, READ_OF_THE_TRAIL));
                long waitedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
                assertTrue(waitedMillis < 1000, "la escritura nueva espero " + waitedMillis + " ms");
                newWriter.rollback();
                holder.rollback();
                assertDoesNotThrow(() -> locked.get(10, TimeUnit.SECONDS));
            } finally {
                newWriter.rollback();
                holder.rollback();
                migration.rollback();
            }
        } finally {
            executor.shutdownNow();
            if (!executor.awaitTermination(10, TimeUnit.SECONDS)) {
                System.err.println("AVISO: quedo un hilo vivo del caso del bloqueo de la V022");
            }
        }
    }

    /** Solo se reintenta el bloqueo no disponible: otro error sale en el acto con su causa. */
    @ParameterizedTest
    @ValueSource(strings = {"public.users", "public.fleet_unit_audit_logs"})
    void theLockOfTheFile_retriesOnlyTheLockNotAvailable(String table) throws Exception {
        String missingTable = shortLockBlock().replace(table, "public.ztest_missing");
        assertFalse(missingTable.equals(shortLockBlock()), "el bloque ya no nombra " + table);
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
    @ValueSource(strings = {"LOCK TABLE public.escort_vehicles IN ROW EXCLUSIVE MODE", READ_OF_THE_TRAIL})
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
                execute(holder, "SET LOCAL lock_timeout = '3s'");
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

    // ---------- el deshacer de los tests -------------------------------------------------------------

    /** Una correccion ya escrita en el rastro no entra en la restriccion anterior: el deshacer la saca antes. */
    @Test
    void aCorrectionWrittenInTheTrail_doesNotStopTheFile_fromBeingUndoneAndRunAgain() throws SQLException {
        inRollback(connection -> {
            insertUnits(connection);
            execute(connection, insertTrailRow("'DOCUMENT_CORRECTED'", "'SOAT'"));
            execute(connection, insertTrailRow("'CREATED'", "'plate'"));
            execute(connection, insertDocument(OF_THE_ESCORT, "'SOAT'"));
            undoTheMigration(connection);
            runMigration(connection);

            assertEquals(List.of("CREATED"), textsOf(connection,
                "SELECT change_type FROM public.fleet_unit_audit_logs WHERE tractor_id = " + TRACTOR));
            assertEquals(0, intOf(connection, "SELECT count(*) FROM public.fleet_documents"));
        });
    }

    // ---------- fixtures ------------------------------------------------------------------------

    /** Deshace la migracion y corre el archivo entero, en la transaccion del caso. */
    private void inFreshMigration(SqlBlock block) throws SQLException {
        inRollback(connection -> {
            undoTheMigration(connection);
            runMigration(connection);
            block.run(connection);
        });
    }

    private void inFreshMigrationWithUnits(SqlBlock block) throws SQLException {
        inFreshMigration(connection -> {
            insertUnits(connection);
            block.run(connection);
        });
    }

    /** El bloque del bloqueo del archivo con tres intentos en vez de seiscientos. */
    private static String shortLockBlock() throws IOException {
        return firstStatementOf(MIGRATION).replace("FOR attempt IN 1..600 LOOP", "FOR attempt IN 1..3 LOOP");
    }

    private static void undoTheMigration(Connection connection) throws SQLException {
        execute(connection, "DELETE FROM public.fleet_unit_audit_logs WHERE change_type = 'DOCUMENT_CORRECTED'");
        execute(connection, "DROP TABLE public.fleet_documents");
        execute(connection, "ALTER TABLE public.fleet_unit_audit_logs DROP CONSTRAINT chk_fleet_unit_audit_change,"
            + " ADD CONSTRAINT chk_fleet_unit_audit_change CHECK (change_type IN"
            + " ('CREATED','FIELD_EDIT','PLATE_CHANGED','DEACTIVATED','REACTIVATED'))");
    }

    private void runMigration(Connection connection) throws SQLException {
        try (InputStream in = Thread.currentThread().getContextClassLoader().getResourceAsStream(MIGRATION)) {
            assertNotNull(in, "no se encontro " + MIGRATION);
            execute(connection, new String(in.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new SQLException(e);
        }
    }

    /** Un tracto, una carreta y un escolta, activos y disponibles. */
    private static void insertUnits(Connection connection) throws SQLException {
        execute(connection, "INSERT INTO public.tractors (plate, status_id, is_active) VALUES ('ZM2201', "
            + AVAILABLE + ", true)");
        execute(connection, "INSERT INTO public.trailers (plate, family, status_id, is_active) VALUES ('ZM2202',"
            + " 'PLATAFORMA', " + AVAILABLE + ", true)");
        execute(connection, "INSERT INTO public.escort_vehicles (plate, status_id, is_active) VALUES ('ZM2203', "
            + AVAILABLE + ", true)");
    }

    private static String unitOf(FleetUnitKind kind) {
        return switch (kind) {
            case TRACTOR -> TRACTOR + ", NULL, NULL";
            case TRAILER -> "NULL, " + TRAILER + ", NULL";
            case ESCORT -> OF_THE_ESCORT;
        };
    }

    private static String insertDocument(String units, String type) {
        return "INSERT INTO public.fleet_documents (tractor_id, trailer_id, escort_vehicle_id, doc_type, expires_on,"
            + " registered_by) VALUES (" + units + ", " + type + ", DATE '2027-06-30', " + ANY_ACCOUNT + ")";
    }

    private static String insertDocumentExpiring(String expiresOn) {
        return insertDocument(OF_THE_ESCORT, "'TECHNICAL_INSPECTION'").replace("DATE '2027-06-30'", expiresOn);
    }

    private static String insertEscortDocument(String registeredBy, String correctedBy, String correctedAt) {
        return "INSERT INTO public.fleet_documents (escort_vehicle_id, doc_type, expires_on, registered_by,"
            + " corrected_by, corrected_at) VALUES (" + ESCORT + ", 'TECHNICAL_INSPECTION', DATE '2027-06-30', "
            + registeredBy + ", " + correctedBy + ", " + correctedAt + ")";
    }

    private static String insertTrailRow(String changeType, String fieldName) {
        return "INSERT INTO public.fleet_unit_audit_logs (tractor_id, change_type, field_name, changed_by) VALUES ("
            + TRACTOR + ", " + changeType + ", " + fieldName + ", " + ANY_ACCOUNT + ")";
    }

    /** Cada columna de la tabla con su tipo, si admite nulo y su valor por omision. */
    private static List<String> columnsOf(Connection connection, String table) throws SQLException {
        return textsOf(connection, "SELECT column_name || '|' || data_type"
            + " || coalesce('(' || character_maximum_length || ')', '') || '|' || is_nullable || '|'"
            + " || coalesce(column_default, '-') FROM information_schema.columns WHERE table_schema = 'public'"
            + " AND table_name = '" + table + "' ORDER BY column_name COLLATE \"C\"");
    }

    /** Las columnas de la tabla con clave foranea hacia el id de la otra, de las que frenan su borrado. */
    private static List<String> foreignKeysTo(Connection connection, String referenced) throws SQLException {
        return textsOf(connection, "SELECT a.attname FROM pg_constraint k"
            + " JOIN pg_attribute a ON a.attrelid = k.conrelid AND a.attnum = k.conkey[1]"
            + " WHERE k.contype = 'f' AND k.conrelid = 'public.fleet_documents'::regclass"
            + " AND k.confrelid = 'public." + referenced + "'::regclass AND cardinality(k.conkey) = 1"
            + " AND k.confdeltype = 'a' AND k.confupdtype = 'a'"
            + " AND k.confkey = ARRAY[(SELECT attnum FROM pg_attribute WHERE attrelid = 'public." + referenced
            + "'::regclass AND attname = 'id')] ORDER BY 1");
    }

    private static List<String> heldTables(Connection connection, boolean withTheirMode) throws SQLException {
        return textsOf(connection, "SELECT DISTINCT c.relname" + (withTheirMode ? " || '|' || l.mode" : "")
            + " FROM pg_locks l JOIN pg_class c ON c.oid = l.relation WHERE l.pid = pg_backend_pid()"
            + " AND c.relkind = 'r' AND c.relnamespace <> 'pg_catalog'::regnamespace ORDER BY 1");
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
