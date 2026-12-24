package org.stuvvion.stuverp.core.saas

import java.util.UUID

/** Lo que el plan permite en el ERP. READ_ONLY: suscripción suspendida o cancelada; la organización conserva la consulta de sus datos. */
enum class ErpAccessLevel { FULL, READ_ONLY, NONE }

data class ErpAccess(val level: ErpAccessLevel, val reason: String? = null)

/** El plan, la cuota y el cobro del ERP viven en Management. Esta app solo pregunta qué puede hacer la organización. */
interface EntitlementsPort {
    /** Lanza [UpstreamUnavailableException] si Management no responde y el servicio falla cerrado. */
    suspend fun access(organizationId: UUID): ErpAccess
}

class EntitlementDeniedException(message: String) : RuntimeException(message)
class UpstreamUnavailableException(message: String) : RuntimeException(message)
