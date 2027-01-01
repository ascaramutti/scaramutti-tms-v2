package com.scaramutti.tms.shared.entity;

import com.scaramutti.tms.shared.util.DateUtils;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

import java.time.LocalDate;
import java.time.OffsetDateTime;

/**
 * Un documento que vence de una unidad de la flota. No lleva marca de vigente: el vigente de una
 * unidad y un tipo es la fila de mayor id, y las anteriores son su historial.
 *
 * <p>La unidad va en una sola de las tres columnas. {@code docType} es texto: esta entidad vive en
 * el paquete compartido y no importa enums de ningun modulo. La unidad, el tipo y el registro no se
 * reescriben: corregir un documento cambia su vencimiento y deja quien y cuando.
 */
@Entity
@Table(name = "fleet_documents")
public class FleetDocument {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    public Long id;

    @Column(name = "tractor_id", updatable = false)
    public Integer tractorId;

    @Column(name = "trailer_id", updatable = false)
    public Integer trailerId;

    @Column(name = "escort_vehicle_id", updatable = false)
    public Integer escortVehicleId;

    @Column(name = "doc_type", nullable = false, updatable = false, length = 30)
    public String docType;

    @Column(name = "expires_on", nullable = false)
    public LocalDate expiresOn;

    @Column(name = "registered_by", nullable = false, updatable = false)
    public Integer registeredBy;

    @Column(name = "registered_at", nullable = false, updatable = false)
    public OffsetDateTime registeredAt;

    @Column(name = "corrected_by")
    public Integer correctedBy;

    @Column(name = "corrected_at")
    public OffsetDateTime correctedAt;

    @PrePersist
    public void onCreate() {
        if (registeredAt == null) registeredAt = DateUtils.nowUtcMicros();
    }
}
