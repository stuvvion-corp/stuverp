package org.stuvvion.stuverp.infrastructure.config

import io.r2dbc.spi.Connection
import io.r2dbc.spi.ConnectionFactory
import io.r2dbc.spi.ConnectionFactoryMetadata
import org.reactivestreams.Publisher
import org.stuvvion.stuverp.core.saas.TenantContextHolder
import reactor.core.publisher.Flux
import reactor.core.publisher.Mono

/**
 * Activa la seguridad por fila (db/security): al entregar cada conexión fija el rol y la organización de la petición.
 * Se fija SIEMPRE, también sin organización, para que una conexión reutilizada del pool nunca herede la anterior.
 */
class TenantScopedConnectionFactory(private val delegate: ConnectionFactory) : ConnectionFactory {

    override fun create(): Publisher<out Connection> = Mono.deferContextual { context ->
        val tenant = TenantContextHolder.getTenantId(context)?.toString()
        val entity = context.getOrDefault(TenantContextHolder.LEGAL_ENTITY_ID_KEY, "") ?: ""
        Mono.from(delegate.create()).flatMap { connection ->
            Flux.from(
                connection.createStatement("SELECT set_config('role', $1, false), set_config('app.tenant_id', $2, false), " +
                    "set_config('app.legal_entity_id', $3, false)")
                    .bind("$1", if (tenant == null) "none" else TENANT_ROLE)
                    .bind("$2", tenant ?: "")
                    .bind("$3", entity)
                    .execute()
            )
                .flatMap { result -> result.map { _, _ -> true } }
                .then(Mono.just<Connection>(connection))
                .onErrorResume { error -> Mono.from(connection.close()).then(Mono.error(error)) }
                .doOnCancel { Mono.from(connection.close()).subscribe() }
        }
    }

    override fun getMetadata(): ConnectionFactoryMetadata = delegate.metadata

    private companion object { const val TENANT_ROLE = "erp_tenant" }
}
