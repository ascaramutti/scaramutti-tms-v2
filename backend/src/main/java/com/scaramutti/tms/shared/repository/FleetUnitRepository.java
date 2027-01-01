package com.scaramutti.tms.shared.repository;

import com.scaramutti.tms.fleet.model.FleetUnitKind;
import com.scaramutti.tms.shared.repository.WorkerRepository.UserRefRow;
import com.scaramutti.tms.shared.util.DateUtils;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import jakarta.persistence.Tuple;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Las tres tablas de unidades leidas como una sola flota. En la lista cada rama emite las mismas
 * columnas y lo que su tipo no tiene va en {@code NULL}.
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

    public Optional<FleetUnitDetailRow> findDetail(FleetUnitKind kind, Integer id) {
        String table = switch (kind) {
            case TRACTOR -> "public.tractors";
            case TRAILER -> "public.trailers";
            case ESCORT -> "public.escort_vehicles";
        };
        String kindColumns = kind == FleetUnitKind.TRAILER
            ? "NULL::varchar AS model, NULL::integer AS year, unit.family"
            : "unit.model, unit.year, NULL::varchar AS family";
        String sql = "SELECT unit.id, unit.plate, unit.brand, " + kindColumns + ", unit.detail, unit.is_active, "
            + "unit.deactivation_reason, unit.deactivated_at, unit.created_at, unit.updated_at, "
            + authorColumns("created_by") + ", " + authorColumns("updated_by") + ", "
            + authorColumns("deactivated_by")
            + " FROM " + table + " unit"
            + authorJoins("unit", "created_by") + authorJoins("unit", "updated_by")
            + authorJoins("unit", "deactivated_by")
            + " WHERE unit.id = :id";

        Query query = entityManager.createNativeQuery(sql, Tuple.class);
        query.setParameter("id", id);

        @SuppressWarnings("unchecked")
        List<Tuple> rows = query.getResultList();
        return rows.stream().findFirst().map(FleetUnitRepository::toFleetUnitDetailRow);
    }

    static String authorColumns(String column) {
        return column + "_user.id AS " + column + "_id, " + column + "_user.username AS " + column + "_username, "
            + WorkerRepository.fullNameExpression(column + "_worker") + " AS " + column + "_full_name, "
            + column + "_role.description AS " + column + "_position";
    }

    static String authorJoins(String rowAlias, String column) {
        return " LEFT JOIN public.users " + column + "_user ON " + column + "_user.id = " + rowAlias + "." + column
            + " LEFT JOIN public.workers " + column + "_worker ON " + column + "_worker.id = " + column
            + "_user.worker_id"
            + " LEFT JOIN public.roles " + column + "_role ON " + column + "_role.id = " + column + "_worker.role_id";
    }

    private static FleetUnitDetailRow toFleetUnitDetailRow(Tuple row) {
        Object year = row.get("year");
        Object deactivatedAt = row.get("deactivated_at");
        return new FleetUnitDetailRow(
            ((Number) row.get("id")).intValue(),
            (String) row.get("plate"),
            (String) row.get("brand"),
            (String) row.get("model"),
            year == null ? null : ((Number) year).intValue(),
            (String) row.get("family"),
            (String) row.get("detail"),
            (Boolean) row.get("is_active"),
            (String) row.get("deactivation_reason"),
            deactivatedAt == null ? null : DateUtils.toOffsetDateTime(deactivatedAt),
            WorkerRepository.userRefOf(row, "deactivated_by"),
            WorkerRepository.userRefOf(row, "created_by"),
            DateUtils.toOffsetDateTime(row.get("created_at")),
            WorkerRepository.userRefOf(row, "updated_by"),
            DateUtils.toOffsetDateTime(row.get("updated_at")));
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

    public record FleetUnitDetailRow(
        Integer id,
        String plate,
        String brand,
        String model,
        Integer year,
        String family,
        String detail,
        Boolean isActive,
        String deactivationReason,
        OffsetDateTime deactivatedAt,
        UserRefRow deactivatedBy,
        UserRefRow createdBy,
        OffsetDateTime createdAt,
        UserRefRow updatedBy,
        OffsetDateTime updatedAt
    ) {}
}
