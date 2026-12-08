package org.stuvvion.stuverp.core.saas

import java.util.UUID

/** El plan, la cuota y el cobro del ERP viven en Management. Esta app solo pregunta si la organización puede operar. */
interface EntitlementsPort {
    /** Lanza [EntitlementDeniedException] si la suscripción no es operable o el plan no incluye el ERP. */
    suspend fun requireErp(organizationId: UUID)
}

class EntitlementDeniedException(message: String) : RuntimeException(message)
class UpstreamUnavailableException(message: String) : RuntimeException(message)
