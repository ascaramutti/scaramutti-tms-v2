package com.scaramutti.tms.shared.entity;

import com.scaramutti.tms.shared.util.DateUtils;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import org.hibernate.annotations.DynamicUpdate;

import java.time.OffsetDateTime;

/**
 * Carreta de la flota ({@code public.trailers}).
 *
 * <p>La disponibilidad y los autores van como id suelto y no como asociacion: la de un autor
 * traeria con cada unidad una cuenta, con su trabajador y su cargo. {@code family} es texto: esta
 * entidad vive en el paquete compartido y no importa enums de ningun modulo; el dominio lo cierra la
 * restriccion de la columna.
 */
@Entity
// Sin esto, todo UPDATE nombra la placa: dispara la comprobacion de placa unica y espera a una
// asignacion en curso sobre la unidad.
@DynamicUpdate
@Table(name = "trailers", schema = "public")
public class Trailer {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    public Integer id;

    @Column(nullable = false, length = 6)
    public String plate;

    /** El texto libre que la familia reemplaza: queda como respaldo de su conversion. */
    @Column(length = 50)
    public String type;

    @Column(nullable = false, length = 30)
    public String family;

    @Column(length = 50)
    public String brand;

    @Column(length = 100)
    public String detail;

    @Column(name = "status_id", nullable = false)
    public Integer statusId;

    @Column(name = "is_active", nullable = false)
    public Boolean isActive;

    @Column(name = "created_by")
    public Integer createdBy;

    @Column(name = "updated_by")
    public Integer updatedBy;

    @Column(name = "created_at", nullable = false)
    public OffsetDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    public OffsetDateTime updatedAt;

    @Column(name = "deactivation_reason", length = 200)
    public String deactivationReason;

    @Column(name = "deactivated_at")
    public OffsetDateTime deactivatedAt;

    @Column(name = "deactivated_by")
    public Integer deactivatedBy;

    /** Truncadas a microsegundos, lo que guarda Postgres: asi el valor en memoria es el de la fila. */
    @PrePersist
    public void onCreate() {
        OffsetDateTime now = DateUtils.nowUtcMicros();
        if (createdAt == null) createdAt = now;
        if (updatedAt == null) updatedAt = now;
    }

    @PreUpdate
    public void onUpdate() {
        updatedAt = DateUtils.nowUtcMicros();
    }
}
