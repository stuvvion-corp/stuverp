package org.stuvvion.stuverp.core.saas

import org.springframework.stereotype.Component
import reactor.util.context.ContextView
import java.util.UUID

/**
 * Coroutine-safe tenant context holder. Populated exclusively by
 * TenantResolverFilter from the tenant_id claim of the authenticated JWT.
 * Never populated from a client-supplied header — that would let any
 * authenticated caller impersonate another tenant.
 */
@Component
class TenantContextHolder {
    companion object {
        const val TENANT_ID_KEY = "TENANT_ID"
        /** Entidad legal elegida por la petición (cabecera X-Legal-Entity); ausente = vista consolidada. */
        const val LEGAL_ENTITY_ID_KEY = "LEGAL_ENTITY_ID"

        fun getTenantId(context: ContextView): UUID? =
            try {
                UUID.fromString(context.get<String>(TENANT_ID_KEY))
            } catch (e: Exception) {
                null
            }
    }
}