package org.stuvvion.stuverp.infrastructure.management

import com.github.benmanes.caffeine.cache.Caffeine
import kotlinx.coroutines.reactor.awaitSingle
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.http.MediaType
import org.springframework.stereotype.Component
import org.springframework.web.reactive.function.BodyInserters
import org.springframework.web.reactive.function.client.WebClient
import org.stuvvion.stuverp.core.saas.ErpAccess
import org.stuvvion.stuverp.core.saas.ErpAccessLevel
import org.stuvvion.stuverp.core.saas.EntitlementsPort
import org.stuvvion.stuverp.core.saas.UpstreamUnavailableException
import tools.jackson.databind.JsonNode
import java.time.Duration
import java.time.Instant
import java.util.UUID

/**
 * Cliente de Management (control plane) con cuenta de servicio (client_credentials). Mismo contrato que usa Facturación.
 * Exige el grant `module.erp` (catálogo de Management: docs/EINVOICING_ERP_PLANS.md).
 */
@Component
class ManagementEntitlementsClient(
    @Value("\${app.management.base-url}") baseUrl: String,
    @Value("\${app.management.token-url}") private val tokenUrl: String,
    @Value("\${app.management.client-id}") private val clientId: String,
    @Value("\${app.management.client-secret}") private val clientSecret: String,
    @Value("\${app.management.app-key:stuverp}") private val appKey: String,
    @Value("\${app.management.fail-closed:true}") private val failClosed: Boolean,
    @Value("\${app.management.entitlements-cache-seconds:300}") cacheSeconds: Long,
) : EntitlementsPort {
    private val log = LoggerFactory.getLogger(javaClass)
    private val http = WebClient.builder().baseUrl(baseUrl).build()
    private val lock = Mutex()
    @Volatile private var token: Pair<String, Instant>? = null
    private val cache = Caffeine.newBuilder().maximumSize(10_000).expireAfterWrite(Duration.ofSeconds(cacheSeconds)).build<UUID, ErpAccess>()
    private val operable = setOf("TRIAL", "ACTIVE", "PAST_DUE") // SubscriptionStatus.isOperable de Management
    private val lapsed = setOf("SUSPENDED", "CANCELED")

    override suspend fun access(organizationId: UUID): ErpAccess =
        cache.getIfPresent(organizationId) ?: fetch(organizationId).also { cache.put(organizationId, it) }

    private suspend fun fetch(org: UUID): ErpAccess = try {
        val bearer = bearer()
        val node = http.get().uri { it.path("/api/v1/organizations/{org}/entitlements").queryParam("appKey", appKey).build(org) }
            .headers { it.setBearerAuth(bearer) }.retrieve().bodyToMono(JsonNode::class.java).awaitSingle()
        val status = node.path("status").asString("")
        val enabled = node.path("grants").any { it.path("key").asString("") == "module.erp" && it.path("boolValue").asBoolean(false) }
        when {
            status in lapsed -> ErpAccess(ErpAccessLevel.READ_ONLY, "suscripción no operable: $status")
            status !in operable -> ErpAccess(ErpAccessLevel.NONE, "suscripción no operable: $status")
            !enabled -> ErpAccess(ErpAccessLevel.NONE, "el plan no incluye el ERP (module.erp)")
            else -> ErpAccess(ErpAccessLevel.FULL)
        }
    } catch (e: org.springframework.web.reactive.function.client.WebClientResponseException) {
        if (e.statusCode.value() == 404) ErpAccess(ErpAccessLevel.NONE, "la organización no tiene suscripción al ERP") else closed(e)
    } catch (e: Exception) { closed(e) }

    private fun closed(e: Exception): ErpAccess {
        log.warn("Management no disponible para entitlements: {}", e.javaClass.simpleName)
        if (failClosed) throw UpstreamUnavailableException("no se pudo verificar el plan en Management")
        return ErpAccess(ErpAccessLevel.FULL)
    }

    private suspend fun bearer(): String {
        token?.takeIf { it.second.isAfter(Instant.now().plusSeconds(30)) }?.let { return it.first }
        return lock.withLock {
            token?.takeIf { it.second.isAfter(Instant.now().plusSeconds(30)) }?.let { return it.first }
            val n = http.post().uri(tokenUrl).contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(BodyInserters.fromFormData("grant_type", "client_credentials").with("client_id", clientId).with("client_secret", clientSecret).with("scope", "entitlements:read"))
                .retrieve().bodyToMono(JsonNode::class.java).awaitSingle()
            val t = n.path("access_token").asString(""); require(t.isNotBlank()) { "Management no devolvió access_token" }
            token = t to Instant.now().plusSeconds(n.path("expires_in").asLong(300)); t
        }
    }
}
