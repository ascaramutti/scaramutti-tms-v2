package com.scaramutti.tms.shared.repository;

import com.scaramutti.tms.shared.entity.EscortVehicle;
import io.quarkus.hibernate.orm.panache.PanacheRepositoryBase;
import jakarta.enterprise.context.ApplicationScoped;

@ApplicationScoped
public class EscortVehicleRepository implements PanacheRepositoryBase<EscortVehicle, Integer> {
}
