-- V022__public_fleet_documents.sql
-- Los documentos que vencen de cada unidad de la flota. Del documento se guarda
-- solo el tipo y el vencimiento: ni numero ni archivo. No hay marca de "vigente":
-- el de una unidad y un tipo es la fila de mayor id, y las anteriores son el
-- historial. Renovar es insertar; corregir es cambiar expires_on del vigente.
-- Aditiva: una tabla nueva y un tipo mas en el rastro.

-- Las claves foraneas nuevas piden un bloqueo sobre las tablas que referencian, y
-- cambiar la restriccion del rastro lo pide en exclusivo: se toman antes y sin
-- hacer cola. Si un intento no toma todas, suelta las que tomo.
DO $$
BEGIN
    FOR attempt IN 1..600 LOOP
        BEGIN
            LOCK TABLE public.tractors, public.trailers, public.escort_vehicles, public.users
                IN SHARE ROW EXCLUSIVE MODE NOWAIT;
            LOCK TABLE public.fleet_unit_audit_logs IN ACCESS EXCLUSIVE MODE NOWAIT;
            RETURN;
        EXCEPTION WHEN lock_not_available THEN
            PERFORM pg_sleep(0.05);
        END;
    END LOOP;
    RAISE EXCEPTION 'no se pudieron tomar las tablas de flota en 30 s';
END $$;

CREATE TABLE public.fleet_documents (
    id                BIGSERIAL PRIMARY KEY,
    tractor_id        INTEGER REFERENCES public.tractors(id),
    trailer_id        INTEGER REFERENCES public.trailers(id),
    escort_vehicle_id INTEGER REFERENCES public.escort_vehicles(id),
    doc_type          VARCHAR(30) NOT NULL,
    expires_on        DATE NOT NULL,
    registered_by     INTEGER NOT NULL REFERENCES public.users(id),
    registered_at     TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    -- Nulos hasta la primera correccion de la fecha.
    corrected_by      INTEGER REFERENCES public.users(id),
    corrected_at      TIMESTAMPTZ,
    CONSTRAINT chk_fleet_documents_correction
        CHECK ((corrected_by IS NULL) = (corrected_at IS NULL)),
    CONSTRAINT chk_fleet_documents_one_unit
        CHECK (num_nonnulls(tractor_id, trailer_id, escort_vehicle_id) = 1),
    CONSTRAINT chk_fleet_documents_type CHECK (doc_type IN
        ('SOAT','TECHNICAL_INSPECTION','CIRCULATION_CARD','TINTED_WINDOWS_PERMIT')),
    -- Que documento lleva cada tipo de unidad: el SOAT no es de carretas y el
    -- permiso de lunas es solo de escoltas. Obligatorio u opcional no va aca: eso
    -- no impide registrar.
    CONSTRAINT chk_fleet_documents_applies CHECK (
        (doc_type <> 'SOAT' OR trailer_id IS NULL)
        AND (doc_type <> 'TINTED_WINDOWS_PERMIT' OR escort_vehicle_id IS NOT NULL)),
    -- Cualquier fecha, tambien pasada; el tope solo frena una de otro siglo.
    CONSTRAINT chk_fleet_documents_expires_on
        CHECK (expires_on BETWEEN DATE '2000-01-01' AND DATE '2100-12-31')
);

-- El vigente y el historial de una unidad se leen por unidad, tipo e id descendente.
CREATE INDEX idx_fleet_documents_tractor ON public.fleet_documents(tractor_id, doc_type, id DESC)
    WHERE tractor_id IS NOT NULL;
CREATE INDEX idx_fleet_documents_trailer ON public.fleet_documents(trailer_id, doc_type, id DESC)
    WHERE trailer_id IS NOT NULL;
CREATE INDEX idx_fleet_documents_escort ON public.fleet_documents(escort_vehicle_id, doc_type, id DESC)
    WHERE escort_vehicle_id IS NOT NULL;

-- La correccion de un vencimiento suma su tipo al rastro de la unidad.
ALTER TABLE public.fleet_unit_audit_logs
    DROP CONSTRAINT chk_fleet_unit_audit_change,
    ADD CONSTRAINT chk_fleet_unit_audit_change CHECK (change_type IN
        ('CREATED','FIELD_EDIT','PLATE_CHANGED','DEACTIVATED','REACTIVATED','DOCUMENT_CORRECTED'));
