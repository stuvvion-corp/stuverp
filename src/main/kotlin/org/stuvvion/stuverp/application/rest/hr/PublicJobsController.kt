package org.stuvvion.stuverp.application.rest.hr

import kotlinx.coroutines.reactive.awaitSingle
import org.springframework.core.io.buffer.DataBufferUtils
import org.springframework.core.io.buffer.DataBufferLimitException
import org.springframework.http.HttpStatus
import org.springframework.http.codec.multipart.FilePart
import org.springframework.web.bind.annotation.*
import org.springframework.web.server.ServerWebExchange
import org.stuvvion.stuverp.core.model.hr.HrNotFoundException
import org.stuvvion.stuverp.core.model.hr.HrValidationException
import org.stuvvion.stuverp.core.model.hr.employee.IdType
import org.stuvvion.stuverp.core.port.output.hr.HrPortalTenantPort
import org.stuvvion.stuverp.core.service.hr.employee.UploadedFile
import org.stuvvion.stuverp.core.service.hr.recruitment.CandidateCommand
import org.stuvvion.stuverp.core.service.hr.recruitment.ConsentCommand
import org.stuvvion.stuverp.core.service.hr.recruitment.RecruitmentService
import org.stuvvion.stuverp.infrastructure.web.PortalRateLimiter
import org.springframework.http.server.reactive.ServerHttpRequest
import org.springframework.web.bind.annotation.RequestPart
import java.util.UUID

data class PortalApplicationRequest(
    val firstName: String,
    val lastName: String,
    val email: String? = null,
    val phone: String? = null,
    val idType: IdType? = null,
    val idNumber: String? = null,
    val summary: String? = null,
    val consentAccepted: Boolean,
    val consentVersion: String,
    /** Señuelo anti-bots: las personas no lo ven ni lo llenan. */
    val website: String? = null,
)

/**
 * Portal de empleo público (sin sesión). El tenant sale del subdominio publicado, nunca de datos del cliente. Defensas: señuelo,
 * límite por origen y por organización, tamaño máximo del CV, validación de tipo por firma y respuesta uniforme.
 */
@RestController
@RequestMapping("/api/v1/public/jobs")
class PublicJobsController(
    private val tenants: HrPortalTenantPort,
    private val recruitment: RecruitmentService,
    private val limiter: PortalRateLimiter,
) {
    @GetMapping("/{tenant}") suspend fun vacancies(@PathVariable tenant: String) = recruitment.portalVacancies(resolve(tenant))

    @PostMapping("/{tenant}/vacancies/{vacancyId}/applications", consumes = ["multipart/form-data"]) @ResponseStatus(HttpStatus.ACCEPTED)
    suspend fun apply(
        @PathVariable tenant: String, @PathVariable vacancyId: UUID, request: ServerHttpRequest,
        @RequestPart("data") data: PortalApplicationRequest, @RequestPart("cv", required = false) cv: FilePart?,
    ): Map<String, Any> {
        val tenantId = resolve(tenant)
        val origin = request.remoteAddress?.address?.hostAddress ?: "unknown"
        if (!limiter.tryAcquire("ip:$origin", MAX_PER_ORIGIN, HOUR) || !limiter.tryAcquire("tenant:$tenantId", MAX_PER_TENANT, HOUR))
            throw ResponseStatusExceptionTooMany()
        if (!data.website.isNullOrBlank()) return mapOf("status" to "received") // bot: se ignora sin pistas
        val file = cv?.let {
            val bytes = try {
                DataBufferUtils.join(it.content(), MAX_CV_BYTES).awaitSingle().let { buf -> ByteArray(buf.readableByteCount()).also { b -> buf.read(b); DataBufferUtils.release(buf) } }
            } catch (e: DataBufferLimitException) { throw HrValidationException("El CV supera 5 MB") }
            UploadedFile(it.filename(), it.headers().contentType?.toString(), bytes)
        }
        val receipt = recruitment.portalApply(
            tenantId, vacancyId,
            CandidateCommand(data.firstName, data.lastName, data.idType, data.idNumber, data.email, data.phone, "PORTAL", data.summary, emptyList()),
            ConsentCommand(data.consentAccepted, data.consentVersion, RETENTION_DAYS), file,
        )
        return mapOf("status" to "received", "reference" to receipt.reference, "vacancy" to receipt.vacancyTitle)
    }

    private suspend fun resolve(slug: String): UUID {
        if (!SLUG.matches(slug)) throw HrNotFoundException("Organización no encontrada")
        return tenants.tenantIdBySubdomain(slug) ?: throw HrNotFoundException("Organización no encontrada")
    }

    private companion object {
        val SLUG = Regex("[a-z0-9-]{1,100}")
        const val MAX_CV_BYTES = 5 * 1024 * 1024
        const val MAX_PER_ORIGIN = 5
        const val MAX_PER_TENANT = 300
        const val HOUR = 3_600_000L
        const val RETENTION_DAYS = 365
    }
}

class ResponseStatusExceptionTooMany : org.springframework.web.server.ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Demasiados intentos; intente más tarde")
