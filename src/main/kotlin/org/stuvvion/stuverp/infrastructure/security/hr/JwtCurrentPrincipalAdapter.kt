package org.stuvvion.stuverp.infrastructure.security.hr

import kotlinx.coroutines.reactor.awaitSingleOrNull
import org.springframework.security.core.context.ReactiveSecurityContextHolder
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.stereotype.Component
import org.stuvvion.stuverp.core.model.hr.HrForbiddenException
import org.stuvvion.stuverp.core.model.hr.access.AuthenticatedPrincipal
import org.stuvvion.stuverp.core.port.output.hr.CurrentPrincipalPort
import java.util.UUID

/** Identidad desde el JWT de Management ya validado: `sub` (usuario), `org_id` (tenant) y `role` (OWNER|MEMBER). */
@Component
class JwtCurrentPrincipalAdapter : CurrentPrincipalPort {
    override suspend fun current(): AuthenticatedPrincipal {
        val jwt = ReactiveSecurityContextHolder.getContext().awaitSingleOrNull()?.authentication?.principal as? Jwt
            ?: throw HrForbiddenException("Sin identidad autenticada")
        val user = jwt.subject?.toUuidOrNull() ?: throw HrForbiddenException("Token sin sujeto válido")
        val org = jwt.getClaimAsString("org_id")?.toUuidOrNull() ?: throw HrForbiddenException("Token sin organización")
        return AuthenticatedPrincipal(user, org, jwt.getClaimAsString("role"))
    }

    private fun String.toUuidOrNull() = runCatching { UUID.fromString(this) }.getOrNull()
}
