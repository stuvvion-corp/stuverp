package org.stuvvion.stuverp.infrastructure.config

import io.r2dbc.spi.ConnectionFactory
import org.slf4j.LoggerFactory
import org.springframework.r2dbc.connection.lookup.AbstractRoutingConnectionFactory
import org.stuvvion.stuverp.core.saas.TenantContextHolder
import reactor.core.publisher.Mono

class DynamicTenantConnectionFactory(
    private val masterFactory: ConnectionFactory,
    private val tenantFactoryResolver: (String) -> ConnectionFactory
) : AbstractRoutingConnectionFactory() {

    private val logger = LoggerFactory.getLogger(DynamicTenantConnectionFactory::class.java)

    init {
        setTargetConnectionFactories(emptyMap<String, ConnectionFactory>())
        setDefaultTargetConnectionFactory(masterFactory)
        setLenientFallback(true)
        afterPropertiesSet()
    }

    override fun determineCurrentLookupKey(): Mono<Any> =
        Mono.deferContextual { ctx ->
            val tenantId = TenantContextHolder.getTenantId(ctx)
            if (tenantId != null) Mono.just<Any>(tenantId.toString()) else Mono.empty()
        }

    override fun determineTargetConnectionFactory(): Mono<ConnectionFactory> =
        Mono.deferContextual { ctx ->
            val tenantId = TenantContextHolder.getTenantId(ctx)
            if (tenantId != null) {
                val tenantIdStr = tenantId.toString()
                logger.debug("Routing to tenant DB: $tenantIdStr")
                runCatching { tenantFactoryResolver(tenantIdStr) }
                    .fold(
                        onSuccess = { Mono.just(it) },
                        onFailure = { Mono.error(IllegalStateException("No ConnectionFactory for tenant: $tenantIdStr", it)) }
                    )
            } else {
                logger.debug("No tenant in context, routing to master DB")
                Mono.just(masterFactory)
            }
        }
}