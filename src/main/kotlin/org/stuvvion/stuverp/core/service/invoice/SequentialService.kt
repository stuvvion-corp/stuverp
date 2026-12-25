package org.stuvvion.stuverp.core.service.invoice

import kotlinx.coroutines.reactor.awaitSingle
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.stereotype.Service

/**
 * Numeración COMERCIAL interna (no fiscal: el número fiscal lo asigna Facturación). Antes: `count(*)+1` (carrera + huecos).
 * Ahora: contador atómico por BD de tenant (INSERT … ON CONFLICT DO UPDATE … RETURNING), sin duplicados bajo concurrencia.
 * Requiere la tabla `invoice_sequence` (ver db/migration). Un hueco por rollback es posible y aceptable en numeración comercial.
 */
@Service
class SequentialService(
    @Qualifier("writeDatabaseClient") private val db: DatabaseClient,
) {
    suspend fun nextSequential(): String {
        val v = db.sql(
            "INSERT INTO invoice_sequence (name, last_value) VALUES ('invoice', 1) " +
                    "ON CONFLICT (name) DO UPDATE SET last_value = invoice_sequence.last_value + 1 RETURNING last_value"
        ).map { row, _ -> row.get("last_value", java.lang.Long::class.java)!!.toLong() }.one().awaitSingle()
        return v.toString().padStart(9, '0')
    }
}
