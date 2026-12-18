# Scaramutti TMS

Sistema de gestión para Transportes Scaramutti S.A.C. Cubre la operación de servicios de transporte, la emisión de cotizaciones comerciales, el control de almacén (entradas, retiros, stock y reportes) y la administración del maestro de clientes, del padrón de trabajadores, de las cuentas con las que cada uno entra al sistema y de la flota (tractos, carretas y vehículos escolta).

## Stack

- **Base de datos:** PostgreSQL 16 (schema gestionado con Flyway)
- **Backend:** Quarkus 3.33 (compila con `release 17`, corre y se prueba en JDK 21; Maven 3.9)
- **Frontend:** React 19 + Vite + TypeScript
- **Contrato API:** OpenAPI 3.1

## Estructura del repositorio

```
scaramutti-tms-v2/
├── api/                ← Contrato OpenAPI de diseño (todos los módulos)
├── backend/            ← Servicio Quarkus
│   └── src/main/resources/
│       ├── META-INF/openapi.yaml  ← Spec runtime (endpoints implementados)
│       └── db/migration/          ← Cadena Flyway (fuente de verdad del schema)
├── frontend/           ← App React + Vite (en producción la sirve su propio nginx)
├── db/                 ← Históricos pre-Flyway + seed de datos de empresa
├── deploy/staging/     ← Compose y nginx del ambiente de staging
├── gateway/            ← Nginx de la topología anterior, retirado de producción
├── .github/workflows/  ← CI (backend, frontend, escáner de secretos) y deploys
├── .githooks/          ← Hook del mensaje de commit (se activa por clon, ver más abajo)
├── .tool-versions      ← Toolchain pineado del proyecto
├── docker-compose.yml  ← BD local para desarrollo
└── README.md
```

Módulos del backend (vertical por dominio): `auth`, `clients`, `quotations`, `operations` (operaciones), `catalogs`, `cargotypes`, `settings`, `warehouse` (almacén), `workers` (trabajadores), `users` (cuentas del sistema), `fleet` (flota), `sharedcatalogs` (catálogos compartidos read-only) y `shared` (infra transversal).

## Requisitos

- Docker (para la BD)
- JDK 21 y Maven 3.9. El backend compila con `release 17`, pero el build y los tests corren en 21, igual que el CI y la imagen de producción. Maven 3.9 no es "recomendado": con la 3.8 el proyecto no compila.
- Node 22 y npm
- El `.tool-versions` de la raíz fija esas tres versiones. Lo leen [asdf](https://asdf-vm.com) y [mise](https://mise.jdx.dev), que las aplican al entrar a la carpeta; ninguno de los dos hace falta para trabajar en el proyecto, y sin ellos el archivo queda como la referencia de qué instalar a mano.

## Levantar el entorno local

### 1. Base de datos

```bash
docker compose up -d
```

Levanta PostgreSQL 16 vacío en `localhost:5432`. El schema NO se aplica a mano: lo crea Flyway al arrancar el backend (paso 2), ejecutando la cadena de `backend/src/main/resources/db/migration/` (`V001` = baseline con los schemas `public` y `cotizaciones`; `V002+` agrega `almacen`, `V007+` agrega `operaciones`, `V010` amplía `public` para el padrón de trabajadores, `V011` completa sus datos, `V012` hace que el rol de cada cuenta siga el cargo de su trabajador, `V013` borra las columnas que repetían el cargo, `V014` borra las tablas de viajes de la v1, `V015` da al apellido paterno y al materno una columna propia a cada uno, `V016` da a cada cuenta la versión de sus sesiones, `V017` registra quién creó y quién cambió cada cuenta y suma el rastro de sus cambios, `V018` exige el nombre de usuario en minúsculas, `V019` borra la columna que guardaba el apellido entero, `V020` prepara las tablas de tractos, carretas y vehículos escolta para su mantenimiento, con quién cargó y quién cambió cada unidad, la baja con su motivo, la forma de la placa, su unicidad entre las tres tablas y el rastro de sus cambios, y `V021` guarda la familia de cada carreta en una lista cerrada). Reglas de la cadena en el `README.md` de esa carpeta.

Credenciales locales (definidas en `docker-compose.yml`):
- DB: `scaramutti_tms_dev`
- User: `scaramutti_user`
- Password: `dev_local_only`

### 2. Backend

```bash
cd backend
mvn quarkus:dev
```

Levanta Quarkus en modo desarrollo (hot reload) en `http://localhost:8080`. Al arrancar, Flyway aplica las migraciones pendientes y el `DevDataSeeder` siembra los fixtures de desarrollo (roles, usuarios, monedas, catálogos); el seeder solo corre en dev/test, nunca en prod.

Los defaults de `application.properties` apuntan a la BD local — `mvn quarkus:dev` funciona sin configuración extra. Para overridear (otra BD, claves JWT custom, etc.), copiar `backend/.env.example` a `backend/.env` y completar; Quarkus lee `.env` del root del módulo automáticamente.

Opcional: `psql -f db/seed_system_settings.sql` siembra los datos de la empresa emisora que usa el PDF de cotización (sin ellos el PDF degrada a vacío, no falla).

Endpoints útiles para verificar:
- `http://localhost:8080/api/v1/q/health` — estado del servicio + conexión a BD
- `http://localhost:8080/swagger` — Swagger UI
- `http://localhost:8080/openapi` — spec OpenAPI runtime (módulos implementados)

Usuarios seed disponibles en perfil `dev` (creados por `DevDataSeeder`):

| Username | Password | Rol | Estado |
|---|---|---|---|
| `admin` | `Admin1234` | `admin` | activo |
| `general_manager` | `General1234` | `general_manager` | activo |
| `operations_manager` | `Operations1234` | `operations_manager` | activo |
| `finance_manager` | `Finance1234` | `finance_manager` | activo |
| `dispatcher` | `Dispatcher1234` | `dispatcher` | activo |
| `sales` | `Sales1234` | `sales` | activo |
| `warehouse_keeper` | `Warehouse1234` | `warehouse_keeper` | activo |
| `inactivo` | `Inactivo1234` | `sales` | inactivo (para probar AUTH-002) |

Para probar autenticación: `POST /api/v1/auth/login` con `{ "username": "admin", "password": "Admin1234" }`. Usar el `token` devuelto como `Authorization: Bearer <token>` en endpoints protegidos.

### 3. Frontend

Antes de arrancar la primera vez, copiar el template de variables:

```bash
cp frontend/.env.example frontend/.env.local
```

Completar `VITE_API_BASE_URL` (por ejemplo `http://localhost:8080/api/v1` si el backend corre local).

```bash
cd frontend
npm ci        # instala exactamente el lockfile
npm run dev
```

Levanta Vite en `http://localhost:5173`. La aplicación se sirve desde la raíz del dominio: `/` lleva al login o a la pantalla principal del rol, y los módulos viven en `/operaciones`, `/almacen`, `/cotizaciones`, `/clientes`, `/trabajadores`, `/usuarios` y `/flota`, en el orden del menú.

## Comandos útiles

| Comando | Descripción |
|---|---|
| `docker compose down` | Detener BD (preserva la data en el volumen) |
| `docker compose down -v` | Detener BD y borrar la data (reset total) |
| `cd backend && mvn test` | Correr tests del backend (suite hermética, es la misma del CI) |
| `cd frontend && npm test` | Correr tests del frontend |
| `cd frontend && npm run build` | Build de producción del frontend |
| `cd frontend && npm run lint` | Linter del frontend |

## Integración continua

Tres workflows corren en cada PR y en cada push a `develop`:

| Workflow | Job | Qué hace |
|---|---|---|
| `.github/workflows/backend.yml` | `test` | Suite completa del backend sobre una BD virgen: las migraciones Flyway y los tests tienen que pasar sin depender de datos preexistentes |
| `.github/workflows/frontend.yml` | `checks` | Lint, tests y build de producción del frontend. Un job aparte, `api-drift`, regenera el cliente TypeScript de la API y falla si difiere del commiteado |
| `.github/workflows/gitleaks.yml` | `gitleaks` | Escáner de secretos |

Los tres jobs (`test`, `checks` y `gitleaks`) son checks requeridos para mergear en `develop` y en `main`. Los de backend y frontend se saltan cuando el PR no toca su carpeta ni su propio workflow, y un job saltado cuenta como éxito. El del frontend corre también si cambia la spec runtime del backend, de la que sale el cliente generado, o una de las dos configuraciones de nginx que viven fuera de `frontend/` (`deploy/staging/nginx-staging.conf` y `.github/workflows/deploy-frontend.yml`, que trae la de producción): cualquier cambio de esos dos archivos lo dispara.

Dependabot propone actualizaciones semanales de Maven, npm y las acciones de GitHub.

El repositorio trae un hook que valida el mensaje de commit, pero Git no activa los hooks de un clon por su cuenta: hay que apuntarlo una vez por copia.

```bash
git config core.hooksPath .githooks
```

## Convenciones del proyecto

- **Ramas:** `main` (producción), `develop` (integración) y ramas de trabajo nombradas por el tipo de cambio (`feat/`, `fix/`, `chore/`, `docs/`)
- **Mensajes de commit:** Conventional Commits (`feat:`, `fix:`, `chore:`, etc.); header en inglés
- **Migraciones:** Flyway, numeración única secuencial con prefijo de módulo (`V00X__almacen_*`); una migración aplicada nunca se edita
- **Contrato:** `api/openapi.yaml` es el contrato de diseño; la spec runtime (`META-INF/openapi.yaml`) refleja lo implementado y es la que sirve Swagger
- **Modularización:** vertical por dominio. Ver `backend/src/main/java/com/scaramutti/tms/`
- **Schemas BD:** `public` (compartido), `cotizaciones` (módulo comercial), `almacen` (módulo de almacén) y `operaciones` (viajes y despacho)
- **Content-Security-Policy:** el nginx que sirve la SPA la manda con el documento. La misma línea vive en `frontend/nginx.conf`, en `deploy/staging/nginx-staging.conf` y en la plantilla de `.github/workflows/deploy-frontend.yml`, y nombra la huella del script en línea de `frontend/index.html`: si ese script cambia, los tests del frontend fallan hasta actualizar la huella en las tres. El servidor de desarrollo de Vite no manda la cabecera.
