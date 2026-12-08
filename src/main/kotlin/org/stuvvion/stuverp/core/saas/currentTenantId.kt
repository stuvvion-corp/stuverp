package org.stuvvion.stuverp.core.saas

import kotlinx.coroutines.reactor.ReactorContext
import kotlin.coroutines.coroutineContext

suspend fun currentTenantId(): java.util.UUID {
    val reactorContext = coroutineContext[ReactorContext]?.context
        ?: throw IllegalStateException("No reactor context available - is TenantResolverFilter registered?")
    return TenantContextHolder.getTenantId(reactorContext)
        ?: throw IllegalStateException("Tenant ID missing from request context")
}