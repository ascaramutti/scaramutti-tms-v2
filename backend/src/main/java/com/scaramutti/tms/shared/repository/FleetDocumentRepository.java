package com.scaramutti.tms.shared.repository;

import com.scaramutti.tms.shared.entity.FleetDocument;
import io.quarkus.hibernate.orm.panache.PanacheRepositoryBase;
import jakarta.enterprise.context.ApplicationScoped;

@ApplicationScoped
public class FleetDocumentRepository implements PanacheRepositoryBase<FleetDocument, Long> {
}
