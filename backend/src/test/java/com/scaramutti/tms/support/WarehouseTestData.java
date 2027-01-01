package com.scaramutti.tms.support;

import com.scaramutti.tms.shared.entity.Product;
import com.scaramutti.tms.shared.entity.Supplier;
import com.scaramutti.tms.shared.entity.Worker;
import com.scaramutti.tms.shared.repository.ProductRepository;
import com.scaramutti.tms.shared.repository.RoleRepository;
import com.scaramutti.tms.shared.repository.SupplierRepository;
import com.scaramutti.tms.shared.repository.UserRepository;
import com.scaramutti.tms.shared.repository.WorkerRepository;
import com.scaramutti.tms.shared.util.DateUtils;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.restassured.http.ContentType;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import static io.restassured.RestAssured.given;

/**
 * Fixtures de siembra/limpieza compartidos por los tests de integración del módulo almacén y
 * de los catálogos compartidos de flota/trabajadores. Antes cada clase de test redeclaraba
 * estos helpers (seedProduct, seedSupplier, seedWorker, seedTractor/Trailer/Escort,
 * los get-or-create de document_types/resource_statuses y las limpiezas por prefijo); acá viven
 * una sola vez, como bean CDI ({@code @Inject WarehouseTestData fixtures}).
 *
 * Molde hermético (igual que {@link HermeticTestData}): todo se siembra con prefijo
 * {@code ZTEST_} (o placa/documento propios) y se borra por ese prefijo en el {@code @AfterEach}
 * del test. Las tablas de {@code public} (workers, tractors, trailers, escort_vehicles,
 * document_types, resource_statuses) tienen datos que no son de los tests: por eso la flota se
 * limpia por los ids que estos fixtures sembraron, más un barrido de respaldo por el rango de
 * placas reservado para los tests (ver {@link #deleteTestFleet()}).
 */
@ApplicationScoped
public class WarehouseTestData {

    public static final String PREFIX = "ZTEST_";

    /**
     * Rango de placas que los tests reservan: {@code ZF0xxx} (flota), {@code ZT0xxx} (retiros),
     * {@code ZR00xx} (reportes) y {@code ZO00xx} (operaciones). Dos letras y cuatro dígitos, un
     * formato que ninguna placa real puede tener (las peruanas son tres letras y tres dígitos).
     *
     * <p>Cada suite usa su propia segunda letra para que el barrido de respaldo de una no pise
     * las unidades que otra tiene vivas mientras corre.
     */
    private static final String TEST_PLATE_PATTERN = "^Z[FTRO][0-9]{4}$";

    /** Por nombre y no por patron: uno de seis letras alcanzaria el codigo de una unidad real. */
    private static final List<String> SIX_LETTER_TEST_PLATES = List.of("ZFQAAA", "ZFQAAB", "ZFQAAC");

    /** Nombres reales de {@code public.resource_statuses} (el catálogo de v1 tiene estas tres filas). */
    public static final String STATUS_AVAILABLE = "available";
    public static final String STATUS_MAINTENANCE = "maintenance";
    public static final String STATUS_NOT_AVAILABLE = "not_available";

    // Catálogos base sembrados por el DevDataSeeder (mismos ids en dev y en la CI virgen).
    private static final int CATEGORY_FILTROS = 4;
    private static final int UNIT_UND = 1;

    // Ids de la flota sembrada, para borrarla uno por uno sin rozar la de v1. El bean es
    // @ApplicationScoped (uno solo para toda la corrida) y cada @AfterEach vacía los sets.
    private final Set<Integer> seededTractorIds = ConcurrentHashMap.newKeySet();
    private final Set<Integer> seededTrailerIds = ConcurrentHashMap.newKeySet();
    private final Set<Integer> seededEscortVehicleIds = ConcurrentHashMap.newKeySet();

    @Inject ProductRepository productRepository;
    @Inject SupplierRepository supplierRepository;
    @Inject WorkerRepository workerRepository;
    @Inject RoleRepository roleRepository;

    /** Fecha de ingreso de los trabajadores de prueba: fija, para que nada dependa del día. */
    private static final LocalDate SEEDED_HIRE_DATE = LocalDate.of(2024, 1, 1);
    @Inject UserRepository userRepository;
    @Inject EntityManager entityManager;

    // ---------- lookups ---------------------------------------------------------

    /** Id del usuario {@code admin} (registrador por defecto de los fixtures). */
    public int adminId() {
        return userRepository.findByUsername("admin").orElseThrow().id;
    }

    /** Id de la moneda sembrada por code ({@code USD}/{@code PEN}). */
    public int currencyId(String code) {
        return ((Number) entityManager.createNativeQuery(
            "SELECT id FROM public.currencies WHERE code = ?1").setParameter(1, code)
            .getSingleResult()).intValue();
    }

    /**
     * Id del tipo de documento {@code DNI}, get-or-create: {@code public.document_types} es una
     * tabla de v1 sin seed en la BD virgen de CI, así que asumir una fila existente fallaba solo
     * en CI.
     */
    public int dniDocumentTypeId() {
        var rows = entityManager.createNativeQuery("SELECT id FROM public.document_types WHERE code = 'DNI'")
            .getResultList();
        if (!rows.isEmpty()) {
            return ((Number) rows.get(0)).intValue();
        }
        entityManager.createNativeQuery(
            "INSERT INTO public.document_types (code, name, max_length, is_active) VALUES ('DNI', 'DNI', 8, true)")
            .executeUpdate();
        return ((Number) entityManager.createNativeQuery("SELECT id FROM public.document_types WHERE code = 'DNI'")
            .getSingleResult()).intValue();
    }

    /**
     * Estado de recurso por nombre, get-or-create como {@link #dniDocumentTypeId()}:
     * la migración siembra {@code public.resource_statuses} solo donde el nombre falta en toda
     * caja, así que una base puede no tenerlo en minúscula. La flota y los conductores lo
     * referencian por FK ({@code status_id}).
     *
     * <p>Los nombres son los REALES del catálogo ({@code available}, {@code maintenance},
     * {@code not_available}), no uno sintético: la API traduce ese nombre a su enum de
     * disponibilidad y revienta ante cualquier otro, así que un fixture inventado rompería el
     * listado. Esos tres nombres son los que tiene producción, medido en la copia diaria.
     *
     * <p>Lo que crea NO se limpia, y eso tiene una consecuencia que conviene saber: en una base
     * cuyo catálogo esté escrito con otra caja, la búsqueda por nombre exacto no encuentra nada
     * y este método INSERTA una fila más, que queda conviviendo con la que ya estaba. Es lo que
     * pasó en la base de desarrollo compartida, y la huella lo dice: sus tres filas en minúscula
     * no tienen descripción, que es exactamente la forma que inserta este método, mientras que
     * las tres en mayúscula sí la tienen. No lo rompe nada porque las lecturas traducen el
     * nombre a mayúsculas antes de comparar; alinear ese catálogo con producción está anotado
     * como deuda. Lo que sí se limpia acá es la flota.
     */
    public int resourceStatusId(String catalogName) {
        var rows = entityManager.createNativeQuery(
            "SELECT id FROM public.resource_statuses WHERE name = ?1")
            .setParameter(1, catalogName).getResultList();
        if (!rows.isEmpty()) {
            return ((Number) rows.get(0)).intValue();
        }
        entityManager.createNativeQuery(
            "INSERT INTO public.resource_statuses (name, is_active) VALUES (?1, true)")
            .setParameter(1, catalogName).executeUpdate();
        return ((Number) entityManager.createNativeQuery(
            "SELECT id FROM public.resource_statuses WHERE name = ?1")
            .setParameter(1, catalogName).getSingleResult()).intValue();
    }

    /**
     * Una fila de disponibilidad de PRUEBA, en minúscula, con su prefijo propio. Existe para
     * poder medir cómo se resuelve un nombre sin depender de cómo esté escrito el catálogo de
     * la base, que difiere entre ambientes. A diferencia del método de arriba, esta sí se
     * borra.
     */
    public int seedResourceStatus(String name) {
        requirePrefix(name, "ztest_", "seedResourceStatus");
        return QuarkusTransaction.requiringNew().call(() -> ((Number) entityManager
            .createNativeQuery("INSERT INTO public.resource_statuses (name, is_active) "
                + "VALUES (?1, true) RETURNING id")
            .setParameter(1, name).getSingleResult()).intValue());
    }

    public void deleteTestResourceStatuses() {
        QuarkusTransaction.requiringNew().run(() -> entityManager.createNativeQuery(
            "DELETE FROM public.resource_statuses WHERE name LIKE 'ztest\\_%'").executeUpdate());
    }

    /** Estado por defecto de la flota de test: disponible. */
    public int resourceStatusId() {
        return resourceStatusId(STATUS_AVAILABLE);
    }

    // ---------- productos -------------------------------------------------------

    /** Producto activo con {@code minStock} 0. */
    public int seedProduct(String name) {
        return seedProduct(name, "0", true);
    }

    /** Producto con {@code minStock} 0 e {@code isActive} explícito. */
    public int seedProduct(String name, boolean isActive) {
        return seedProduct(name, "0", isActive);
    }

    /** Producto con {@code minStock} y {@code isActive} explícitos. */
    public int seedProduct(String name, String minStock, boolean isActive) {
        return QuarkusTransaction.requiringNew().call(() -> {
            Product product = new Product();
            product.name = name;
            product.categoryId = CATEGORY_FILTROS;
            product.unitOfMeasureId = UNIT_UND;
            product.attributes = new HashMap<>();
            product.minStock = new BigDecimal(minStock);
            product.isActive = isActive;
            product.createdBy = adminId();
            productRepository.persist(product);
            return product.id;
        });
    }

    // ---------- proveedores -----------------------------------------------------

    public int seedSupplier(String name) {
        return seedSupplier(name, true);
    }

    public int seedSupplier(String name, boolean isActive) {
        return QuarkusTransaction.requiringNew().call(() -> {
            Supplier supplier = new Supplier();
            supplier.name = name;
            supplier.isActive = isActive;
            supplierRepository.persist(supplier);
            return supplier.id;
        });
    }

    // ---------- trabajadores ----------------------------------------------------

    /** Operario activo genérico ({@code ZTEST}/{@code Operario}). */
    public int seedWorker(String documentNumber) {
        return seedWorker(documentNumber, "ZTEST", "Operario", "operator", true);
    }

    /** Operario genérico con {@code isActive} explícito. */
    public int seedWorker(String documentNumber, boolean isActive) {
        return seedWorker(documentNumber, "ZTEST", "Operario", "operator", isActive);
    }

    /**
     * Trabajador con nombre, apellido, ROL y estado explícitos. El cuarto parámetro es el
     * NOMBRE DE SISTEMA del rol ("operator", "driver", "assistant"…), no el texto visible
     * del cargo: desde que el cargo es el rol, un texto libre no identifica ninguna fila.
     *
     * <p>La fecha de ingreso es fija y no "hoy": una fecha móvil hace que un caso que la
     * compare falle un día al año.
     */
    public int seedWorker(String documentNumber, String firstName, String paternalLastName, String roleName,
            boolean isActive) {
        return seedWorker(documentNumber, firstName, paternalLastName, null, roleName, isActive);
    }

    /** El mismo trabajador con los dos apellidos; el materno nulo es el de arriba. */
    public int seedWorker(String documentNumber, String firstName, String paternalLastName,
            String maternalLastName, String roleName, boolean isActive) {
        return QuarkusTransaction.requiringNew().call(() -> {
            Worker worker = new Worker();
            worker.firstName = firstName;
            worker.assignSurnames(paternalLastName, maternalLastName);
            worker.documentTypeId = dniDocumentTypeId();
            worker.documentNumber = documentNumber;
            worker.role = roleRepository.findByName(roleName).orElseThrow(
                () -> new IllegalArgumentException("El rol " + roleName + " no existe: el fixture lo necesita sembrado"));
            worker.hireDate = SEEDED_HIRE_DATE;
            worker.isActive = isActive;
            worker.createdAt = DateUtils.nowUtcMicros();
            workerRepository.persist(worker);
            return worker.id;
        });
    }

    // ---------- flota (tractores / semirremolques / escoltas) -------------------
    // public.tractors/trailers/escort_vehicles tienen unidades que no son del test: cada id
    // sembrado se anota para borrarlo uno por uno al final. brand/model son opcionales (solo
    // /fleet-units los verifica); el estado por defecto es "disponible".

    public int seedTractor(String plate) {
        return seedTractor(plate, true);
    }

    public int seedTractor(String plate, boolean isActive) {
        return seedTractor(plate, isActive, null, null, STATUS_AVAILABLE);
    }

    public int seedTractor(String plate, boolean isActive, String brand, String model) {
        return seedTractor(plate, isActive, brand, model, STATUS_AVAILABLE);
    }

    public int seedTractor(String plate, boolean isActive, String brand, String model, String statusName) {
        return trackFleetId(seededTractorIds, QuarkusTransaction.requiringNew().call(() ->
            ((Number) entityManager.createNativeQuery(
                "INSERT INTO public.tractors (plate, brand, model, status_id, is_active) "
                    + "VALUES (?1, ?2, ?3, ?4, ?5) RETURNING id")
                .setParameter(1, plate).setParameter(2, brand).setParameter(3, model)
                .setParameter(4, resourceStatusId(statusName)).setParameter(5, isActive)
                .getSingleResult()).intValue()));
    }

    public int seedTrailer(String plate) {
        return seedTrailer(plate, true);
    }

    public int seedTrailer(String plate, boolean isActive) {
        return seedTrailer(plate, isActive, STATUS_AVAILABLE);
    }

    public int seedTrailer(String plate, boolean isActive, String statusName) {
        return trackFleetId(seededTrailerIds, QuarkusTransaction.requiringNew().call(() ->
            ((Number) entityManager.createNativeQuery(
                "INSERT INTO public.trailers (plate, family, status_id, is_active) "
                    + "VALUES (?1, 'PLATAFORMA', ?2, ?3) RETURNING id")
                .setParameter(1, plate).setParameter(2, resourceStatusId(statusName)).setParameter(3, isActive)
                .getSingleResult()).intValue()));
    }

    public int seedEscortVehicle(String plate) {
        return seedEscortVehicle(plate, true);
    }

    public int seedEscortVehicle(String plate, boolean isActive) {
        return seedEscortVehicle(plate, isActive, null, null);
    }

    public int seedEscortVehicle(String plate, boolean isActive, String brand, String model) {
        return trackFleetId(seededEscortVehicleIds, QuarkusTransaction.requiringNew().call(() ->
            ((Number) entityManager.createNativeQuery(
                "INSERT INTO public.escort_vehicles (plate, brand, model, status_id, is_active) "
                    + "VALUES (?1, ?2, ?3, ?4, ?5) RETURNING id")
                .setParameter(1, plate).setParameter(2, brand).setParameter(3, model)
                .setParameter(4, resourceStatusId()).setParameter(5, isActive)
                .getSingleResult()).intValue()));
    }

    /**
     * Una unidad disponible con todos sus datos; los nulos quedan vacios. Una placa sin digitos (una
     * unidad sin placa oficial) no entra en el rango del barrido: fuera de {@link #SIX_LETTER_TEST_PLATES},
     * se borra solo por su id.
     */
    public int seedTractor(String plate, String brand, String model, Integer year, String detail) {
        return trackFleetId(seededTractorIds, insertFleetUnit("public.tractors", plate, brand, model, year, null,
            detail, true));
    }

    public int seedTrailer(String plate, String family, String detail, String brand) {
        return seedTrailer(plate, family, detail, brand, true);
    }

    public int seedTrailer(String plate, String family, String detail, String brand, boolean isActive) {
        return trackFleetId(seededTrailerIds, insertFleetUnit("public.trailers", plate, brand, null, null, family,
            detail, isActive));
    }

    public int seedEscortVehicle(String plate, String brand, String model, Integer year, String detail) {
        return trackFleetId(seededEscortVehicleIds, insertFleetUnit("public.escort_vehicles", plate, brand, model,
            year, null, detail, true));
    }

    private int insertFleetUnit(String table, String plate, String brand, String model, Integer year, String family,
            String detail, boolean isActive) {
        boolean trailer = table.equals("public.trailers");
        return QuarkusTransaction.requiringNew().call(() -> {
            var insert = entityManager.createNativeQuery("INSERT INTO " + table + " (plate, brand, detail, status_id, "
                    + "is_active" + (trailer ? ", family" : ", model, year") + ") VALUES (?1, ?2, ?3, ?4, ?5, ?6"
                    + (trailer ? "" : ", CAST(?7 AS INTEGER)") + ") RETURNING id")
                .setParameter(1, plate).setParameter(2, brand).setParameter(3, detail)
                .setParameter(4, resourceStatusId(STATUS_AVAILABLE)).setParameter(5, isActive)
                .setParameter(6, trailer ? family : model);
            if (!trailer) {
                insert.setParameter(7, year);
            }
            return ((Number) insert.getSingleResult()).intValue();
        });
    }

    /** Confirmado: lo lee un pedido por HTTP, que corre en otra transaccion. */
    public long seedFleetDocument(String unitColumn, int unitId, String docType, LocalDate expiresOn,
            int registeredBy) {
        return QuarkusTransaction.requiringNew().call(() -> ((Number) entityManager.createNativeQuery(
                "INSERT INTO public.fleet_documents (" + unitColumn + ", doc_type, expires_on, registered_by) "
                    + "VALUES (?1, ?2, ?3, ?4) RETURNING id")
            .setParameter(1, unitId).setParameter(2, docType).setParameter(3, expiresOn)
            .setParameter(4, registeredBy).getSingleResult()).longValue());
    }

    private int trackFleetId(Set<Integer> seededIds, int id) {
        seededIds.add(id);
        return id;
    }

    // ---------- stock vía endpoint ----------------------------------------------

    /** Corte inicial vía {@code POST /warehouse/opening-balances}: da stock al producto. */
    public void seedOpeningBalance(int productId, String quantity, String token) {
        given().header("Authorization", "Bearer " + token).contentType(ContentType.JSON)
            .body("{\"productId\":" + productId + ",\"quantity\":" + quantity + "}")
        .when().post("/warehouse/opening-balances").then().statusCode(201);
    }

    public void seedOpeningBalance(int productId, int quantity, String token) {
        seedOpeningBalance(productId, String.valueOf(quantity), token);
    }

    /** Stock actual del producto vía {@code GET /warehouse/products/{id}/stock}. */
    public BigDecimal stockOf(int productId, String token) {
        return given().header("Authorization", "Bearer " + token)
        .when().get("/warehouse/products/" + productId + "/stock")
        .then().statusCode(200).extract().jsonPath().getObject("stock", BigDecimal.class);
    }

    /** Afirma (por valor numérico, ignorando escala) que el stock del producto es {@code expected}. */
    public void assertStock(int productId, String expected, String token) {
        BigDecimal actual = stockOf(productId, token);
        if (actual.compareTo(new BigDecimal(expected)) != 0) {
            throw new AssertionError("Stock de " + productId + " esperado " + expected + " pero fue " + actual);
        }
    }

    // ---------- limpieza --------------------------------------------------------
    // Fragmentos idempotentes (borran 0 filas si el test no sembró esa tabla). NO abren su
    // propia transacción: el test los compone dentro de su @AfterEach
    // (QuarkusTransaction.requiringNew().run(() -> { ... })), conservando orden y atomicidad.

    /**
     * Borra en orden FK toda la data {@code ZTEST_} del schema {@code almacen} (movimientos,
     * ítems, facturas, cortes iniciales, productos, proveedores). Seguro aunque el test no haya
     * sembrado alguna de esas tablas.
     */
    public void deleteWarehouseTestData() {
        entityManager.createNativeQuery(
            "DELETE FROM almacen.withdrawals WHERE product_id IN "
                + "(SELECT id FROM almacen.products WHERE name LIKE ?1)")
            .setParameter(1, PREFIX + "%").executeUpdate();
        entityManager.createNativeQuery(
            "DELETE FROM almacen.purchase_invoice_items WHERE invoice_id IN "
                + "(SELECT id FROM almacen.purchase_invoices WHERE supplier_id IN "
                + "(SELECT id FROM almacen.suppliers WHERE name LIKE ?1))")
            .setParameter(1, PREFIX + "%").executeUpdate();
        entityManager.createNativeQuery(
            "DELETE FROM almacen.purchase_invoices WHERE supplier_id IN "
                + "(SELECT id FROM almacen.suppliers WHERE name LIKE ?1)")
            .setParameter(1, PREFIX + "%").executeUpdate();
        entityManager.createNativeQuery(
            "DELETE FROM almacen.opening_balances WHERE product_id IN "
                + "(SELECT id FROM almacen.products WHERE name LIKE ?1)")
            .setParameter(1, PREFIX + "%").executeUpdate();
        entityManager.createNativeQuery("DELETE FROM almacen.products WHERE name LIKE ?1")
            .setParameter(1, PREFIX + "%").executeUpdate();
        entityManager.createNativeQuery("DELETE FROM almacen.suppliers WHERE name LIKE ?1")
            .setParameter(1, PREFIX + "%").executeUpdate();
    }

    /**
     * Borrado de la flota de test: primero un barrido por el rango de placas que los tests
     * reservan y después los ids que estos fixtures sembraron. El borrado por ids es el
     * quirúrgico (no depende de ningún prefijo), pero solo alcanza a la corrida viva: si una
     * corrida local se aborta antes del {@code @AfterEach}, los ids se van con la JVM y la
     * flota queda huérfana en la BD compartida. El barrido la limpia en la corrida siguiente.
     *
     * <p>Ahí el prefijo SÍ es seguro, a diferencia del genérico que este soporte evita: el
     * rango reservado son dos letras y CUATRO dígitos ({@code ZF}/{@code ZT}/{@code ZR}), un
     * formato que ninguna placa real puede tener (las peruanas son tres letras y tres dígitos).
     * El catálogo de estados no se toca.
     */
    public void deleteTestFleet() {
        deleteFleetRows("public.tractors", "tractor_id", seededTractorIds);
        deleteFleetRows("public.trailers", "trailer_id", seededTrailerIds);
        deleteFleetRows("public.escort_vehicles", "escort_vehicle_id", seededEscortVehicleIds);
    }

    private static final List<String> FLEET_UNIT_DEPENDENTS =
        List.of("public.fleet_unit_audit_logs", "public.fleet_documents");

    private void deleteFleetRows(String table, String unitColumn, Set<Integer> seededIds) {
        deleteUnitsWithWhatHangsFromThem(table, unitColumn, " WHERE plate ~ ?1 OR plate IN (?2)",
            TEST_PLATE_PATTERN, SIX_LETTER_TEST_PLATES);
        if (seededIds.isEmpty()) {
            return;
        }
        deleteUnitsWithWhatHangsFromThem(table, unitColumn, " WHERE id IN (?1)", List.copyOf(seededIds));
        seededIds.clear();
    }

    /** El rastro y los documentos apuntan a la unidad: se borran antes, o su clave foranea traba el borrado. */
    private void deleteUnitsWithWhatHangsFromThem(String table, String unitColumn, String whichUnits,
            Object... parameters) {
        for (String dependent : FLEET_UNIT_DEPENDENTS) {
            deleteWith("DELETE FROM " + dependent + " WHERE " + unitColumn + " IN (SELECT id FROM " + table
                + whichUnits + ")", parameters);
        }
        deleteWith("DELETE FROM " + table + whichUnits, parameters);
    }

    private void deleteWith(String deletion, Object... parameters) {
        var query = entityManager.createNativeQuery(deletion);
        for (int position = 0; position < parameters.length; position++) {
            query.setParameter(position + 1, parameters[position]);
        }
        query.executeUpdate();
    }

    /** Borra los trabajadores de test ({@code document_number} prefijo {@code ZTEST}). */

    // ---------- trabajadores: datos que el detalle necesita ----------------------
    // Van por SQL nativo a proposito: son columnas que la aplicacion todavia no escribe
    // (quien creo y quien modifico los pone la unidad de escritura) o que no valen una
    // sobrecarga mas en la firma de seedWorker.

    /** Telefono de un trabajador sembrado. */
    public void setWorkerPhone(int workerId, String phone) {
        QuarkusTransaction.requiringNew().run(() -> entityManager.createNativeQuery(
            "UPDATE public.workers SET phone = ?1 WHERE id = ?2")
            .setParameter(1, phone).setParameter(2, workerId).executeUpdate());
    }

    /** El nombre de un trabajador sembrado, para medir que una relectura traiga lo nuevo. */
    public void setWorkerFirstName(int workerId, String firstName) {
        QuarkusTransaction.requiringNew().run(() -> entityManager.createNativeQuery(
            "UPDATE public.workers SET first_name = ?1 WHERE id = ?2")
            .setParameter(1, firstName).setParameter(2, workerId).executeUpdate());
    }

    /** El materno puesto por SQL, sin pasar por la API. */
    public void setWorkerMaternalLastName(int workerId, String maternalLastName) {
        QuarkusTransaction.requiringNew().run(() -> entityManager.createNativeQuery(
            "UPDATE public.workers SET maternal_last_name = ?1 WHERE id = ?2")
            .setParameter(1, maternalLastName).setParameter(2, workerId).executeUpdate());
    }

    /** Los apellidos como estan en la fila: el paterno y el materno ("nulo" si no tiene). */
    public String workerSurnames(int workerId) {
        return QuarkusTransaction.requiringNew().call(() -> (String) entityManager.createNativeQuery(
            "SELECT paternal_last_name || '|' || coalesce(maternal_last_name, 'nulo') "
                + "FROM public.workers WHERE id = ?1")
            .setParameter(1, workerId).getSingleResult());
    }

    /** Fecha de ingreso de un trabajador sembrado. */
    public void setWorkerHireDate(int workerId, java.time.LocalDate hireDate) {
        QuarkusTransaction.requiringNew().run(() -> entityManager.createNativeQuery(
            "UPDATE public.workers SET hire_date = ?1 WHERE id = ?2")
            .setParameter(1, hireDate).setParameter(2, workerId).executeUpdate());
    }

    /** El tipo de documento de un trabajador sembrado. */
    public void setWorkerDocumentType(int workerId, int documentTypeId) {
        QuarkusTransaction.requiringNew().run(() -> entityManager.createNativeQuery(
            "UPDATE public.workers SET document_type_id = ?1 WHERE id = ?2")
            .setParameter(1, documentTypeId).setParameter(2, workerId).executeUpdate());
    }

    /** Las dos marcas de tiempo de un trabajador sembrado, para poder distinguirlas. */
    public void setWorkerTimestamps(int workerId, java.time.OffsetDateTime createdAt,
            java.time.OffsetDateTime updatedAt) {
        QuarkusTransaction.requiringNew().run(() -> entityManager.createNativeQuery(
            "UPDATE public.workers SET created_at = ?1, updated_at = ?2 WHERE id = ?3")
            .setParameter(1, createdAt).setParameter(2, updatedAt).setParameter(3, workerId).executeUpdate());
    }

    /** Quien creo y quien modifico. Cualquiera de los dos puede ir en nulo. */
    public void setWorkerAudit(int workerId, Integer createdByUserId, Integer updatedByUserId) {
        QuarkusTransaction.requiringNew().run(() -> entityManager.createNativeQuery(
            "UPDATE public.workers SET created_by = ?1, updated_by = ?2 WHERE id = ?3")
            .setParameter(1, createdByUserId).setParameter(2, updatedByUserId)
            .setParameter(3, workerId).executeUpdate());
    }

    /**
     * Ficha de conductor sobre un trabajador YA sembrado. El fixture de operaciones siembra
     * siempre el suyo; el detalle necesita ponerle una ficha a uno que ya existe.
     */
    public int seedDriverProfileFor(int workerId, String licenseNumber, String licenseCategory,
            String statusName, boolean isActive) {
        return QuarkusTransaction.requiringNew().call(() -> {
            Object id = entityManager.createNativeQuery(
                "INSERT INTO public.drivers (worker_id, license_number, category, status_id, is_active) "
                    + "VALUES (?1, ?2, ?3, ?4, ?5) RETURNING id")
                .setParameter(1, workerId).setParameter(2, licenseNumber)
                .setParameter(3, licenseCategory).setParameter(4, resourceStatusId(statusName))
                .setParameter(5, isActive)
                .getSingleResult();
            return ((Number) id).intValue();
        });
    }

    /** Usuario de prueba ACTIVO sobre un trabajador ya sembrado; devuelve su id. */
    public int seedUserFor(int workerId, String username, String roleName) {
        return seedUserFor(workerId, username, roleName, true);
    }

    /**
     * Usuario de prueba sobre un trabajador ya sembrado; devuelve su id. {@code roleName} tiene que
     * ser el cargo de ese trabajador, porque la cuenta no tiene rol propio: si no, falla.
     *
     * <p>El nombre DEBE empezar con el prefijo que usa la limpieza. Se comprueba acá y no se
     * confía en quien llama: sobre un trabajador que no es de prueba, la limpieza encuentra la
     * cuenta solo por el prefijo, y un nombre fuera de él queda para siempre.
     */
    public int seedUserFor(int workerId, String username, String roleName, boolean isActive) {
        requirePrefix(username, "ztestuser", "seedUserFor");
        if (!username.equals(username.toLowerCase(Locale.ROOT))) {
            throw new IllegalArgumentException(
                "seedUserFor exige el nombre en minúsculas porque la base rechaza las mayúsculas; recibió: " + username);
        }
        return QuarkusTransaction.requiringNew().call(() -> {
            Object[] seeded = (Object[]) entityManager.createNativeQuery(
                "INSERT INTO public.users (username, password_hash, worker_id, is_active, created_at) "
                    + "VALUES (?1, 'ztest-no-login', ?2, ?3, CURRENT_TIMESTAMP) "
                    + "RETURNING id, (SELECT r.name FROM public.workers w JOIN public.roles r "
                    + "ON r.id = w.role_id WHERE w.id = users.worker_id)")
                .setParameter(1, username).setParameter(2, workerId).setParameter(3, isActive)
                .getSingleResult();
            if (!roleName.equals(seeded[1])) {
                throw new IllegalArgumentException("seedUserFor: la cuenta toma el cargo de su trabajador ("
                    + seeded[1] + "), no " + roleName);
            }
            return ((Number) seeded[0]).intValue();
        });
    }

    /**
     * Las cuentas de prueba: las sembradas con el prefijo, y las que el alta crea, con el nombre generado,
     * sobre un trabajador de prueba.
     */
    private static final String TEST_ACCOUNTS = "(SELECT id FROM public.users WHERE username LIKE 'ztestuser%' "
        + "OR worker_id IN (SELECT id FROM public.workers WHERE document_number LIKE 'ZTEST%'))";

    /**
     * Borra lo que cuelga de los trabajadores de prueba y despues los trabajadores.
     *
     * <p>El ORDEN no es opcional y por eso esta escrito: hay un ciclo de claves foraneas
     * entre el usuario, que apunta a su trabajador, y el trabajador, que apunta al usuario
     * que lo creo. Primero se sueltan esas dos columnas, despues se borran los hijos y al
     * final el padre. Sin esto, la primera corrida que siembre un usuario de prueba deja la
     * base trabada y el error culpa al fixture y no al defecto.
     */
    public void deleteTestWorkerDependents() {
        QuarkusTransaction.requiringNew().run(() -> {
            entityManager.createNativeQuery(
                "DELETE FROM public.worker_audit_logs WHERE worker_id IN "
                    + "(SELECT id FROM public.workers WHERE document_number LIKE 'ZTEST%')").executeUpdate();
            entityManager.createNativeQuery(
                "UPDATE public.workers SET created_by = NULL, updated_by = NULL "
                    + "WHERE document_number LIKE 'ZTEST%'").executeUpdate();
            entityManager.createNativeQuery(
                "DELETE FROM public.drivers WHERE worker_id IN "
                    + "(SELECT id FROM public.workers WHERE document_number LIKE 'ZTEST%')").executeUpdate();
            // La bitacora apunta a su AUTOR ademas de a su trabajador: una fila de un
            // trabajador ajeno escrita por un usuario de prueba traba este borrado.
            entityManager.createNativeQuery(
                "DELETE FROM public.worker_audit_logs WHERE changed_by IN "
                    + TEST_ACCOUNTS).executeUpdate();
            // Lo mismo un producto de prueba que creo un usuario de prueba, si una corrida cortada
            // no llego a la limpieza de almacen.
            entityManager.createNativeQuery(
                "DELETE FROM almacen.products WHERE name LIKE ?1 AND created_by IN "
                    + TEST_ACCOUNTS)
                .setParameter(1, PREFIX + "%").executeUpdate();
            // El rastro de las cuentas apunta a la cuenta y a su autor, y la autoria de una cuenta a
            // otra: una fila de una cuenta de prueba, o firmada por una, traba el borrado de abajo.
            entityManager.createNativeQuery(
                "DELETE FROM public.user_audit_logs WHERE user_id IN "
                    + TEST_ACCOUNTS + " OR changed_by IN "
                    + TEST_ACCOUNTS).executeUpdate();
            // Una unidad de flota firmada por una cuenta de prueba, si una corrida cortada no llego a
            // borrarla: se suelta la firma y la unidad la borra el barrido de la flota.
            for (String fleetTable : List.of("public.tractors", "public.trailers", "public.escort_vehicles")) {
                entityManager.createNativeQuery("UPDATE " + fleetTable + " SET "
                    + "created_by = CASE WHEN created_by IN " + TEST_ACCOUNTS + " THEN NULL ELSE created_by END, "
                    + "updated_by = CASE WHEN updated_by IN " + TEST_ACCOUNTS + " THEN NULL ELSE updated_by END, "
                    + "deactivated_by = CASE WHEN deactivated_by IN " + TEST_ACCOUNTS
                    + " THEN NULL ELSE deactivated_by END WHERE created_by IN " + TEST_ACCOUNTS
                    + " OR updated_by IN " + TEST_ACCOUNTS + " OR deactivated_by IN " + TEST_ACCOUNTS).executeUpdate();
            }
            // Una fila del rastro de la flota firmada por una cuenta de prueba traba el borrado de abajo.
            entityManager.createNativeQuery(
                "DELETE FROM public.fleet_unit_audit_logs WHERE changed_by IN " + TEST_ACCOUNTS).executeUpdate();
            // Lo mismo un documento de la flota que una cuenta de prueba registro o corrigio.
            entityManager.createNativeQuery("DELETE FROM public.fleet_documents WHERE registered_by IN "
                + TEST_ACCOUNTS + " OR corrected_by IN " + TEST_ACCOUNTS).executeUpdate();
            entityManager.createNativeQuery(
                "UPDATE public.users SET created_by = NULL WHERE created_by IN "
                    + TEST_ACCOUNTS).executeUpdate();
            entityManager.createNativeQuery(
                "UPDATE public.users SET updated_by = NULL WHERE updated_by IN "
                    + TEST_ACCOUNTS).executeUpdate();
            entityManager.createNativeQuery(
                "DELETE FROM public.users WHERE id IN " + TEST_ACCOUNTS).executeUpdate();
        });
    }

    // ---------- lectores para medir lo que dejo una escritura --------------------

    /**
     * Cuantos trabajadores hay con ese numero de documento. Es la aserción de "el rechazo no
     * dejo nada": un 4xx que igual grabo la fila se ve solo contando.
     */
    public int countWorkersByDocumentNumber(String documentNumber) {
        return ((Number) entityManager.createNativeQuery(
            "SELECT count(*) FROM public.workers WHERE document_number = ?1")
            .setParameter(1, documentNumber).getSingleResult()).intValue();
    }

    /** Lo que quedo en la fila del trabajador. */
    public record WorkerRow(int roleId, LocalDate hireDate, Integer createdBy, Integer updatedBy,
        String firstName, String paternalLastName, String documentNumber, String phone,
        boolean isActive, OffsetDateTime createdAt, OffsetDateTime updatedAt, int documentTypeId) {}

    public WorkerRow workerRowOf(int workerId) {
        Object[] row = (Object[]) entityManager.createNativeQuery(
            "SELECT role_id, hire_date, created_by, updated_by, first_name, paternal_last_name, "
                + "document_number, phone, is_active, created_at, updated_at, document_type_id "
                + "FROM public.workers WHERE id = ?1")
            .setParameter(1, workerId).getSingleResult();
        return new WorkerRow(((Number) row[0]).intValue(), (LocalDate) row[1],
            row[2] == null ? null : ((Number) row[2]).intValue(),
            row[3] == null ? null : ((Number) row[3]).intValue(),
            (String) row[4], (String) row[5], (String) row[6], (String) row[7],
            (Boolean) row[8], timestampOf(row[9]), timestampOf(row[10]),
            ((Number) row[11]).intValue());
    }

    /** Lo que quedo en la ficha de conductor de un trabajador, o nulo si no tiene. */
    public record DriverRow(int id, String licenseNumber, String category, int statusId,
        boolean isActive, OffsetDateTime createdAt) {}

    public DriverRow driverRowOf(int workerId) {
        var rows = entityManager.createNativeQuery(
            "SELECT id, license_number, category, status_id, is_active, created_at "
                + "FROM public.drivers WHERE worker_id = ?1")
            .setParameter(1, workerId).getResultList();
        if (rows.isEmpty()) {
            return null;
        }
        Object[] row = (Object[]) rows.get(0);
        return new DriverRow(((Number) row[0]).intValue(), (String) row[1], (String) row[2],
            ((Number) row[3]).intValue(), (Boolean) row[4], timestampOf(row[5]));
    }

    /** Las filas de bitacora de un trabajador, de la mas vieja a la mas nueva. */
    public record WorkerAuditRow(String changeType, String fieldName, String fieldLabel,
        String oldValue, String newValue, String reason, Integer changedBy,
        OffsetDateTime loggedAt) {}

    @SuppressWarnings("unchecked")
    public List<WorkerAuditRow> workerAuditRows(int workerId) {
        List<Object[]> rows = entityManager.createNativeQuery(
            "SELECT change_type, field_name, field_label, old_value, new_value, reason, "
                + "changed_by, logged_at FROM public.worker_audit_logs "
                + "WHERE worker_id = ?1 ORDER BY id")
            .setParameter(1, workerId).getResultList();
        return rows.stream().map(row -> new WorkerAuditRow((String) row[0], (String) row[1],
            (String) row[2], (String) row[3], (String) row[4], (String) row[5],
            row[6] == null ? null : ((Number) row[6]).intValue(),
            timestampOf(row[7]))).toList();
    }

    /** Cuantas filas de bitacora escribio un usuario, en toda la tabla. */
    public int countWorkerAuditRowsByAuthor(int userId) {
        return ((Number) entityManager.createNativeQuery(
            "SELECT count(*) FROM public.worker_audit_logs WHERE changed_by = ?1")
            .setParameter(1, userId).getSingleResult()).intValue();
    }

    /**
     * Una columna con zona, venga como venga. Una consulta nativa no promete el tipo Java de
     * un {@code timestamptz}: segun el driver y la version llega como instante o con desfase,
     * y convertir a ciegas revienta con un error que no dice nada del caso que fallo.
     */
    private static OffsetDateTime timestampOf(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof OffsetDateTime offsetDateTime) {
            return offsetDateTime;
        }
        if (value instanceof java.time.Instant instant) {
            return instant.atOffset(java.time.ZoneOffset.UTC);
        }
        if (value instanceof java.sql.Timestamp timestamp) {
            return timestamp.toInstant().atOffset(java.time.ZoneOffset.UTC);
        }
        throw new IllegalStateException("tipo inesperado para una marca de tiempo: " + value.getClass());
    }

    /** El id de un cargo por su nombre de sistema, para afirmar contra la fila. */
    public int roleIdOf(String roleName) {
        return roleRepository.findByName(roleName).orElseThrow(
            () -> new IllegalArgumentException("El rol " + roleName + " no existe")).id;
    }

    /** El nombre del trabajador que tiene ese documento, para saber CUAL fila sobrevivio. */
    public String firstNameOfWorkerByDocument(String documentNumber) {
        var rows = entityManager.createNativeQuery(
            "SELECT first_name FROM public.workers WHERE document_number = ?1")
            .setParameter(1, documentNumber).getResultList();
        return rows.isEmpty() ? null : (String) rows.get(0);
    }

    /** Cuantas fichas hay con esa licencia. */
    public int countDriversByLicense(String licenseNumber) {
        return ((Number) entityManager.createNativeQuery(
            "SELECT count(*) FROM public.drivers WHERE license_number = ?1")
            .setParameter(1, licenseNumber).getSingleResult()).intValue();
    }

    /**
     * El id de la fila del catalogo de disponibilidad para ese nombre, sin distinguir caja, o
     * nulo si el catalogo de ESTE ambiente no la tiene. Devuelve nulo en vez de reventar porque
     * quien lo usa mide justamente la ausencia.
     */
    public Integer resourceStatusRowIdIgnoringCase(String catalogName) {
        var rows = entityManager.createNativeQuery(
            "SELECT id FROM public.resource_statuses WHERE lower(name) = lower(?1) ORDER BY id")
            .setParameter(1, catalogName).getResultList();
        return rows.isEmpty() ? null : ((Number) rows.get(0)).intValue();
    }

    /**
     * Apaga un usuario de prueba, para medir que una escritura exija un actor VIGENTE y no solo
     * existente. Mismo guardia de prefijo que el resto: apagar al administrador sembrado
     * dejaria en rojo toda la suite.
     */
    public void deactivateUser(int userId) {
        QuarkusTransaction.requiringNew().run(() -> {
            int changed = entityManager.createNativeQuery(
                "UPDATE public.users SET is_active = false "
                    + "WHERE id = ?1 AND username LIKE 'ztestuser%'")
                .setParameter(1, userId).executeUpdate();
            if (changed != 1) {
                throw new IllegalArgumentException(
                    "deactivateUser solo toca usuarios ztestuser%; no cambio nada para el id " + userId);
            }
        });
    }

    /**
     * El MENOR id del catalogo de disponibilidad para ese nombre, sin distinguir caja. Es lo
     * que una escritura tiene que elegir cuando la base arrastra la misma fila en dos cajas.
     */
    public int lowestResourceStatusIdIgnoringCase(String catalogName) {
        return ((Number) entityManager.createNativeQuery(
            "SELECT min(id) FROM public.resource_statuses WHERE lower(name) = lower(?1)")
            .setParameter(1, catalogName).getSingleResult()).intValue();
    }

    /**
     * Le cambia el rol a una cuenta de prueba, que es el cargo de su trabajador: cambia ese cargo.
     * Para medir que una regla lea el rol de la BASE y no el grupo del token.
     *
     * <p>Exige el prefijo igual que el sembrador: sin eso, un descuido le cambia el rol al
     * administrador sembrado y deja en rojo toda la suite, en clases que no tienen nada que
     * ver con la que lo hizo.
     */
    public void setUserRole(int userId, String roleName) {
        QuarkusTransaction.requiringNew().run(() -> {
            int changed = entityManager.createNativeQuery(
                "UPDATE public.workers SET role_id = (SELECT id FROM public.roles WHERE name = ?1) "
                    + "WHERE id = (SELECT worker_id FROM public.users WHERE id = ?2 "
                    + "AND username LIKE 'ztestuser%') AND document_number LIKE 'ZTEST%'")
                .setParameter(1, roleName).setParameter(2, userId).executeUpdate();
            if (changed != 1) {
                throw new IllegalArgumentException(
                    "setUserRole solo toca usuarios ztestuser% de trabajadores ZTEST%; "
                        + "no cambio nada para el id " + userId);
            }
        });
    }

    /**
     * Le cambia la disponibilidad a la FICHA de un conductor de prueba, desde su propia
     * transaccion, para medir que dos escrituras sin coordinar sobre la misma fila no se pisen.
     *
     * <p>Mismo guardia de prefijo que el resto: solo toca fichas cuya licencia sea de prueba.
     */
    public void setDriverStatus(int workerId, String statusName) {
        QuarkusTransaction.requiringNew().run(() -> {
            int changed = entityManager.createNativeQuery(
                "UPDATE public.drivers SET status_id = ?1 WHERE worker_id = ?2 "
                    + "AND license_number LIKE 'ZTESTL%'")
                .setParameter(1, resourceStatusId(statusName)).setParameter(2, workerId)
                .executeUpdate();
            if (changed != 1) {
                throw new IllegalArgumentException(
                    "setDriverStatus solo toca fichas ZTESTL%; no cambio nada para el trabajador "
                        + workerId);
            }
        });
    }

    /**
     * Le cambia el cargo a un trabajador de prueba desde su propia transaccion; si tiene cuenta, es
     * tambien su rol. Gemelo de {@link #setUserRole(int, String)}, que llega por la cuenta.
     *
     * <p>Mismo guardia de prefijo que su gemelo, y por el mismo motivo: sin el, un descuido le
     * cambia el cargo a un trabajador sembrado del catalogo y deja en rojo clases que no tienen
     * nada que ver con la que lo hizo.
     */
    public void setWorkerRole(int workerId, String roleName) {
        QuarkusTransaction.requiringNew().run(() -> {
            int changed = entityManager.createNativeQuery(
                "UPDATE public.workers SET role_id = (SELECT id FROM public.roles WHERE name = ?1) "
                    + "WHERE id = ?2 AND document_number LIKE 'ZTEST%'")
                .setParameter(1, roleName).setParameter(2, workerId).executeUpdate();
            if (changed != 1) {
                throw new IllegalArgumentException(
                    "setWorkerRole solo toca trabajadores ZTEST%; no cambio nada para el id "
                        + workerId);
            }
        });
    }

    /**
     * Un ACTOR de prueba completo: el trabajador con ese cargo y su usuario con el mismo rol.
     * Devuelve el id del usuario, que es lo que va como sujeto del token.
     *
     * <p>Vive en el fixture compartido y no en una clase de test porque la edicion y el cambio
     * de estado necesitan exactamente el mismo actor, y la regla de rango que los tres miden
     * lee el cargo del trabajador del usuario.
     */
    public int seedActorUser(String roleName, String suffix) {
        return seedActor(roleName, suffix).userId();
    }

    /** Un actor de prueba, con el id de su usuario Y el de su trabajador. */
    public record ActorSeed(int userId, int workerId) {}

    /**
     * El actor completo. La edicion lo necesita porque hay reglas sobre el trabajador DE LA
     * SESION (nadie se cambia su propio cargo), y sin el id del trabajador esos casos no se
     * pueden escribir. El apellido es el cargo con espacios: con guion bajo no pasaria la regla
     * del nombre al reenviar la ficha.
     */
    public ActorSeed seedActor(String roleName, String suffix) {
        int workerId = seedWorker("ZTESTA" + suffix, "Actor", roleName.replace('_', ' '), roleName, true);
        // Solo el usuario va en minusculas: el documento del trabajador sale del mismo sufijo.
        return new ActorSeed(seedUserFor(workerId, "ztestuser" + suffix.toLowerCase(Locale.ROOT), roleName), workerId);
    }

    /** El nombre de sistema del rol de un usuario, que es el cargo de su trabajador. */
    public String userRoleNameOf(int userId) {
        return (String) entityManager.createNativeQuery(
            "SELECT r.name FROM public.users u JOIN public.workers w ON w.id = u.worker_id "
                + "JOIN public.roles r ON r.id = w.role_id WHERE u.id = ?1")
            .setParameter(1, userId).getSingleResult();
    }

    /** Cuantos usuarios tiene un trabajador. Es cero o uno: la columna es unica. */
    public int countUsersByWorkerId(int workerId) {
        return ((Number) entityManager.createNativeQuery(
            "SELECT count(*) FROM public.users WHERE worker_id = ?1")
            .setParameter(1, workerId).getSingleResult()).intValue();
    }

    /** Enciende o apaga un usuario de prueba, con el mismo guardia de prefijo que el resto. */
    public void setUserActive(int userId, boolean isActive) {
        QuarkusTransaction.requiringNew().run(() -> {
            int changed = entityManager.createNativeQuery(
                "UPDATE public.users SET is_active = ?1 WHERE id = ?2 AND username LIKE 'ztestuser%'")
                .setParameter(1, isActive).setParameter(2, userId).executeUpdate();
            if (changed != 1) {
                throw new IllegalArgumentException(
                    "setUserActive solo toca usuarios ztestuser%; no cambio nada para el id " + userId);
            }
        });
    }

    /** Si la cuenta esta vigente, leido de la fila: el cambio de estado la apaga en cascada. */
    public boolean userIsActive(int userId) {
        return (Boolean) entityManager.createNativeQuery(
            "SELECT is_active FROM public.users WHERE id = ?1").setParameter(1, userId).getSingleResult();
    }

    public int userSessionVersionOf(int userId) {
        return ((Number) entityManager.createNativeQuery(
            "SELECT session_version FROM public.users WHERE id = ?1").setParameter(1, userId).getSingleResult())
            .intValue();
    }

    /** La autoria de una cuenta: quien la creo, quien la cambio por ultima vez y cuando. */
    public record UserAuthorship(Integer createdBy, Integer updatedBy, OffsetDateTime createdAt,
        OffsetDateTime updatedAt) {}

    public UserAuthorship userAuthorshipOf(int userId) {
        Object[] row = (Object[]) entityManager.createNativeQuery(
            "SELECT created_by, updated_by, created_at, updated_at FROM public.users WHERE id = ?1")
            .setParameter(1, userId).getSingleResult();
        return new UserAuthorship(row[0] == null ? null : ((Number) row[0]).intValue(),
            row[1] == null ? null : ((Number) row[1]).intValue(), timestampOf(row[2]), timestampOf(row[3]));
    }

    /** Las filas del rastro de una cuenta, de la mas vieja a la mas nueva. */
    public record UserAuditRow(String changeType, String fieldName, String fieldLabel, String oldValue,
        String newValue, Integer changedBy, OffsetDateTime loggedAt) {}

    @SuppressWarnings("unchecked")
    public List<UserAuditRow> userAuditRows(int userId) {
        List<Object[]> rows = entityManager.createNativeQuery(
            "SELECT change_type, field_name, field_label, old_value, new_value, changed_by, logged_at "
                + "FROM public.user_audit_logs WHERE user_id = ?1 ORDER BY id")
            .setParameter(1, userId).getResultList();
        return rows.stream().map(row -> new UserAuditRow((String) row[0], (String) row[1], (String) row[2],
            (String) row[3], (String) row[4], row[5] == null ? null : ((Number) row[5]).intValue(),
            timestampOf(row[6]))).toList();
    }

    /** La autoria de todas las cuentas, una linea por cuenta: para afirmar que una escritura no movio ninguna. */
    @SuppressWarnings("unchecked")
    public List<String> authorshipOfEveryAccount() {
        return entityManager.createNativeQuery(
            "SELECT id || '|' || coalesce(created_by::text, '-') || '|' || coalesce(updated_by::text, '-') "
                + "|| '|' || updated_at::text FROM public.users ORDER BY id").getResultList();
    }

    /** Cada fila del rastro de cuentas entera, como texto: para buscar lo que nunca tiene que guardar. */
    @SuppressWarnings("unchecked")
    public List<String> userAuditRowsAsText() {
        return entityManager.createNativeQuery("SELECT row_to_json(l)::text FROM public.user_audit_logs l")
            .getResultList();
    }

    /** Enciende o apaga un trabajador de prueba por SQL, con el guardia de prefijo. */
    public void setWorkerActive(int workerId, boolean isActive) {
        QuarkusTransaction.requiringNew().run(() -> {
            int changed = entityManager.createNativeQuery(
                "UPDATE public.workers SET is_active = ?1 WHERE id = ?2 AND document_number LIKE 'ZTEST%'")
                .setParameter(1, isActive).setParameter(2, workerId).executeUpdate();
            if (changed != 1) {
                throw new IllegalArgumentException(
                    "setWorkerActive solo toca trabajadores ZTEST%; no cambio nada para el id " + workerId);
            }
        });
    }

    /**
     * Le da a una cuenta de prueba la contrasena de una cuenta sembrada, copiando su hash. Las
     * cuentas de prueba nacen sin contrasena usable, y el inicio de sesion mira la contrasena
     * ANTES que la vigencia: sin esto, medir que una cuenta apagada no entra daria "credenciales
     * invalidas" en vez de "cuenta inactiva". Solo escribe sobre ztestuser%.
     */
    public void copyPasswordHashFrom(int userId, String sourceUsername) {
        QuarkusTransaction.requiringNew().run(() -> {
            int changed = entityManager.createNativeQuery(
                "UPDATE public.users SET password_hash = (SELECT password_hash FROM public.users "
                    + "WHERE username = ?1) WHERE id = ?2 AND username LIKE 'ztestuser%'")
                .setParameter(1, sourceUsername).setParameter(2, userId).executeUpdate();
            if (changed != 1) {
                throw new IllegalArgumentException(
                    "copyPasswordHashFrom solo toca usuarios ztestuser%; no cambio nada para el id " + userId);
            }
        });
    }

    /** Tipo de documento de prueba; devuelve su id. El patron puede ir en nulo. */
    public int seedDocumentType(String code, String name, int maxLength, String validationPattern,
            boolean isActive) {
        requirePrefix(code, "ZTDOC", "seedDocumentType");
        return QuarkusTransaction.requiringNew().call(() -> {
            Object id = entityManager.createNativeQuery(
                "INSERT INTO public.document_types (code, name, max_length, validation_pattern, is_active) "
                    + "VALUES (?1, ?2, ?3, ?4, ?5) RETURNING id")
                .setParameter(1, code).setParameter(2, name).setParameter(3, maxLength)
                .setParameter(4, validationPattern).setParameter(5, isActive)
                .getSingleResult();
            return ((Number) id).intValue();
        });
    }

    /** Borra los tipos de documento de prueba. */
    public void deleteTestDocumentTypes() {
        QuarkusTransaction.requiringNew().run(() -> entityManager.createNativeQuery(
            "DELETE FROM public.document_types WHERE code LIKE 'ZTDOC%'").executeUpdate());
    }

    /** Rol de prueba; devuelve su id. */
    public int seedRole(String name, String description, int level, boolean canLogin,
            String driverProfile, boolean isActive) {
        requirePrefix(name, "ztestrole", "seedRole");
        return QuarkusTransaction.requiringNew().call(() -> {
            Object id = entityManager.createNativeQuery(
                "INSERT INTO public.roles (name, description, level, can_login, driver_profile, is_active) "
                    + "VALUES (?1, ?2, ?3, ?4, ?5, ?6) RETURNING id")
                .setParameter(1, name).setParameter(2, description).setParameter(3, (short) level)
                .setParameter(4, canLogin).setParameter(5, driverProfile).setParameter(6, isActive)
                .getSingleResult();
            return ((Number) id).intValue();
        });
    }

    /**
     * Borra los roles de prueba, soltando primero los trabajadores que les apunten.
     *
     * <p>El paso previo NO es decorativo: desde que el trabajador tiene clave foránea a su
     * rol, una corrida cortada entre sembrar el rol y borrar su trabajador deja la clase de
     * al lado sin poder limpiar, y el error culpa al fixture y no al corte.
     */
    public void deleteTestRoles() {
        QuarkusTransaction.requiringNew().run(() -> {
            entityManager.createNativeQuery(
                "DELETE FROM public.workers WHERE document_number LIKE 'ZTEST%' AND role_id IN "
                    + "(SELECT id FROM public.roles WHERE name LIKE 'ztestrole%')").executeUpdate();
            entityManager.createNativeQuery(
                "DELETE FROM public.roles WHERE name LIKE 'ztestrole%'").executeUpdate();
        });
    }

    /** El nombre de un dato de prueba tiene que empezar con el prefijo que lo limpia. */
    private void requirePrefix(String value, String prefix, String fixture) {
        if (value == null || !value.startsWith(prefix)) {
            throw new IllegalArgumentException(
                fixture + " exige el prefijo " + prefix + " porque la limpieza borra por prefijo; recibió: " + value);
        }
    }

    public void deleteTestWorkers() {
        entityManager.createNativeQuery("DELETE FROM public.workers WHERE document_number LIKE 'ZTEST%'")
            .executeUpdate();
    }
}
