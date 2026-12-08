package org.stuvvion.stuverp.infrastructure.persistence.adapters

import kotlinx.coroutines.flow.toList
import org.springframework.stereotype.Component
import org.stuvvion.stuverp.core.model.auth.Permission
import org.stuvvion.stuverp.core.model.auth.Role
import org.stuvvion.stuverp.core.port.output.rbac.RoleRepositoryPort
import org.stuvvion.stuverp.infrastructure.persistence.entity.rbac.PermissionEntity
import org.stuvvion.stuverp.infrastructure.persistence.entity.rbac.RoleEntity
import org.stuvvion.stuverp.infrastructure.persistence.repository.rbac.R2DBCPermissionReadRepository
import org.stuvvion.stuverp.infrastructure.persistence.repository.rbac.R2DBCRoleReadRepository
import org.stuvvion.stuverp.infrastructure.persistence.repository.rbac.R2DBCRoleWriteRepository
import java.util.UUID

@Component
class RolePersistenceAdapter(
    private val roleRead: R2DBCRoleReadRepository,
    private val roleWrite: R2DBCRoleWriteRepository,
    private val permRead: R2DBCPermissionReadRepository
) : RoleRepositoryPort {

    override suspend fun save(role: Role): Role {
        val entity = RoleEntity(
            id = role.id,
            tenantId = role.tenantId,
            name = role.name,
            description = role.description,
            isSystem = role.isSystem
        )
        val saved = roleWrite.save(entity)
        return toDomain(saved)
    }

    override suspend fun findById(id: UUID): Role? {
        return roleRead.findById(id)?.let { toDomain(it) }
    }

    override suspend fun findByNameInScope(name: String, tenantId: UUID): Role? {
        return roleRead.findByNameInScope(name, tenantId)?.let { toDomain(it) }
    }

    override suspend fun findAllForTenant(tenantId: UUID): List<Role> {
        return roleRead.findAllForTenant(tenantId).toList().map { toDomain(it) }
    }

    override suspend fun deactivate(id: UUID) {
        roleWrite.deactivate(id)
    }

    private suspend fun toDomain(entity: RoleEntity): Role {
        val permissions = permRead.findByRoleId(entity.id!!)
            .toList()
            .map { toPermissionDomain(it) }

        return Role(
            id = entity.id,
            tenantId = entity.tenantId,
            name = entity.name,
            description = entity.description,
            permissions = permissions,
            isSystem = entity.isSystem
        )
    }

    private fun toPermissionDomain(entity: PermissionEntity): Permission = Permission(
        id = entity.id!!,
        code = entity.code,
        module = entity.module,
        name = entity.name,
        description = entity.description,
        isSystem = entity.isSystem
    )
}

@Component
class ResendEmailAdapter(
    @Value("\${resend.api-key}") private val apiKey: String,
    @Value("\${resend.from:noreply@yourdomain.com}") private val from: String,
    @Value("\${app.base-url:https://app.yourdomain.com}") private val appBaseUrl: String
) : EmailPort {

    private val logger = LoggerFactory.getLogger(ResendEmailAdapter::class.java)

    private val webClient = WebClient.builder()
        .baseUrl("https://api.resend.com")
        .defaultHeader("Authorization", "Bearer $apiKey")
        .defaultHeader("Content-Type", "application/json")
        .build()

    override suspend fun sendVerification(to: String, token: String) =
        send(to, "Verify your email address", EmailTemplates.emailVerification("", token, appBaseUrl))

    override suspend fun sendPasswordReset(to: String, token: String) =
        send(to, "Reset your password", EmailTemplates.forgotPassword("", token, appBaseUrl))

    override suspend fun sendWelcome(to: String, firstName: String) =
        send(to, "Welcome to ERP SaaS 🎉", EmailTemplates.welcome(firstName, appBaseUrl))

    override suspend fun sendPasswordChanged(to: String, firstName: String) =
        send(to, "Your password has been changed", EmailTemplates.passwordChanged(firstName))

    override suspend fun sendAccountDeactivated(to: String, firstName: String) =
        send(to, "Your account has been deactivated", EmailTemplates.accountDeactivated(firstName))

    override suspend fun sendLoginAlert(to: String, firstName: String, ipAddress: String?) =
        send(to, "New login detected", EmailTemplates.loginAlert(firstName, ipAddress))

    override suspend fun sendOtp(to: String, firstName: String, otp: String) =
        send(to, "Your verification code", EmailTemplates.otpVerification(firstName, otp))

    private suspend fun send(to: String, subject: String, html: String) {
        try {
            val response = webClient.post()
                .uri("/emails")
                .bodyValue(mapOf("from" to from, "to" to listOf(to), "subject" to subject, "html" to html))
                .retrieve()
                .awaitBody<ResendEmailResponse>()
            logger.info("[EMAIL] Sent '$subject' to $to — id=${response.id}")
        } catch (e: Exception) {
            logger.error("[EMAIL] Failed to send '$subject' to $to: ${e.message}")
        }
    }
}