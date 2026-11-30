package com.scaramutti.tms.shared.entity;

import com.scaramutti.tms.shared.util.DateUtils;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

import java.time.OffsetDateTime;

/**
 * Una fila del rastro de la flota: quien cambio que dato de que unidad, cuando y por que.
 *
 * <p>La unidad va en una sola de las tres columnas, segun su tipo. {@code changeType} es texto: esta
 * entidad vive en el paquete compartido y no importa enums de ningun modulo; el dominio lo cierra la
 * restriccion de la columna.
 */
@Entity
@Table(name = "fleet_unit_audit_logs")
public class FleetUnitAuditLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    public Long id;

    @Column(name = "tractor_id")
    public Integer tractorId;

    @Column(name = "trailer_id")
    public Integer trailerId;

    @Column(name = "escort_vehicle_id")
    public Integer escortVehicleId;

    @Column(name = "change_type", nullable = false, length = 30)
    public String changeType;

    @Column(name = "field_name", length = 50)
    public String fieldName;

    @Column(name = "field_label", length = 100)
    public String fieldLabel;

    @Column(name = "old_value")
    public String oldValue;

    @Column(name = "new_value")
    public String newValue;

    public String reason;

    @Column(name = "changed_by", nullable = false)
    public Integer changedBy;

    @Column(name = "logged_at", nullable = false)
    public OffsetDateTime loggedAt;

    /** Como en los otros rastros: la marca se fija desde el codigo, truncada a microsegundos. */
    @PrePersist
    public void onCreate() {
        if (loggedAt == null) loggedAt = DateUtils.nowUtcMicros();
    }
}
