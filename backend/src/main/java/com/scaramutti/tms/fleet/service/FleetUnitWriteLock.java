package com.scaramutti.tms.fleet.service;

import com.scaramutti.tms.fleet.FleetError;
import com.scaramutti.tms.shared.exception.ConstraintViolations;
import com.scaramutti.tms.shared.repository.RowLockSupport;
import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceException;
import jakarta.transaction.Transactional;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.hibernate.exception.ConstraintViolationException;
import org.jboss.logging.Logger;

import java.time.Duration;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

/**
 * El tope de espera de las escrituras de Flota y la traduccion de lo que choca. El alta no tiene fila
 * que tomar, pero espera igual: la placa que otra transaccion esta escribiendo la retiene hasta que
 * esa termina.
 */
@ApplicationScoped
public class FleetUnitWriteLock {

    private static final Logger LOG = Logger.getLogger(FleetUnitWriteLock.class);

    private static final String PROPERTY = "app.fleet.lock-timeout-ms";

    /**
     * Las del alta, contadas una por una: la tabla de la unidad, su secuencia, su unico de la placa y el
     * bloqueo de la placa; las otras dos tablas que mira la comprobacion de la placa; la tabla y la fila
     * del estado (con cola, dos), y las de quien firma; y la tabla y la secuencia del rastro. La edicion
     * suma lo mismo si al cambiar la placa la retiene una sola operacion: en vez de la secuencia y el estado,
     * la fila de la unidad (con cola, dos), su tabla otra vez al escribirla y esa operacion. Cada otra que
     * la retenga a la vez suma una espera.
     */
    static final int MAX_LOCK_WAITS_PER_TRANSACTION = 14;

    /** El unico de cada tabla y el de las tres juntas. */
    private static final Set<String> PLATE_CONSTRAINTS = Set.of(
        "tractors_plate_key", "trailers_plate_key", "escort_vehicles_plate_key", "fleet_units_plate_key");

    private static final String DOCUMENT_APPLIES_CONSTRAINT = "chk_fleet_documents_applies";

    @ConfigProperty(name = PROPERTY)
    int lockTimeoutMillis;

    @ConfigProperty(name = "quarkus.datasource.jdbc.acquisition-timeout")
    Duration poolAcquisitionTimeout;

    @Inject RowLockSupport rowLockSupport;
    @Inject EntityManager entityManager;

    /** Las altas del llamador con el tope puesto, y su escritura dentro del traductor. */
    @Transactional(Transactional.TxType.MANDATORY)
    public <T> T insertTranslatingConflicts(Supplier<T> inserts) {
        rowLockSupport.applyLockTimeout(requireUsableLockTimeout());
        try {
            T inserted = inserts.get();
            entityManager.flush();
            return inserted;
        } catch (PersistenceException e) {
            throw asWriteConflict(e);
        }
    }

    @Transactional(Transactional.TxType.MANDATORY)
    public <T> Optional<T> lockThenFind(Class<T> unitType, Integer id) {
        try {
            return rowLockSupport.lockThenFind(unitType, id, requireUsableLockTimeout());
        } catch (PersistenceException e) {
            throw asWriteConflict(e);
        }
    }

    /**
     * Los cambios del llamador sobre la unidad ya tomada, y su escritura dentro del traductor: un cambio
     * de placa espera al volcarse, no al tomar la fila.
     */
    @Transactional(Transactional.TxType.MANDATORY)
    public void writeTranslatingConflicts(Runnable changes) {
        try {
            changes.run();
            entityManager.flush();
        } catch (PersistenceException e) {
            throw asWriteConflict(e);
        }
    }

    private RuntimeException asWriteConflict(PersistenceException e) {
        Optional<ConstraintViolationException> violation = ConstraintViolations.of(e);
        if (violation.isPresent()) {
            String constraintName = ConstraintViolations.nameOf(violation.get());
            if (DOCUMENT_APPLIES_CONSTRAINT.equals(constraintName)) {
                LOG.warnf("Documento de una unidad de flota: choco %s", constraintName);
                return FleetError.DOCUMENT_NOT_APPLICABLE.toException();
            }
            if (constraintName == null || !PLATE_CONSTRAINTS.contains(constraintName)) {
                return e;
            }
            LOG.warnf("Escritura de una unidad de flota: choco %s", constraintName);
            return FleetError.PLATE_TAKEN.toException();
        }
        return RowLockSupport.asLockConflictOrRethrow(e, FleetError.UNIT_BUSY,
            "una escritura de flota (la fila de la unidad, la placa que escribe otra transaccion o una fila que firma)"
                + " con un tope de " + lockTimeoutMillis + "ms");
    }

    /** Sin esto, un tope invalido levanta la aplicacion y cada escritura falla con 500. */
    void validateLockTimeoutOnStartup(@Observes StartupEvent startup) {
        requireUsableLockTimeout();
    }

    int requireUsableLockTimeout() {
        return RowLockSupport.requireUsableLockTimeout(PROPERTY, lockTimeoutMillis, MAX_LOCK_WAITS_PER_TRANSACTION,
            poolAcquisitionTimeout);
    }
}
