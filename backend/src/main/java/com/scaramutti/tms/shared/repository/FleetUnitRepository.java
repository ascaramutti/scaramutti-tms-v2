package com.scaramutti.tms.shared.repository;

import com.scaramutti.tms.fleet.model.FleetUnitKind;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import jakarta.persistence.Tuple;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * La lista de flota: las tres tablas de unidades en una sola consulta, con un {@code UNION ALL}.
 * Vive en {@code shared/repository/} por convencion del proyecto. Cada rama emite las mismas
 * columnas; lo que su tipo no tiene va en {@code NULL}.
 *
 * <p>La disponibilidad sale del catalogo unido dentro de cada rama, sin una consulta por unidad. Las
 * escoltas no participan de la asignacion de viajes y su rama emite el estado en {@code NULL},
 * aunque la tabla tenga la columna.
 */
@ApplicationScoped
public class FleetUnitRepository {

    @Inject
    EntityManager entityManager;

    public List<FleetUnitRow> search(FleetUnitKind kind, Boolean isActive) {
        Map<String, Object> params = new LinkedHashMap<>();
        String activeFilter = "";
        if (isActive != null) {
            activeFilter = " WHERE unit.is_active = :isActive";
            params.put("isActive", isActive);
        }
        // Alias uniforme (unit) en las tres ramas: el filtro de activas se arma una vez y el
        // JOIN del catalogo de estados no vuelve ambiguo el is_active.
        String statusJoin = " JOIN public.resource_statuses status ON status.id = unit.status_id";

        List<String> branches = new ArrayList<>();
        if (kind == null || kind == FleetUnitKind.TRACTOR) {
            branches.add("SELECT 'TRACTOR' AS kind, unit.id, unit.plate, unit.brand, unit.model, unit.year, "
                + "NULL::varchar AS family, unit.detail, status.name AS status_name, unit.is_active "
                + "FROM public.tractors unit" + statusJoin + activeFilter);
        }
        if (kind == null || kind == FleetUnitKind.TRAILER) {
            branches.add("SELECT 'TRAILER' AS kind, unit.id, unit.plate, unit.brand, NULL::varchar AS model, "
                + "NULL::integer AS year, unit.family, unit.detail, status.name AS status_name, unit.is_active "
                + "FROM public.trailers unit" + statusJoin + activeFilter);
        }
        if (kind == null || kind == FleetUnitKind.ESCORT) {
            branches.add("SELECT 'ESCORT' AS kind, unit.id, unit.plate, unit.brand, unit.model, unit.year, "
                + "NULL::varchar AS family, unit.detail, NULL::varchar AS status_name, unit.is_active "
                + "FROM public.escort_vehicles unit" + activeFilter);
        }

        String sql = "SELECT * FROM ( " + String.join(" UNION ALL ", branches)
            + " ) fleet ORDER BY kind ASC, plate ASC";

        Query query = entityManager.createNativeQuery(sql, Tuple.class);
        params.forEach(query::setParameter);

        @SuppressWarnings("unchecked")
        List<Tuple> rows = query.getResultList();
        return rows.stream()
            .map(t -> new FleetUnitRow(
                (String) t.get(0),
                ((Number) t.get(1)).intValue(),
                (String) t.get(2),
                (String) t.get(3),
                (String) t.get(4),
                t.get(5) == null ? null : ((Number) t.get(5)).intValue(),
                (String) t.get(6),
                (String) t.get(7),
                (String) t.get(8),
                (Boolean) t.get(9)))
            .toList();
    }

    /** {@code kind} es el literal de cada rama; {@code family} y {@code statusName}, el texto de la base. */
    public record FleetUnitRow(
        String kind,
        Integer id,
        String plate,
        String brand,
        String model,
        Integer year,
        String family,
        String detail,
        String statusName,
        Boolean isActive
    ) {}
}
