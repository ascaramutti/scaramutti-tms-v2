package com.scaramutti.tms.support;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;

public final class TrailerFamilyUndo {

    private TrailerFamilyUndo() {
    }

    /**
     * Deshace la migracion de la familia en la transaccion de quien llama, que la termina en
     * {@code rollback}: sin transaccion abierta el esquema quedaria cambiado, y por eso se niega.
     * Una carreta cargada despues no tiene tipo: vuelve con una escritura que la conversion lleva a
     * su misma familia.
     */
    public static void undoTrailerFamily(Connection connection) throws SQLException {
        if (connection.getAutoCommit()) {
            throw new IllegalStateException("deshacer la migracion de la familia pide una transaccion abierta");
        }
        try (Statement statement = connection.createStatement()) {
            statement.execute("SET LOCAL lock_timeout = '5s'");
            statement.execute("UPDATE public.trailers SET type = replace(family, '_', ' ') WHERE type IS NULL");
            statement.execute("ALTER TABLE public.trailers DROP CONSTRAINT chk_trailers_family,"
                + " DROP COLUMN family, ALTER COLUMN type SET NOT NULL");
        }
    }
}
