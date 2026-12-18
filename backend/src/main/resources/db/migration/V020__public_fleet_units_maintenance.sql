-- V020__public_fleet_units_maintenance.sql
-- Lo que el mantenimiento de la flota necesita en tractors, trailers y
-- escort_vehicles: autoria, motivo de la baja, una descripcion libre, la marca de
-- las carretas, la forma de la placa, su unicidad entre las tres tablas y el
-- rastro por campo. Aditiva: ninguna fila ya cargada cambia de placa ni de dato.

-- Las tres tablas en exclusivo y users en el modo que piden las claves foraneas
-- nuevas, sin hacer cola: una migracion que espera frena toda lectura de la tabla.
-- Si un intento no toma todas, suelta las que tomo.
DO $$
BEGIN
    FOR attempt IN 1..600 LOOP
        BEGIN
            LOCK TABLE public.tractors, public.trailers, public.escort_vehicles
                IN ACCESS EXCLUSIVE MODE NOWAIT;
            LOCK TABLE public.users IN SHARE ROW EXCLUSIVE MODE NOWAIT;
            RETURN;
        EXCEPTION WHEN lock_not_available THEN
            PERFORM pg_sleep(0.05);
        END;
    END LOOP;
    RAISE EXCEPTION 'no se pudieron tomar las tablas de flota en 30 s';
END $$;

-- El catalogo de disponibilidad: status_id es obligatoria, y sin estas filas no
-- se puede cargar una unidad. Donde el nombre ya esta, en cualquier caja, no inserta.
INSERT INTO public.resource_statuses (name, is_active)
SELECT wanted.name, TRUE
  FROM (VALUES ('available'), ('maintenance'), ('not_available')) AS wanted(name)
 WHERE NOT EXISTS (SELECT 1 FROM public.resource_statuses rs WHERE lower(rs.name) = wanted.name);

-- updated_at nace con el valor de created_at y recien despues pasa a obligatoria;
-- escort_vehicles ya la tiene. La autoria de lo ya cargado queda nula.
ALTER TABLE public.tractors
    ADD COLUMN detail              VARCHAR(100),
    ADD COLUMN updated_at          TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP,
    ADD COLUMN created_by          INTEGER REFERENCES public.users(id),
    ADD COLUMN updated_by          INTEGER REFERENCES public.users(id),
    ADD COLUMN deactivation_reason VARCHAR(200),
    ADD COLUMN deactivated_at      TIMESTAMPTZ,
    ADD COLUMN deactivated_by      INTEGER REFERENCES public.users(id);

ALTER TABLE public.trailers
    ADD COLUMN brand               VARCHAR(50),
    ADD COLUMN detail              VARCHAR(100),
    ADD COLUMN updated_at          TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP,
    ADD COLUMN created_by          INTEGER REFERENCES public.users(id),
    ADD COLUMN updated_by          INTEGER REFERENCES public.users(id),
    ADD COLUMN deactivation_reason VARCHAR(200),
    ADD COLUMN deactivated_at      TIMESTAMPTZ,
    ADD COLUMN deactivated_by      INTEGER REFERENCES public.users(id);

ALTER TABLE public.escort_vehicles
    ADD COLUMN detail              VARCHAR(100),
    ADD COLUMN created_by          INTEGER REFERENCES public.users(id),
    ADD COLUMN updated_by          INTEGER REFERENCES public.users(id),
    ADD COLUMN deactivation_reason VARCHAR(200),
    ADD COLUMN deactivated_at      TIMESTAMPTZ,
    ADD COLUMN deactivated_by      INTEGER REFERENCES public.users(id);

UPDATE public.tractors SET updated_at = created_at;
UPDATE public.trailers SET updated_at = created_at;

ALTER TABLE public.tractors ALTER COLUMN updated_at SET NOT NULL;
ALTER TABLE public.trailers ALTER COLUMN updated_at SET NOT NULL;

-- El rastro, una fila por dato cambiado. La unidad va en una de tres columnas
-- porque cada tabla numera por su cuenta: asi se conserva la clave foranea.
CREATE TABLE public.fleet_unit_audit_logs (
    id                BIGSERIAL PRIMARY KEY,
    tractor_id        INTEGER REFERENCES public.tractors(id),
    trailer_id        INTEGER REFERENCES public.trailers(id),
    escort_vehicle_id INTEGER REFERENCES public.escort_vehicles(id),
    change_type       VARCHAR(30) NOT NULL,
    field_name        VARCHAR(50),
    field_label       VARCHAR(100),
    old_value         TEXT,
    new_value         TEXT,
    reason            TEXT,
    changed_by        INTEGER NOT NULL REFERENCES public.users(id),
    logged_at         TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_fleet_unit_audit_one_unit
        CHECK (num_nonnulls(tractor_id, trailer_id, escort_vehicle_id) = 1),
    CONSTRAINT chk_fleet_unit_audit_change CHECK (change_type IN
        ('CREATED','FIELD_EDIT','PLATE_CHANGED','DEACTIVATED','REACTIVATED'))
);
CREATE INDEX idx_fleet_unit_audit_tractor ON public.fleet_unit_audit_logs(tractor_id)
    WHERE tractor_id IS NOT NULL;
CREATE INDEX idx_fleet_unit_audit_trailer ON public.fleet_unit_audit_logs(trailer_id)
    WHERE trailer_id IS NOT NULL;
CREATE INDEX idx_fleet_unit_audit_escort ON public.fleet_unit_audit_logs(escort_vehicle_id)
    WHERE escort_vehicle_id IS NOT NULL;

-- La forma de la placa es una sola, tambien para el codigo de una unidad que
-- todavia no tiene placa oficial. La descripcion no puede ser vacia ni de solo
-- espacios.
-- Si una fila ya cargada no cumple, la migracion aborta.
ALTER TABLE public.tractors
    ADD CONSTRAINT chk_tractors_plate_format CHECK (plate ~ '^[A-Z0-9]{6}$'),
    ADD CONSTRAINT chk_tractors_detail CHECK (detail IS NULL OR btrim(detail) <> ''),
    ADD CONSTRAINT chk_tractors_deactivation CHECK (
        NOT is_active OR (deactivation_reason IS NULL AND deactivated_at IS NULL AND deactivated_by IS NULL)),
    ADD CONSTRAINT chk_tractors_year CHECK (year IS NULL OR year BETWEEN 1950 AND 2100);

ALTER TABLE public.trailers
    ADD CONSTRAINT chk_trailers_plate_format CHECK (plate ~ '^[A-Z0-9]{6}$'),
    ADD CONSTRAINT chk_trailers_detail CHECK (detail IS NULL OR btrim(detail) <> ''),
    ADD CONSTRAINT chk_trailers_deactivation CHECK (
        NOT is_active OR (deactivation_reason IS NULL AND deactivated_at IS NULL AND deactivated_by IS NULL));

ALTER TABLE public.escort_vehicles
    ADD CONSTRAINT chk_escort_vehicles_plate_format CHECK (plate ~ '^[A-Z0-9]{6}$'),
    ADD CONSTRAINT chk_escort_vehicles_detail CHECK (detail IS NULL OR btrim(detail) <> ''),
    ADD CONSTRAINT chk_escort_vehicles_deactivation CHECK (
        NOT is_active OR (deactivation_reason IS NULL AND deactivated_at IS NULL AND deactivated_by IS NULL)),
    ADD CONSTRAINT chk_escort_vehicles_year CHECK (year IS NULL OR year BETWEEN 1950 AND 2100);

-- La placa no se repite entre las tres tablas; dentro de cada una ya lo impide
-- su unico. El bloqueo consultivo por placa serializa dos altas de la misma placa
-- en tablas distintas: la segunda espera a la primera y despues la ve. Sale como
-- violacion de unicidad con nombre, y el mensaje no lleva la placa.
-- La funcion va aca porque el disparador la necesita al crearse.
CREATE FUNCTION public.fleet_plate_unique() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    -- En otro nivel de aislamiento, quien espera no veria la fila que confirmo la primera.
    IF current_setting('transaction_isolation') <> 'read committed' THEN
        RAISE EXCEPTION 'la placa de una unidad de flota se escribe en READ COMMITTED'
            USING ERRCODE = 'feature_not_supported';
    END IF;
    PERFORM pg_advisory_xact_lock(hashtextextended('public.fleet_plate:' || NEW.plate, 0));
    IF (TG_TABLE_NAME <> 'tractors'
            AND EXISTS (SELECT 1 FROM public.tractors WHERE plate = NEW.plate))
       OR (TG_TABLE_NAME <> 'trailers'
            AND EXISTS (SELECT 1 FROM public.trailers WHERE plate = NEW.plate))
       OR (TG_TABLE_NAME <> 'escort_vehicles'
            AND EXISTS (SELECT 1 FROM public.escort_vehicles WHERE plate = NEW.plate)) THEN
        RAISE EXCEPTION 'la placa ya existe en otra unidad de la flota'
            USING ERRCODE = 'unique_violation', CONSTRAINT = 'fleet_units_plate_key';
    END IF;
    RETURN NEW;
END $$;

CREATE TRIGGER tractors_plate_unique
    BEFORE INSERT OR UPDATE OF plate ON public.tractors
    FOR EACH ROW EXECUTE FUNCTION public.fleet_plate_unique();
CREATE TRIGGER trailers_plate_unique
    BEFORE INSERT OR UPDATE OF plate ON public.trailers
    FOR EACH ROW EXECUTE FUNCTION public.fleet_plate_unique();
CREATE TRIGGER escort_vehicles_plate_unique
    BEFORE INSERT OR UPDATE OF plate ON public.escort_vehicles
    FOR EACH ROW EXECUTE FUNCTION public.fleet_plate_unique();

-- Lo ya cargado: una placa en dos tablas aborta aca y no en la primera edicion.
DO $$
DECLARE
    repeated INTEGER;
BEGIN
    SELECT count(*) INTO repeated FROM (
        SELECT plate FROM (
            SELECT plate FROM public.tractors
            UNION ALL SELECT plate FROM public.trailers
            UNION ALL SELECT plate FROM public.escort_vehicles) all_plates
        GROUP BY plate HAVING count(*) > 1) dup;
    IF repeated > 0 THEN
        RAISE EXCEPTION 'hay % placa(s) repetida(s) entre tractos, carretas y escoltas', repeated;
    END IF;
END $$;
