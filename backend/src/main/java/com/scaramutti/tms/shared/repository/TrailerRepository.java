package com.scaramutti.tms.shared.repository;

import com.scaramutti.tms.shared.entity.Trailer;
import io.quarkus.hibernate.orm.panache.PanacheRepositoryBase;
import jakarta.enterprise.context.ApplicationScoped;

@ApplicationScoped
public class TrailerRepository implements PanacheRepositoryBase<Trailer, Integer> {
}
