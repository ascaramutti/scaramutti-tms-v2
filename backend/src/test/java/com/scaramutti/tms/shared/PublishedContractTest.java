package com.scaramutti.tms.shared;

import io.quarkus.test.junit.QuarkusTest;
import io.restassured.path.json.JsonPath;
import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static io.restassured.RestAssured.given;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * El contrato que la aplicación PUBLICA, leído como lo lee un cliente.
 *
 * <p>Existe por un accidente concreto: un bloque de rutas mal indentado dejó a un endpoint colgado
 * de la ruta equivocada, con lo cual el listado y el alta pasaron a publicarse bajo
 * {@code /services/{id}} y el detalle desapareció del documento. El YAML seguía siendo válido y
 * seguía teniendo las dos claves, así que verificar "las rutas están" no alcanzaba: hay que mirar
 * QUÉ OPERACIÓN cuelga de CADA ruta.
 *
 * <p>Importa más de lo que parece porque el escaneo de anotaciones está apagado
 * ({@code mp.openapi.scan.disable=true}): este archivo no se genera desde el código, se sirve tal
 * cual, y de él sale el cliente TypeScript del frontend. Nada más lo compara contra la realidad.
 */
@QuarkusTest
class PublishedContractTest {

    private static JsonPath publishedContract() {
        return given()
            // el documento se sirve en la RAIZ, fuera del prefijo de la API y de su filtro de auth
            .basePath("/")
        .when()
            .get("/openapi?format=json")
        .then()
            .statusCode(200)
            .extract().jsonPath();
    }

    /**
     * Toda ruta declarada en el archivo tiene que aparecer en el documento SERVIDO.
     *
     * <p>Este es el invariante que caza el accidente real: cuando un bloque queda mal ubicado, la
     * ruta afectada se queda sin operaciones y el generador directamente la DESCARTA, así que no
     * aparece vacía en el documento, desaparece. Comparar el archivo contra lo servido lo detecta
     * en cualquiera de las rutas publicadas, no solo en las que a alguien se le ocurrió listar.
     */
    @Test
    void publishedContract_servesEveryPathDeclaredInTheFile() throws Exception {
        Set<String> declared = declaredPaths();
        Set<String> served = publishedContract().<String, Object>getMap("paths").keySet();

        assertFalse(declared.isEmpty(), "no se pudo leer ninguna ruta del archivo del contrato");
        Set<String> missing = new TreeSet<>(declared);
        missing.removeAll(served);

        assertTrue(missing.isEmpty(),
            "el archivo declara estas rutas y el documento servido no las publica "
                + "(bloque mal ubicado): " + missing);
    }

    /**
     * Las rutas tal como están escritas en el archivo, sin parsear YAML.
     *
     * <p>Se aceptan con CUALQUIER sangría, no solo la correcta: un bloque indentado de más
     * desaparece del documento servido, y si acá se lo descartara por mal sangrado se caería
     * también del conjunto declarado, con lo cual la comparación no vería nada. Justamente el
     * modo de falla que este test existe para cazar.
     */
    private static Set<String> declaredPaths() throws Exception {
        Pattern pathKey = Pattern.compile("^\\s+(/\\S*):\\s*$");
        Set<String> paths = new TreeSet<>();
        try (var reader = new BufferedReader(new InputStreamReader(
                Objects.requireNonNull(
                    PublishedContractTest.class.getResourceAsStream("/META-INF/openapi.yaml")),
                StandardCharsets.UTF_8))) {
            String line;
            boolean insidePaths = false;
            while ((line = reader.readLine()) != null) {
                if (line.startsWith("paths:")) {
                    insidePaths = true;
                    continue;
                }
                // otra CLAVE de primer nivel cierra la seccion; los comentarios de banner viven
                // en la columna cero y no cierran nada
                if (insidePaths && !line.isBlank() && !line.startsWith("#")
                        && !Character.isWhitespace(line.charAt(0))) {
                    break;
                }
                Matcher matcher = pathKey.matcher(line);
                if (insidePaths && matcher.matches()) {
                    paths.add(matcher.group(1));
                }
            }
        }
        return paths;
    }

    /**
     * Los dos campos que el servidor OMITE según el rol no pueden declararse obligatorios: el
     * cliente TypeScript los tiparía como siempre presentes y explotaría en runtime justo para
     * el rol al que se le omiten.
     */
    @Test
    void publishedContract_doesNotRequireTheFieldsItOmitsByRole() {
        JsonPath contract = publishedContract();

        for (String schema : List.of("ServiceDetailResponse", "ServiceSummaryResponse")) {
            List<String> required = contract.getList("components.schemas." + schema + ".required");
            assertFalse(required.contains("price"),
                schema + " declara price como obligatorio y al despacho se le omite");
            assertFalse(required.contains("currencyCode"),
                schema + " declara currencyCode como obligatorio y al despacho se le omite");
        }
    }

    @Test
    void publishedContract_requiresTheUnitFlagsInTheTripDetailAndInEachReinforcement_notInTheList() {
        JsonPath contract = publishedContract();

        for (String schema : List.of("ServiceDetailResponse", "ServiceAdditionalResourceResponse")) {
            for (String flag : List.of("tractorNeedsReassignment", "trailerNeedsReassignment")) {
                String at = "components.schemas." + schema + ".";
                assertTrue(contract.getList(at + "required").contains(flag), schema + " no exige " + flag);
                assertEquals("boolean", contract.getString(at + "properties." + flag + ".type"), schema + "." + flag);
            }
        }
        assertEquals(List.of("needsReassignment"),
            contract.getMap("components.schemas.ServiceSummaryResponse.properties").keySet().stream()
                .map(Object::toString).filter(property -> property.endsWith("eedsReassignment")).toList());
    }

    @Test
    void publishedContract_keepsEachOperationUnderItsOwnPath() {
        given()
            // el documento se sirve en la RAIZ, fuera del prefijo de la API y de su filtro de auth
            .basePath("/")
        .when()
            .get("/openapi?format=json")
        .then()
            .statusCode(200)
            .body("paths.'/services'.get.operationId", equalTo("listServices"))
            .body("paths.'/services'.post.operationId", equalTo("createService"))
            .body("paths.'/services/{id}'.get.operationId", equalTo("getService"))
            .body("paths.'/services/{id}'.put.operationId", equalTo("updateService"))
            // A QUE respuesta apunta cada status, no solo que exista: apuntar el 409 al cuerpo
            // del 404, o el 412 al de otro recurso, deja al cliente TypeScript tipando mal justo
            // los casos que este endpoint estrena
            .body("paths.'/services/{id}'.put.responses.'409'.$ref",
                equalTo("#/components/responses/Conflict"))
            .body("paths.'/services/{id}'.put.responses.'412'.$ref",
                equalTo("#/components/responses/PreconditionFailed"))
            .body("paths.'/services/{id}'.put.responses.'404'.$ref",
                equalTo("#/components/responses/NotFound"))
            .body("paths.'/services/{id}'.put.responses.'403'", notNullValue())
            .body("paths.'/services/{id}'.put.responses.'200'.headers.ETag", notNullValue())
            // los tres headers que la respuesta manda de verdad
            .body("paths.'/services/{id}'.put.responses.'200'.headers.'Cache-Control'.schema.type",
                equalTo("string"))
            .body("paths.'/services/{id}'.put.responses.'200'.headers.Vary.description",
                containsString("Authorization"))
            .body("paths.'/services/{id}'.get.responses.'200'.headers.Vary.description",
                containsString("Authorization"))
            .body("paths.'/services'.get.responses.'200'.headers.Vary.description",
                containsString("Authorization"))
            .body("paths.'/services'.post.responses.'201'.headers.Vary.description",
                containsString("Authorization"))
            // El strip es el que MAS necesita esto: su ruta es un literal que tambien matchea la
            // plantilla del detalle, asi que un bloque colgado de la ruta equivocada deja las dos
            // claves presentes y la suite verde.
            .body("paths.'/services/stats'.get.operationId", equalTo("getServiceStats"))
            .body("paths.'/services/stats'.get.responses.'200'.headers.'Cache-Control'.schema.type",
                equalTo("string"))
            .body("paths.'/services/stats'.get.responses.'200'.headers.Vary.description",
                containsString("Authorization"))
            // el patrón de la justificación: es lo que traduce al cliente el mínimo REAL (que se
            // mide sobre el texto recortado), y el minLength solo no lo expresa
            .body("components.schemas.ServiceUpdateRequest.properties.justification.pattern",
                equalTo("^\\s*\\S[\\s\\S]{8,}\\S\\s*$"))
            .body("components.schemas.ServiceUpdateRequest.properties.justification.minLength", equalTo(10))
            // una ruta sin operaciones es el sintoma exacto del bloque mal ubicado
            .body("paths.'/services'.put", nullValue())
            .body("paths.'/services/{id}'.post", nullValue());
    }

    /**
     * Los roles, el 403 y las cabeceras de las lecturas de clientes. El cliente generado lleva el
     * 403, pero no los roles ni las cabeceras: sin este test, nada notaria que el contrato los
     * perdio.
     */
    @Test
    void publishedContract_declaresWhoReadsClientsAndThatTheReadIsNotStored() {
        JsonPath contract = publishedContract();
        for (String path : List.of("/clients", "/clients/{id}")) {
            String read = "paths.'" + path + "'.get.";
            assertEquals(List.of("admin", "sales", "general_manager", "operations_manager"),
                contract.getList(read + "'x-required-roles'"), path);
            assertEquals("#/components/responses/Forbidden",
                contract.getString(read + "responses.'403'.$ref"), path);
            assertThat(path,
                contract.getString(read + "responses.'200'.headers.'Cache-Control'.description"),
                containsString("no-store"));
            assertThat(path, contract.getString(read + "responses.'200'.headers.Vary.description"),
                containsString("Authorization"));
        }
    }

    /**
     * Las cabeceras de caché de la sesión: el ingreso y la renovación traen tokens ({@code no-store}
     * y {@code Pragma}, sin {@code Vary}); {@code /auth/me}, los datos de la cuenta ({@code no-store}
     * y {@code Vary}); el cambio de contraseña, las dos cosas (las tres). El cliente generado no lleva
     * cabeceras: sin este test, nada notaría que el contrato las perdió.
     */
    @Test
    void publishedContract_declaresTheSessionResponsesNotStored() {
        JsonPath contract = publishedContract();
        for (String path : List.of("/auth/login", "/auth/refresh")) {
            String headers = "paths.'" + path + "'.post.responses.'200'.headers.";
            assertThat(path, contract.getString(headers + "'Cache-Control'.description"), containsString("no-store"));
            assertThat(path, contract.getString(headers + "Pragma.description"), containsString("no-cache"));
            assertThat(path, contract.get(headers + "Vary"), nullValue());
        }
        String me = "paths.'/auth/me'.get.responses.'200'.headers.";
        assertThat(contract.getString(me + "'Cache-Control'.description"), containsString("no-store"));
        assertThat(contract.getString(me + "Vary.description"), containsString("Authorization"));
        assertThat(contract.get(me + "Pragma"), nullValue());
        String change = "paths.'/auth/change-password'.post.responses.'200'.headers.";
        assertThat(contract.getString(change + "'Cache-Control'.description"), containsString("no-store"));
        assertThat(contract.getString(change + "Pragma.description"), containsString("no-cache"));
        assertThat(contract.getString(change + "Vary.description"), containsString("Authorization"));
    }

    /** El cambio de contraseña responde con una sesión nueva, ya no con un 204, o con el conflicto. */
    @Test
    void publishedContract_answersThePasswordChangeWithANewSession() {
        JsonPath contract = publishedContract();
        String responses = "paths.'/auth/change-password'.post.responses.";
        assertThat(contract.getString(responses + "'200'.content.'application/json'.schema.'$ref'"),
            endsWith("/LoginResponse"));
        assertThat(contract.get(responses + "'204'"), nullValue());
        assertThat(contract.getString(responses
            + "'409'.content.'application/problem+json'.examples.accountBusyOnPasswordChange.value.code"),
            equalTo("AUTH-010"));
    }

    /**
     * Las cabeceras de caché de trabajadores: el listado depende del rol y la ficha trae el
     * documento ({@code no-store} y {@code Vary}, sin {@code Pragma}), y las cuatro escrituras
     * devuelven esa ficha. El cliente generado no lleva cabeceras: sin este test, nada notaría que
     * el contrato las perdió.
     */
    @Test
    void publishedContract_declaresTheWorkerResponsesNotStored() {
        JsonPath contract = publishedContract();
        for (String success : List.of(
                "'/workers'.get.responses.'200'", "'/workers'.post.responses.'201'",
                "'/workers/{id}'.get.responses.'200'", "'/workers/{id}'.put.responses.'200'",
                "'/workers/{id}/deactivate'.post.responses.'200'",
                "'/workers/{id}/reactivate'.post.responses.'200'")) {
            String headers = "paths." + success + ".headers.";
            assertThat(success, contract.getString(headers + "'Cache-Control'.description"),
                containsString("no-store"));
            assertThat(success, contract.getString(headers + "Vary.description"),
                containsString("Authorization"));
            assertThat(success, contract.get(headers + "Pragma"), nullValue());
        }
    }

    /**
     * La lista de cuentas: quién la lee, sus respuestas de error, las cabeceras de caché y las claves
     * exactas de cada fila (sin hash, sin versión de las sesiones y sin bloqueo). El documento servido es
     * este archivo y no el código: esto fija lo que declara; que el recurso exista lo miden
     * {@code CodeLayerAuthGuardTest} y {@code UserAccountsResourceTest}.
     */
    @Test
    void publishedContract_declaresWhoReadsTheAccountsAndWhatEachRowBrings() {
        JsonPath contract = publishedContract();
        String list = "paths.'/users'.get.";
        assertEquals("listUserAccounts", contract.getString(list + "operationId"));
        assertEquals(List.of("admin", "general_manager", "operations_manager", "finance_manager"),
            contract.getList(list + "'x-required-roles'"));
        assertEquals("#/components/responses/Unauthorized", contract.getString(list + "responses.'401'.$ref"));
        assertEquals("#/components/responses/Forbidden", contract.getString(list + "responses.'403'.$ref"));
        String headers = list + "responses.'200'.headers.";
        assertThat(contract.getString(headers + "'Cache-Control'.description"), containsString("no-store"));
        assertThat(contract.getString(headers + "Vary.description"), containsString("Authorization"));
        assertThat(contract.get(headers + "Pragma"), nullValue());
        assertEquals("array", contract.getString(list + "responses.'200'.content.'application/json'.schema.type"));
        assertThat(contract.getString(list + "responses.'200'.content.'application/json'.schema.items.$ref"),
            endsWith("/UserAccountSummaryResponse"));
        // El filtro, tal como lo toma el cliente generado: un booleano opcional en la consulta.
        assertEquals(List.of("isActive"), contract.getList(list + "parameters.name"));
        assertEquals("query", contract.getString(list + "parameters[0].in"));
        assertEquals("boolean", contract.getString(list + "parameters[0].schema.type"));
        assertThat(contract.get(list + "parameters[0].required"), nullValue());

        // Lo que el cliente generado tipa como obligatorio, y con qué tipo.
        String row = "components.schemas.UserAccountSummaryResponse.";
        assertEquals(Set.of("id", "username", "worker", "role", "isActive"),
            contract.getMap(row + "properties").keySet());
        assertEquals(List.of("id", "username", "worker", "role", "isActive"), contract.getList(row + "required"));
        assertThat(contract.getString(row + "properties.worker.$ref"), endsWith("/UserAccountWorkerRef"));
        assertThat(contract.getString(row + "properties.role.$ref"), endsWith("/RoleResponse"));
        assertEquals("integer|int32", contract.getString(row + "properties.id.type") + "|"
            + contract.getString(row + "properties.id.format"));
        assertEquals("string", contract.getString(row + "properties.username.type"));
        assertEquals("boolean", contract.getString(row + "properties.isActive.type"));
        String worker = "components.schemas.UserAccountWorkerRef.";
        assertEquals(Set.of("id", "fullName", "isActive"), contract.getMap(worker + "properties").keySet());
        assertEquals(List.of("id", "fullName", "isActive"), contract.getList(worker + "required"));
        assertEquals("integer|int32", contract.getString(worker + "properties.id.type") + "|"
            + contract.getString(worker + "properties.id.format"));
        assertEquals("string", contract.getString(worker + "properties.fullName.type"));
        assertEquals("boolean", contract.getString(worker + "properties.isActive.type"));
    }

    @Test
    void publishedContract_declaresWhoReadsTheAccountCandidatesAndWhatEachOneBrings() {
        JsonPath contract = publishedContract();
        String get = "paths.'/user-account-candidates'.get.";
        assertEquals("listUserAccountCandidates", contract.getString(get + "operationId"));
        assertEquals(List.of("admin", "general_manager", "operations_manager", "finance_manager"),
            contract.getList(get + "'x-required-roles'"));
        assertEquals(Set.of("200", "400", "401", "403"), contract.getMap(get + "responses").keySet());
        assertEquals("#/components/responses/BadRequest", contract.getString(get + "responses.'400'.$ref"));
        assertEquals("#/components/responses/Unauthorized", contract.getString(get + "responses.'401'.$ref"));
        assertEquals("#/components/responses/Forbidden", contract.getString(get + "responses.'403'.$ref"));
        String headers = get + "responses.'200'.headers.";
        assertThat(contract.getString(headers + "'Cache-Control'.description"), containsString("no-store"));
        assertThat(contract.getString(headers + "Vary.description"), containsString("Authorization"));
        assertThat(contract.get(headers + "Pragma"), nullValue());
        assertEquals("array", contract.getString(get + "responses.'200'.content.'application/json'.schema.type"));
        assertThat(contract.getString(get + "responses.'200'.content.'application/json'.schema.items.$ref"),
            endsWith("/UserAccountCandidateResponse"));
        assertEquals(List.of("q", "workerId"), contract.getList(get + "parameters.name"));
        assertEquals("query|string|3|200", contract.getString(get + "parameters[0].in") + "|"
            + contract.getString(get + "parameters[0].schema.type") + "|"
            + contract.getString(get + "parameters[0].schema.minLength") + "|"
            + contract.getString(get + "parameters[0].schema.maxLength"));
        assertEquals("query|integer|int32", contract.getString(get + "parameters[1].in") + "|"
            + contract.getString(get + "parameters[1].schema.type") + "|"
            + contract.getString(get + "parameters[1].schema.format"));
        assertThat(contract.get(get + "parameters[0].required"), nullValue());
        assertThat(contract.get(get + "parameters[1].required"), nullValue());

        String row = "components.schemas.UserAccountCandidateResponse.";
        List<String> keys = List.of("workerId", "fullName", "firstName", "paternalLastName", "maternalLastName",
            "role", "proposedUsername");
        assertEquals(keys, contract.getList(row + "required"));
        assertEquals(Set.copyOf(keys), contract.getMap(row + "properties").keySet());
        assertEquals("integer|int32", contract.getString(row + "properties.workerId.type") + "|"
            + contract.getString(row + "properties.workerId.format"));
        assertEquals(List.of("string", "null"), contract.getList(row + "properties.maternalLastName.type"));
        for (String name : List.of("fullName", "firstName", "paternalLastName")) {
            assertEquals("string", contract.get(row + "properties." + name + ".type"), name);
        }
        assertThat(contract.getString(row + "properties.role.$ref"), endsWith("/RoleResponse"));
        assertEquals("string|^[a-z0-9]{3,50}$", contract.getString(row + "properties.proposedUsername.type") + "|"
            + contract.getString(row + "properties.proposedUsername.pattern"));
    }

    /**
     * El detalle de una cuenta: quién lo lee, sus respuestas de error con el ejemplo de {@code USR-001},
     * las cabeceras de caché y las claves exactas, con los autores obligatorios y anulables. El
     * trabajador del detalle suma las partes del nombre sin redefinir el nombre completo de la lista.
     */
    @Test
    void publishedContract_declaresWhoReadsAnAccountAndWhatItBrings() {
        JsonPath contract = publishedContract();
        String get = "paths.'/users/{id}'.get.";
        assertEquals("getUserAccount", contract.getString(get + "operationId"));
        assertEquals(List.of("admin", "general_manager", "operations_manager", "finance_manager"),
            contract.getList(get + "'x-required-roles'"));
        assertEquals(List.of("id"), contract.getList("paths.'/users/{id}'.parameters.name"));
        assertEquals("path|integer", contract.getString("paths.'/users/{id}'.parameters[0].in") + "|"
            + contract.getString("paths.'/users/{id}'.parameters[0].schema.type"));
        assertEquals("#/components/responses/Unauthorized", contract.getString(get + "responses.'401'.$ref"));
        assertEquals("#/components/responses/Forbidden", contract.getString(get + "responses.'403'.$ref"));
        assertEquals("#/components/responses/NotFound", contract.getString(get + "responses.'404'.$ref"));
        assertEquals("USR-001", contract.getString("components.responses.NotFound.content."
            + "'application/problem+json'.examples.userAccountNotFound.value.code"));
        String headers = get + "responses.'200'.headers.";
        assertThat(contract.getString(headers + "'Cache-Control'.description"), containsString("no-store"));
        assertThat(contract.getString(headers + "Vary.description"), containsString("Authorization"));
        assertThat(contract.get(headers + "Pragma"), nullValue());
        assertThat(contract.getString(get + "responses.'200'.content.'application/json'.schema.$ref"),
            endsWith("/UserAccountDetailResponse"));

        // Lo que el cliente generado tipa como obligatorio, y con qué tipo.
        String detail = "components.schemas.UserAccountDetailResponse.";
        List<String> keys = List.of(
            "id", "username", "worker", "role", "isActive", "createdAt", "createdBy", "updatedAt", "updatedBy");
        assertEquals(Set.copyOf(keys), contract.getMap(detail + "properties").keySet());
        assertEquals(keys, contract.getList(detail + "required"));
        assertThat(contract.getString(detail + "properties.worker.$ref"), endsWith("/UserAccountWorkerDetailRef"));
        assertThat(contract.getString(detail + "properties.role.$ref"), endsWith("/RoleResponse"));
        assertEquals("integer|int32", contract.getString(detail + "properties.id.type") + "|"
            + contract.getString(detail + "properties.id.format"));
        assertEquals("string", contract.getString(detail + "properties.username.type"));
        assertEquals("boolean", contract.getString(detail + "properties.isActive.type"));
        for (String author : List.of("createdBy", "updatedBy")) {
            assertThat(author, contract.getString(detail + "properties." + author + ".anyOf[0].$ref"),
                endsWith("/UserRef"));
            assertEquals("null", contract.getString(detail + "properties." + author + ".anyOf[1].type"), author);
        }
        for (String instant : List.of("createdAt", "updatedAt")) {
            assertEquals("string|date-time", contract.getString(detail + "properties." + instant + ".type") + "|"
                + contract.getString(detail + "properties." + instant + ".format"), instant);
        }
        String worker = "components.schemas.UserAccountWorkerDetailRef.";
        assertThat(contract.getString(worker + "allOf[0].$ref"), endsWith("/UserAccountWorkerRef"));
        assertEquals(Set.of("firstName", "paternalLastName", "maternalLastName"),
            contract.getMap(worker + "allOf[1].properties").keySet());
        assertEquals(List.of("firstName", "paternalLastName", "maternalLastName"),
            contract.getList(worker + "allOf[1].required"));
        assertEquals("string", contract.getString(worker + "allOf[1].properties.firstName.type"));
        assertEquals("string", contract.getString(worker + "allOf[1].properties.paternalLastName.type"));
        assertEquals(List.of("string", "null"), contract.getList(worker + "allOf[1].properties.maternalLastName.type"));
    }

    @Test
    void publishedContract_declaresWhoReadsTheDetailOfAFleetUnit_narrowerThanTheList() {
        JsonPath contract = publishedContract();
        String get = "paths.'/fleet-units/{kind}/{id}'.get.";
        String list = "paths.'/fleet-units'.get.";
        assertEquals("getFleetUnit", contract.getString(get + "operationId"));
        assertEquals(List.of("admin", "general_manager", "operations_manager", "finance_manager"),
            contract.getList(get + "'x-required-roles'"));
        assertEquals("#/components/responses/Forbidden", contract.getString(get + "responses.'403'.$ref"));
        assertEquals("listFleetUnits", contract.getString(list + "operationId"));
        assertEquals(List.of("admin", "general_manager", "operations_manager", "finance_manager", "warehouse_keeper",
                "dispatcher", "sales"),
            contract.getList(list + "'x-required-roles'"));
    }

    @Test
    void publishedContract_declaresWhoReadsTheDocumentsOfAFleetUnit() {
        JsonPath contract = publishedContract();
        String path = "paths.'/fleet-units/{kind}/{id}/documents'.";
        String get = path + "get.";
        assertEquals("listFleetUnitDocuments", contract.getString(get + "operationId"));
        assertEquals(List.of("admin", "general_manager", "operations_manager", "finance_manager"),
            contract.getList(get + "'x-required-roles'"));
        assertEquals("path|true|#/components/schemas/FleetUnitKind|path|true|integer|int32",
            String.join("|", List.of("[0].in", "[0].required", "[0].schema.$ref", "[1].in", "[1].required",
                    "[1].schema.type", "[1].schema.format").stream()
                .map(field -> contract.getString(path + "parameters" + field)).toList()));
        assertEquals(Set.of("200", "401", "403", "404"), contract.getMap(get + "responses").keySet());
        assertEquals("#/components/schemas/FleetUnitDocumentsResponse",
            contract.getString(get + "responses.'200'.content.'application/json'.schema.$ref"));
        assertThat(contract.getString(get + "responses.'200'.headers.'Cache-Control'.description"),
            containsString("no-store"));
        assertThat(contract.getString(get + "responses.'200'.headers.Vary.description"),
            containsString("Authorization"));
        assertEquals(List.of("#/components/responses/Unauthorized", "#/components/responses/Forbidden",
                "#/components/responses/NotFound"),
            List.of("401", "403", "404").stream()
                .map(status -> contract.getString(get + "responses.'" + status + "'.$ref")).toList());
    }

    @Test
    void publishedContract_declaresWhoRegistersADocumentOfAFleetUnit() {
        JsonPath contract = publishedContract();
        String post = "paths.'/fleet-units/{kind}/{id}/documents'.post.";
        assertEquals("registerFleetUnitDocument", contract.getString(post + "operationId"));
        assertEquals(List.of("admin", "general_manager", "operations_manager", "finance_manager"),
            contract.getList(post + "'x-required-roles'"));
        assertEquals("true|#/components/schemas/FleetDocumentRegisterRequest",
            contract.getString(post + "requestBody.required") + "|"
                + contract.getString(post + "requestBody.content.'application/json'.schema.$ref"));
        assertEquals(Set.of("201", "400", "401", "403", "404", "409"), contract.getMap(post + "responses").keySet());
        assertEquals("#/components/schemas/FleetUnitDocumentsResponse",
            contract.getString(post + "responses.'201'.content.'application/json'.schema.$ref"));
        assertThat(contract.getString(post + "responses.'201'.headers.'Cache-Control'.description"),
            containsString("no-store"));
        assertThat(contract.getString(post + "responses.'201'.headers.Vary.description"),
            containsString("Authorization"));
        assertEquals(List.of("BadRequest", "Unauthorized", "Forbidden", "NotFound", "Conflict"),
            List.of("400", "401", "403", "404", "409").stream()
                .map(status -> contract.getString(post + "responses.'" + status + "'.$ref")
                    .replace("#/components/responses/", "")).toList());
        assertEquals("FLT-006", contract.getString("components.responses.BadRequest.content."
            + "'application/problem+json'.examples.fleetDocumentNotApplicable.value.code"));
        assertEquals("409|FLT-010", contract.getString("components.responses.Conflict.content."
            + "'application/problem+json'.examples.fleetUnitInactiveForDocuments.value.status") + "|"
            + contract.getString("components.responses.Conflict.content."
            + "'application/problem+json'.examples.fleetUnitInactiveForDocuments.value.code"));
        String request = "components.schemas.FleetDocumentRegisterRequest.";
        assertEquals("object", contract.getString(request + "type"));
        assertEquals(List.of("type", "expiresOn"), contract.getList(request + "required"));
        assertEquals(Set.of("type", "expiresOn"), contract.getMap(request + "properties").keySet());
        assertEquals("#/components/schemas/FleetDocumentType|string|date",
            contract.getString(request + "properties.type.$ref") + "|"
                + contract.getString(request + "properties.expiresOn.type") + "|"
                + contract.getString(request + "properties.expiresOn.format"));
    }

    @Test
    void publishedContract_declaresWhoCorrectsADocumentOfAFleetUnit() {
        JsonPath contract = publishedContract();
        String path = "paths.'/fleet-units/{kind}/{id}/documents/{documentId}'.";
        String put = path + "put.";
        assertEquals("correctFleetUnitDocument", contract.getString(put + "operationId"));
        assertEquals("kind|path|true|#/components/schemas/FleetUnitKind", String.join("|",
            List.of("name", "in", "required", "schema.$ref").stream()
                .map(field -> contract.getString(path + "parameters[0]." + field)).toList()));
        assertEquals(List.of("id|path|true|integer|int32", "documentId|path|true|integer|int64"),
            List.of(1, 2).stream().map(index -> String.join("|",
                List.of("name", "in", "required", "schema.type", "schema.format").stream()
                    .map(field -> contract.getString(path + "parameters[" + index + "]." + field)).toList())).toList());
        assertEquals(List.of("admin", "general_manager", "operations_manager", "finance_manager"),
            contract.getList(put + "'x-required-roles'"));
        assertEquals("true|#/components/schemas/FleetDocumentCorrectRequest",
            contract.getString(put + "requestBody.required") + "|"
                + contract.getString(put + "requestBody.content.'application/json'.schema.$ref"));
        assertEquals(Set.of("200", "400", "401", "403", "404", "409"), contract.getMap(put + "responses").keySet());
        assertEquals("#/components/schemas/FleetUnitDocumentsResponse",
            contract.getString(put + "responses.'200'.content.'application/json'.schema.$ref"));
        assertThat(contract.getString(put + "responses.'200'.headers.'Cache-Control'.description"),
            containsString("no-store"));
        assertThat(contract.getString(put + "responses.'200'.headers.Vary.description"),
            containsString("Authorization"));
        assertEquals(List.of("BadRequest", "Unauthorized", "Forbidden", "NotFound", "Conflict"),
            List.of("400", "401", "403", "404", "409").stream()
                .map(status -> contract.getString(put + "responses.'" + status + "'.$ref")
                    .replace("#/components/responses/", "")).toList());
        String responses = "components.responses.";
        String examples = ".content.'application/problem+json'.examples.";
        assertEquals("FLT-008|FLT-009",
            contract.getString(responses + "NotFound" + examples + "fleetDocumentNotFound.value.code") + "|"
                + contract.getString(responses + "Conflict" + examples + "fleetDocumentNotCurrent.value.code"));
        String request = "components.schemas.FleetDocumentCorrectRequest.";
        assertEquals("object", contract.getString(request + "type"));
        assertEquals(List.of("expiresOn"), contract.getList(request + "required"));
        assertEquals(Set.of("expiresOn"), contract.getMap(request + "properties").keySet());
        assertEquals("string|date", contract.getString(request + "properties.expiresOn.type") + "|"
            + contract.getString(request + "properties.expiresOn.format"));
    }

    @Test
    void publishedContract_aDocumentOfAUnitIsRequiredOrOptional_andItsEmptyFieldsAdmitNull() {
        JsonPath contract = publishedContract();
        String schemas = "components.schemas.";
        assertEquals(List.of("REQUIRED", "OPTIONAL"), contract.getList(schemas + "FleetDocumentRequirement.enum"));
        assertEquals(List.of("SOAT", "TECHNICAL_INSPECTION", "CIRCULATION_CARD", "TINTED_WINDOWS_PERMIT"),
            contract.getList(schemas + "FleetDocumentType.enum"));
        assertEquals(List.of("VALID", "EXPIRING", "EXPIRED", "UNREGISTERED", "OPTIONAL_UNREGISTERED",
            "NOT_APPLICABLE"), contract.getList(schemas + "FleetDocumentStatus.enum"));
        assertEquals(List.of("unit", "isActive", "asOf", "documents"),
            contract.getList(schemas + "FleetUnitDocumentsResponse.required"));
        assertEquals(List.of("type", "requirement", "status", "history"),
            contract.getList(schemas + "FleetUnitDocumentTypeStatus.required"));
        assertEquals(List.of("id", "expiresOn", "registeredBy", "registeredAt"),
            contract.getList(schemas + "FleetDocumentResponse.required"));
        assertEquals(List.of("object", "object", "object"),
            List.of("FleetUnitDocumentsResponse", "FleetUnitDocumentTypeStatus", "FleetDocumentResponse").stream()
                .map(schema -> contract.get(schemas + schema + ".type")).toList());
        String entry = schemas + "FleetUnitDocumentTypeStatus.properties.";
        String document = schemas + "FleetDocumentResponse.properties.";
        assertEquals(List.of(Map.of("$ref", "#/components/schemas/FleetDocumentResponse"), Map.of("type", "null")),
            contract.getList(entry + "current.anyOf"));
        assertEquals(List.of(Map.of("$ref", "#/components/schemas/UserRef"), Map.of("type", "null")),
            contract.getList(document + "correctedBy.anyOf"));
        assertEquals(List.of("integer", "null"), contract.getList(entry + "daysUntilExpiry.type"));
        assertThat(contract.get(entry + "daysUntilExpiry.format"), nullValue());
        assertEquals(List.of("string", "null"), contract.getList(document + "correctedAt.type"));
        assertEquals("date|date|#/components/schemas/UserRef|#/components/schemas/FleetUnitRef",
            contract.getString(document + "expiresOn.format") + "|"
                + contract.getString(schemas + "FleetUnitDocumentsResponse.properties.asOf.format") + "|"
                + contract.getString(document + "registeredBy.$ref") + "|"
                + contract.getString(schemas + "FleetUnitDocumentsResponse.properties.unit.$ref"));
        assertEquals("FleetDocumentType|FleetDocumentRequirement|FleetDocumentStatus|FleetDocumentResponse"
                + "|FleetUnitDocumentTypeStatus",
            String.join("|", List.of(entry + "type.$ref", entry + "requirement.$ref", entry + "status.$ref",
                    entry + "history.items.$ref",
                    schemas + "FleetUnitDocumentsResponse.properties.documents.items.$ref")
                .stream().map(path -> contract.getString(path).replace("#/components/schemas/", "")).toList()));
        assertEquals("string|string|string|string|string|string",
            String.join("|", List.of(schemas + "FleetDocumentType.type", schemas + "FleetDocumentRequirement.type",
                    schemas + "FleetDocumentStatus.type", document + "expiresOn.type", document + "registeredAt.type",
                    schemas + "FleetUnitDocumentsResponse.properties.asOf.type")
                .stream().map(path -> String.valueOf(contract.getString(path))).toList()));
        assertEquals("integer|int64|date-time|date-time|boolean|array|array",
            contract.getString(document + "id.type") + "|" + contract.getString(document + "id.format") + "|"
                + contract.getString(document + "registeredAt.format") + "|"
                + contract.getString(document + "correctedAt.format") + "|"
                + contract.getString(schemas + "FleetUnitDocumentsResponse.properties.isActive.type") + "|"
                + contract.getString(entry + "history.type") + "|"
                + contract.getString(schemas + "FleetUnitDocumentsResponse.properties.documents.type"));
    }

    @Test
    void publishedContract_declaresWhoCreatesAFleetUnit() {
        JsonPath contract = publishedContract();
        String post = "paths.'/fleet-units'.post.";
        assertEquals("createFleetUnit", contract.getString(post + "operationId"));
        assertEquals(List.of("admin", "general_manager", "operations_manager", "finance_manager"),
            contract.getList(post + "'x-required-roles'"));
    }

    @Test
    void publishedContract_declaresWhoUpdatesAFleetUnit() {
        JsonPath contract = publishedContract();
        String put = "paths.'/fleet-units/{kind}/{id}'.put.";
        assertEquals("updateFleetUnit", contract.getString(put + "operationId"));
        assertEquals(List.of("admin", "general_manager", "operations_manager", "finance_manager"),
            contract.getList(put + "'x-required-roles'"));
        assertEquals(List.of("plate"), contract.getList("components.schemas.FleetUnitUpdateRequest.required"));
    }

    /** El motivo no va en {@code required}: sin el, la baja responde con su codigo y no como cuerpo invalido. */
    @Test
    void publishedContract_declaresWhoDeactivatesAFleetUnit() {
        JsonPath contract = publishedContract();
        String post = "paths.'/fleet-units/{kind}/{id}/deactivate'.post.";
        assertEquals("deactivateFleetUnit", contract.getString(post + "operationId"));
        assertEquals(List.of("admin", "general_manager", "operations_manager", "finance_manager"),
            contract.getList(post + "'x-required-roles'"));
        assertEquals(true, contract.getBoolean(post + "requestBody.required"));
        assertThat(contract.get("components.schemas.FleetUnitDeactivateRequest.required"), nullValue());
        assertEquals(200, contract.getInt("components.schemas.FleetUnitDeactivateRequest.properties.reason.maxLength"));
        assertEquals("#/components/responses/BadRequest", contract.getString(post + "responses.'400'.$ref"));
        assertEquals("FLT-004", contract.getString("components.responses.BadRequest.content."
            + "'application/problem+json'.examples.fleetDeactivationReasonRequired.value.code"));
    }

    @Test
    void publishedContract_declaresWhoReactivatesAFleetUnit_withoutBody() {
        JsonPath contract = publishedContract();
        String path = "paths.'/fleet-units/{kind}/{id}/reactivate'.";
        String post = path + "post.";
        assertEquals("reactivateFleetUnit", contract.getString(post + "operationId"));
        assertEquals(List.of("admin", "general_manager", "operations_manager", "finance_manager"),
            contract.getList(post + "'x-required-roles'"));
        assertEquals(List.of("kind", "id"), contract.getList(path + "parameters.name"));
        assertEquals("path|true|#/components/schemas/FleetUnitKind|path|true|integer|int32",
            String.join("|", List.of("[0].in", "[0].required", "[0].schema.$ref", "[1].in", "[1].required",
                    "[1].schema.type", "[1].schema.format").stream()
                .map(field -> contract.getString(path + "parameters" + field)).toList()));
        assertThat(contract.get(post + "requestBody"), nullValue());
        assertEquals(Set.of("200", "401", "403", "404", "409"), contract.getMap(post + "responses").keySet());
        assertEquals("#/components/schemas/FleetUnitDetailResponse",
            contract.getString(post + "responses.'200'.content.'application/json'.schema.$ref"));
        assertThat(contract.getString(post + "responses.'200'.headers.'Cache-Control'.description"),
            containsString("no-store"));
        assertThat(contract.getString(post + "responses.'200'.headers.Vary.description"),
            containsString("Authorization"));
        assertEquals(List.of("#/components/responses/Unauthorized", "#/components/responses/Forbidden",
                "#/components/responses/NotFound", "#/components/responses/Conflict"),
            List.of("401", "403", "404", "409").stream()
                .map(status -> contract.getString(post + "responses.'" + status + "'.$ref")).toList());
    }

    /**
     * Desactivar una cuenta: quién la desactiva, sus respuestas de error con los ejemplos de los tres
     * códigos que estrena, las cabeceras de caché y que responde con el detalle de la cuenta.
     */
    @Test
    void publishedContract_declaresWhoDeactivatesAnAccountAndWhatItAnswers() {
        JsonPath contract = publishedContract();
        String path = "paths.'/users/{id}/deactivate'.";
        String post = path + "post.";
        assertEquals("deactivateUserAccount", contract.getString(post + "operationId"));
        assertEquals(List.of("admin", "general_manager", "operations_manager", "finance_manager"),
            contract.getList(post + "'x-required-roles'"));
        assertEquals(List.of("id"), contract.getList(path + "parameters.name"));
        assertEquals("path|true|integer", contract.getString(path + "parameters[0].in") + "|"
            + contract.getString(path + "parameters[0].required") + "|"
            + contract.getString(path + "parameters[0].schema.type"));
        assertThat(contract.get(post + "requestBody"), nullValue());
        assertEquals(Set.of("200", "401", "403", "404", "409"), contract.getMap(post + "responses").keySet());
        assertEquals("#/components/responses/Unauthorized", contract.getString(post + "responses.'401'.$ref"));
        assertEquals("#/components/responses/Forbidden", contract.getString(post + "responses.'403'.$ref"));
        assertEquals("#/components/responses/NotFound", contract.getString(post + "responses.'404'.$ref"));
        assertEquals("#/components/responses/Conflict", contract.getString(post + "responses.'409'.$ref"));
        String examples = "'application/problem+json'.examples.";
        assertEquals("USR-007", contract.getString("components.responses.Forbidden.content." + examples
            + "userAccountSelf.value.code"));
        assertEquals("USR-008", contract.getString("components.responses.Forbidden.content." + examples
            + "userAccountOutOfRank.value.code"));
        assertEquals("USR-009", contract.getString("components.responses.Conflict.content." + examples
            + "userAccountLocked.value.code"));
        String headers = post + "responses.'200'.headers.";
        assertThat(contract.getString(headers + "'Cache-Control'.description"), containsString("no-store"));
        assertThat(contract.getString(headers + "Vary.description"), containsString("Authorization"));
        assertThat(contract.get(headers + "Pragma"), nullValue());
        assertThat(contract.getString(post + "responses.'200'.content.'application/json'.schema.$ref"),
            endsWith("/UserAccountDetailResponse"));
    }

    /**
     * Reactivar una cuenta: quién la reactiva, sus respuestas de error con los ejemplos de los dos
     * códigos que estrena, las cabeceras de caché y que responde con el detalle de la cuenta.
     */
    @Test
    void publishedContract_declaresWhoReactivatesAnAccountAndWhatItAnswers() {
        JsonPath contract = publishedContract();
        String path = "paths.'/users/{id}/reactivate'.";
        String post = path + "post.";
        assertEquals("reactivateUserAccount", contract.getString(post + "operationId"));
        assertEquals(List.of("admin", "general_manager", "operations_manager", "finance_manager"),
            contract.getList(post + "'x-required-roles'"));
        assertEquals(List.of("id"), contract.getList(path + "parameters.name"));
        assertEquals("path|true|integer", contract.getString(path + "parameters[0].in") + "|"
            + contract.getString(path + "parameters[0].required") + "|"
            + contract.getString(path + "parameters[0].schema.type"));
        assertThat(contract.get(post + "requestBody"), nullValue());
        assertEquals(Set.of("200", "400", "401", "403", "404", "409"), contract.getMap(post + "responses").keySet());
        assertEquals("#/components/responses/BadRequest", contract.getString(post + "responses.'400'.$ref"));
        assertEquals("#/components/responses/Unauthorized", contract.getString(post + "responses.'401'.$ref"));
        assertEquals("#/components/responses/Forbidden", contract.getString(post + "responses.'403'.$ref"));
        assertEquals("#/components/responses/NotFound", contract.getString(post + "responses.'404'.$ref"));
        assertEquals("#/components/responses/Conflict", contract.getString(post + "responses.'409'.$ref"));
        String examples = "'application/problem+json'.examples.";
        assertEquals("USR-005|409", contract.getString("components.responses.Conflict.content." + examples
            + "workerInactiveForAccount.value.code") + "|" + contract.getString(
            "components.responses.Conflict.content." + examples + "workerInactiveForAccount.value.status"));
        assertEquals("USR-006|400", contract.getString("components.responses.BadRequest.content." + examples
            + "roleCannotLoginForAccount.value.code") + "|" + contract.getString(
            "components.responses.BadRequest.content." + examples + "roleCannotLoginForAccount.value.status"));
        String headers = post + "responses.'200'.headers.";
        assertThat(contract.getString(headers + "'Cache-Control'.description"), containsString("no-store"));
        assertThat(contract.getString(headers + "Vary.description"), containsString("Authorization"));
        assertThat(contract.get(headers + "Pragma"), nullValue());
        assertThat(contract.getString(post + "responses.'200'.content.'application/json'.schema.$ref"),
            endsWith("/UserAccountDetailResponse"));
    }

    /** El alta: quien la pide, su cuerpo, sus respuestas y el ejemplo de cada codigo propio. */
    @Test
    void publishedContract_declaresWhoCreatesAnAccountAndWhatItAnswers() {
        JsonPath contract = publishedContract();
        String post = "paths.'/users'.post.";
        assertEquals("createUserAccount", contract.getString(post + "operationId"));
        assertEquals(List.of("admin", "general_manager", "operations_manager", "finance_manager"),
            contract.getList(post + "'x-required-roles'"));
        assertEquals(true, contract.getBoolean(post + "requestBody.required"));
        assertThat(contract.getString(post + "requestBody.content.'application/json'.schema.$ref"),
            endsWith("/UserAccountCreateRequest"));
        assertEquals(Set.of("201", "400", "401", "403", "409"), contract.getMap(post + "responses").keySet());
        assertEquals("#/components/responses/BadRequest", contract.getString(post + "responses.'400'.$ref"));
        assertEquals("#/components/responses/Unauthorized", contract.getString(post + "responses.'401'.$ref"));
        assertEquals("#/components/responses/Forbidden", contract.getString(post + "responses.'403'.$ref"));
        assertEquals("#/components/responses/Conflict", contract.getString(post + "responses.'409'.$ref"));
        String headers = post + "responses.'201'.headers.";
        assertThat(contract.getString(headers + "'Cache-Control'.description"), containsString("no-store"));
        assertThat(contract.getString(headers + "Vary.description"), containsString("Authorization"));
        assertThat(contract.get(headers + "Pragma"), nullValue());
        assertThat(contract.getString(post + "responses.'201'.content.'application/json'.schema.$ref"),
            endsWith("/UserAccountTemporaryPasswordResponse"));

        String request = "components.schemas.UserAccountCreateRequest.";
        assertEquals(List.of("workerId"), contract.getList(request + "required"));
        assertEquals(Set.of("workerId"), contract.getMap(request + "properties").keySet());
        assertEquals("integer|int32", contract.getString(request + "properties.workerId.type") + "|"
            + contract.getString(request + "properties.workerId.format"));

        String examples = "components.responses.%s.content.'application/problem+json'.examples.%s.value.code";
        assertEquals("USR-004", contract.getString(examples.formatted("BadRequest", "workerNotFoundForAccount")));
        assertEquals("USR-002", contract.getString(examples.formatted("Conflict", "usernameTaken")));
        assertEquals("USR-003", contract.getString(examples.formatted("Conflict", "workerHasAccount")));
    }

    @Test
    void publishedContract_declaresWhoResetsAPasswordAndWhatItAnswers() {
        JsonPath contract = publishedContract();
        String path = "paths.'/users/{id}/reset-password'.";
        String post = path + "post.";
        assertEquals("resetUserAccountPassword", contract.getString(post + "operationId"));
        assertEquals(List.of("admin", "general_manager", "operations_manager", "finance_manager"),
            contract.getList(post + "'x-required-roles'"));
        assertEquals(List.of("id"), contract.getList(path + "parameters.name"));
        assertEquals("path|true|integer", contract.getString(path + "parameters[0].in") + "|"
            + contract.getString(path + "parameters[0].required") + "|"
            + contract.getString(path + "parameters[0].schema.type"));
        assertThat(contract.get(post + "requestBody"), nullValue());
        assertEquals(Set.of("200", "401", "403", "404", "409"), contract.getMap(post + "responses").keySet());
        assertEquals("#/components/responses/Unauthorized", contract.getString(post + "responses.'401'.$ref"));
        assertEquals("#/components/responses/Forbidden", contract.getString(post + "responses.'403'.$ref"));
        assertEquals("#/components/responses/NotFound", contract.getString(post + "responses.'404'.$ref"));
        assertEquals("#/components/responses/Conflict", contract.getString(post + "responses.'409'.$ref"));
        String headers = post + "responses.'200'.headers.";
        assertThat(contract.getString(headers + "'Cache-Control'.description"), containsString("no-store"));
        assertThat(contract.getString(headers + "Vary.description"), containsString("Authorization"));
        assertThat(contract.get(headers + "Pragma"), nullValue());
        assertThat(contract.getString(post + "responses.'200'.content.'application/json'.schema.$ref"),
            endsWith("/UserAccountTemporaryPasswordResponse"));

        String response = "components.schemas.UserAccountTemporaryPasswordResponse.";
        assertEquals(List.of("account", "temporaryPassword"), contract.getList(response + "required"));
        assertEquals(Set.of("account", "temporaryPassword"), contract.getMap(response + "properties").keySet());
        assertThat(contract.getString(response + "properties.account.$ref"), endsWith("/UserAccountDetailResponse"));
        String temporary = response + "properties.temporaryPassword.";
        assertEquals("string|password|12|12|^[A-HJ-NP-Za-hjkmnp-z2-9]{12}$", contract.getString(temporary + "type")
            + "|" + contract.getString(temporary + "format") + "|" + contract.getString(temporary + "minLength")
            + "|" + contract.getString(temporary + "maxLength") + "|" + contract.getString(temporary + "pattern"));
    }

    /**
     * El id del trabajador va solo en el usuario de la sesión. El cliente generado sale de este
     * documento: si {@code /auth/me} o el ingreso apuntaran a UserResponse, la pantalla no tendría
     * el campo; si UserResponse lo declarara, cada autor de cotizaciones y almacén lo prometería.
     */
    @Test
    void publishedContract_putsTheWorkerIdOnlyInTheSessionUser() {
        JsonPath contract = publishedContract();
        for (String path : List.of("/auth/login", "/auth/refresh")) {
            assertEquals("#/components/schemas/LoginResponse", contract.getString(
                "paths.'" + path + "'.post.responses.'200'.content.'application/json'.schema.$ref"), path);
        }
        assertEquals("#/components/schemas/SessionUser",
            contract.getString("components.schemas.LoginResponse.properties.user.$ref"));
        assertEquals("#/components/schemas/SessionUser", contract.getString(
            "paths.'/auth/me'.get.responses.'200'.content.'application/json'.schema.$ref"));

        String sessionUser = "components.schemas.SessionUser.allOf";
        assertEquals("#/components/schemas/UserResponse", contract.getString(sessionUser + "[0].$ref"));
        assertEquals(List.of("role", "workerId"), contract.getList(sessionUser + "[1].required"));
        assertEquals("integer", contract.getString(sessionUser + "[1].properties.workerId.type"));
        assertEquals("int32", contract.getString(sessionUser + "[1].properties.workerId.format"));
        assertEquals(2, refsTo(contract.get("$"), "#/components/schemas/SessionUser"),
            "solo el usuario del ingreso y /auth/me apuntan a SessionUser; un autor no lo trae");

        for (String schema : List.of("UserResponse", "UserRef")) {
            assertFalse(contract.getMap("components.schemas." + schema).toString().contains("workerId"),
                schema + " no puede declarar workerId: es también el autor embebido");
        }
    }

    /**
     * El autor puede quedar con un cargo que no inicia sesión si después lo cambiaron; la sesión no,
     * y la pantalla elige adónde entrar con los siete valores de la sesión.
     */
    @Test
    void publishedContract_givesTheAuthorAnyRole_andTheSessionOnlyOneThatLogsIn() {
        JsonPath contract = publishedContract();
        String authorRole = "components.schemas.UserResponse.allOf[1].properties.role.";
        assertEquals("string", contract.getString(authorRole + "type"));
        assertThat(contract.get(authorRole + "$ref"), nullValue());
        assertThat(contract.get(authorRole + "enum"), nullValue());
        assertEquals("#/components/schemas/UserRole",
            contract.getString("components.schemas.SessionUser.allOf[1].properties.role.$ref"));
        assertEquals(List.of("admin", "sales", "dispatcher", "general_manager", "operations_manager",
            "finance_manager", "warehouse_keeper"), contract.getList("components.schemas.UserRole.enum"));
    }

    /** Un cliente viejo puede tener el código traducido: no vuelve a aparecer para otro caso. */
    @Test
    void publishedContract_noLongerNamesTheRetiredCodeOfTheRoleWithoutLogin() {
        assertFalse(publishedContract().prettify().contains("WRK-011"));
    }

    /**
     * Las tres contraseñas declaran el límite de BCrypt, en bytes: el cliente del frontend sale de
     * este documento, y con el máximo de antes (100) quien lo siguiera mandaba claves que dan 400.
     */
    @Test
    void publishedContract_limitsEveryPasswordTo72Bytes() {
        JsonPath contract = publishedContract();
        for (String field : List.of("LoginRequest.properties.password",
                                    "ChangePasswordRequest.properties.currentPassword",
                                    "ChangePasswordRequest.properties.newPassword")) {
            String schema = "components.schemas." + field;
            assertEquals(8, contract.getInt(schema + ".minLength"), field);
            assertEquals(72, contract.getInt(schema + ".maxLength"), field);
            assertTrue(contract.getString(schema + ".description").contains("72 bytes en UTF-8"), field);
        }
    }

    /**
     * La ficha manda siempre las dos partes y el nombre, el materno nulo si no hay: el contrato los
     * exige, y así el cliente generado no los tipa opcionales ni le quita el nulo al materno.
     */
    @Test
    void publishedContract_requiresTheSurnamesAndTheFullNameOfTheWorkerDetail() {
        JsonPath contract = publishedContract();
        String schema = "components.schemas.WorkerDetailResponse.";
        List<String> required = contract.getList(schema + "required");
        for (String field : List.of("paternalLastName", "maternalLastName", "fullName")) {
            assertTrue(required.contains(field), field + " no está en required");
        }
        assertEquals("string", contract.get(schema + "properties.paternalLastName.type"));
        assertEquals(List.of("string", "null"), contract.get(schema + "properties.maternalLastName.type"));
        assertEquals("string", contract.get(schema + "properties.fullName.type"));
    }

    /** Con la clave en required, el cliente no la tipa opcional: sin cuenta es un nulo, no una ausencia. */
    @Test
    void publishedContract_requiresTheAccountOfTheWorkerDetail_nullWithoutOne() {
        JsonPath contract = publishedContract();
        String schema = "components.schemas.WorkerDetailResponse.";
        assertTrue(contract.getList(schema + "required").contains("account"), "account no está en required");
        assertThat(contract.getString(schema + "properties.account.anyOf[0].$ref"), endsWith("/WorkerAccountRef"));
        assertEquals("null", contract.getString(schema + "properties.account.anyOf[1].type"));
        String account = "components.schemas.WorkerAccountRef.";
        List<String> keys = List.of("id", "username", "isActive");
        assertEquals(Set.copyOf(keys), contract.getMap(account + "properties").keySet());
        assertEquals(keys, contract.getList(account + "required"));
        assertEquals("integer|int32", contract.getString(account + "properties.id.type") + "|"
            + contract.getString(account + "properties.id.format"));
        assertEquals("string", contract.getString(account + "properties.username.type"));
        assertEquals(50, contract.getInt(account + "properties.username.maxLength"));
        assertEquals("boolean", contract.getString(account + "properties.isActive.type"));
    }

    /**
     * La edición hereda el alta: un allOf de WorkerRequest y un objeto con solo {@code reason},
     * texto o nulo hasta 500, sin otra regla. Sin copia no hay dos definiciones que se separen, y un
     * campo nuevo del alta entra en la edición del contrato.
     */
    @Test
    void publishedContract_editsAWorkerWithTheCreationFieldsPlusTheReason() {
        JsonPath contract = publishedContract();
        String edit = "components.schemas.WorkerUpdateRequest";
        assertEquals(Set.of("description", "allOf"), contract.getMap(edit).keySet(),
            "la edición no declara propiedades ni required propios: los hereda del alta");
        assertEquals(2, contract.getList(edit + ".allOf").size());
        assertEquals(Map.of("$ref", "#/components/schemas/WorkerRequest"), contract.getMap(edit + ".allOf[0]"));
        assertEquals(Set.of("type", "properties"), contract.getMap(edit + ".allOf[1]").keySet());
        assertEquals("object", contract.getString(edit + ".allOf[1].type"));
        assertEquals(Set.of("reason"), contract.getMap(edit + ".allOf[1].properties").keySet());
        Map<String, Object> reason = contract.getMap(edit + ".allOf[1].properties.reason");
        assertEquals(Set.of("type", "maxLength", "example"), reason.keySet(),
            "reason es texto o nulo hasta 500, sin otra regla: su mínimo es condicional y lo mide el servidor");
        assertEquals(List.of("string", "null"), reason.get("type"));
        assertEquals(500, reason.get("maxLength"));
    }

    /**
     * El alta publica los dos apellidos con la regla del nombre (el materno, además, vacío), el
     * paterno obligatorio, y ya no el apellido de antes, ni en el cuerpo ni en la ficha. El cliente
     * generado sale de estas definiciones.
     */
    @Test
    void publishedContract_takesBothSurnamesInTheCreation() {
        JsonPath contract = publishedContract();
        String properties = "components.schemas.WorkerRequest.properties.";
        assertEquals(Set.of("type", "minLength", "maxLength", "pattern", "example"),
            contract.getMap(properties + "paternalLastName").keySet());
        assertEquals(Set.of("type", "maxLength", "pattern", "example"),
            contract.getMap(properties + "maternalLastName").keySet(), "el materno entra vacío: sin minLength");
        String namePattern = contract.getString(properties + "firstName.pattern");
        assertEquals(namePattern, contract.getString(properties + "paternalLastName.pattern"));
        assertEquals("^ *$|" + namePattern, contract.getString(properties + "maternalLastName.pattern"));
        assertEquals("string", contract.get(properties + "paternalLastName.type"));
        assertEquals(List.of("string", "null"), contract.get(properties + "maternalLastName.type"));
        assertEquals(1, contract.getInt(properties + "paternalLastName.minLength"));
        assertEquals(100, contract.getInt(properties + "paternalLastName.maxLength"));
        assertEquals(100, contract.getInt(properties + "maternalLastName.maxLength"));
        List<String> required = contract.getList("components.schemas.WorkerRequest.required");
        assertTrue(required.contains("paternalLastName"), "el paterno es obligatorio");
        assertFalse(required.contains("maternalLastName"), "el materno no puede ser obligatorio");
        assertFalse(required.contains("lastName"), "el apellido de antes no es obligatorio en el alta");
        assertFalse(contract.getList("components.schemas.WorkerDetailResponse.required").contains("lastName"),
            "ni lo exige la ficha");
        assertFalse(contract.getMap("components.schemas.WorkerRequest.properties").containsKey("lastName"),
            "el apellido de antes ya no es parte del cuerpo");
        assertFalse(contract.getMap("components.schemas.WorkerDetailResponse.properties").containsKey("lastName"),
            "ni de la ficha");
    }

    /** Cuántas veces aparece una referencia en todo el documento. */
    private static long refsTo(Object node, String ref) {
        if (node instanceof Map<?, ?> map) {
            return map.values().stream().mapToLong(value -> refsTo(value, ref)).sum();
        }
        if (node instanceof List<?> list) {
            return list.stream().mapToLong(value -> refsTo(value, ref)).sum();
        }
        return ref.equals(node) ? 1 : 0;
    }

    /** El detalle publica el ETag: es lo que la edición y las transiciones van a exigir. */
    @Test
    void publishedContract_declaresTheEtagOfTheDetail() {
        given()
            // el documento se sirve en la RAIZ, fuera del prefijo de la API y de su filtro de auth
            .basePath("/")
        .when()
            .get("/openapi?format=json")
        .then()
            .statusCode(200)
            .body("paths.'/services/{id}'.get.responses.'200'.headers.ETag", notNullValue());
    }
}
