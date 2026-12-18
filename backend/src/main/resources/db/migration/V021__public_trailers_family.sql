-- V021__public_trailers_family.sql
-- El tipo de carreta deja de ser texto libre: una familia de una lista cerrada, y
-- lo que el texto decia de mas pasa a la descripcion. type queda con el texto
-- original, ahora opcional, como respaldo de la conversion.

-- trailers en exclusivo, sin hacer cola: una migracion que espera frena toda
-- lectura de la tabla.
DO $$
BEGIN
    FOR attempt IN 1..600 LOOP
        BEGIN
            LOCK TABLE public.trailers IN ACCESS EXCLUSIVE MODE NOWAIT;
            RETURN;
        EXCEPTION WHEN lock_not_available THEN
            PERFORM pg_sleep(0.05);
        END;
    END LOOP;
    RAISE EXCEPTION 'no se pudo tomar public.trailers en 30 s';
END $$;

ALTER TABLE public.trailers
    ADD COLUMN family VARCHAR(30);

-- Una fila por escritura del tipo, comparada en mayusculas, sin espacios al borde
-- y con un solo espacio entre palabras.
CREATE TEMPORARY TABLE trailer_type_conversion (
    written TEXT PRIMARY KEY,
    family  TEXT NOT NULL,
    detail  TEXT
) ON COMMIT DROP;

INSERT INTO trailer_type_conversion (written, family, detail) VALUES
    ('PLATAFORMA',                           'PLATAFORMA',            NULL),
    ('PLATAFORMA EXTENSIBLE',                'PLATAFORMA_EXTENSIBLE', NULL),
    ('PLATAFORMA CONTAINERA',                'PLATAFORMA_CONTAINERA', NULL),
    ('CAMABAJA',                             'CAMABAJA',              NULL),
    ('CAMABAJA CONTAINERA 40',               'CAMABAJA',              'containera 40'),
    ('CAMABAJA MODULAR EXTENSIBLE',          'CAMABAJA',              'modular extensible'),
    ('CAMABAJA PALOTE',                      'CAMABAJA',              'palote'),
    ('CAMACUNA',                             'CAMACUNA',              NULL),
    ('CAMACUNA C/ MOTOR 45',                 'CAMACUNA',              'c/ motor 45'),
    ('CAMACUNA EXTENSIBLE',                  'CAMACUNA',              'extensible'),
    ('CAMACUNA C/ MOTOR 35',                 'CAMACUNA',              'c/ motor 35'),
    ('CAMACUNA C/ MOTOR 35 / CONTAINERA 20', 'CAMACUNA',              'c/ motor 35 / containera 20'),
    ('CAMACUNA CONTAINERA 20',               'CAMACUNA',              'containera 20'),
    ('CAMACUNA PILOTERA',                    'CAMACUNA',              'pilotera'),
    ('MODULAR',                              'MODULAR',               NULL),
    -- Escrituras de bases de desarrollo y residuo de corridas de tests.
    ('CAMA BAJA',                            'CAMABAJA',              NULL),
    ('CAMA CUNA',                            'CAMACUNA',              NULL),
    ('ZTEST',                                'PLATAFORMA',            NULL);

UPDATE public.trailers t
   SET family = c.family,
       detail = c.detail
  FROM trailer_type_conversion c
 WHERE c.written = upper(regexp_replace(btrim(t.type), '\s+', ' ', 'g'));

-- Una escritura sin fila aborta y se nombra: una familia equivocada en silencio
-- es peor que un despliegue que no arranca.
DO $$
DECLARE
    missing TEXT;
BEGIN
    SELECT string_agg(DISTINCT '"' || type || '"', ', ') INTO missing
      FROM public.trailers
     WHERE family IS NULL;
    IF missing IS NOT NULL THEN
        RAISE EXCEPTION 'tipos de carreta sin fila en la tabla de conversion: %', missing;
    END IF;
END $$;

ALTER TABLE public.trailers
    ALTER COLUMN family SET NOT NULL,
    ALTER COLUMN type DROP NOT NULL,
    ADD CONSTRAINT chk_trailers_family CHECK (family IN
        ('PLATAFORMA','PLATAFORMA_EXTENSIBLE','PLATAFORMA_CONTAINERA','CAMABAJA','CAMACUNA','MODULAR'));
