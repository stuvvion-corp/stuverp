package org.stuvvion.stuverp.core.service.intake

import kotlinx.coroutines.CancellationException
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.model.erp.ErpPermission
import org.stuvvion.stuverp.core.model.gl.GlValidationException
import org.stuvvion.stuverp.core.port.output.hr.FieldCipherPort
import org.stuvvion.stuverp.core.port.output.intake.EinvoicingClientPort
import org.stuvvion.stuverp.core.port.output.intake.EinvoicingLink
import org.stuvvion.stuverp.core.port.output.intake.EinvoicingLinkRepositoryPort
import org.stuvvion.stuverp.core.port.output.intake.EinvoicingUnavailableException
import org.stuvvion.stuverp.core.service.erp.ErpAccessService
import org.stuvvion.stuverp.core.service.receivables.ReceivablesService
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

data class EinvoicingStatus(val connected: Boolean, val connectedOn: LocalDate? = null, val syncedThrough: LocalDate? = null, val lastError: String? = null)
data class SyncFailure(val accessKey: String, val reason: String)
data class SyncReport(val imported: Int, val pending: Boolean, val failures: List<SyncFailure>)

/**
 * Trae a cuentas por cobrar las facturas autorizadas en STUVVION Facturación, con la clave de API de la organización.
 * Corre dentro de una petición de la propia organización (nunca entre organizaciones): al abrir la cartera o al pedirlo.
 */
@Service
class EinvoicingSyncService(
    private val access: ErpAccessService,
    private val links: EinvoicingLinkRepositoryPort,
    private val client: EinvoicingClientPort,
    private val cipher: FieldCipherPort,
    private val receivables: ReceivablesService,
    private val intake: SalesIntakeService,
    @org.springframework.beans.factory.annotation.Qualifier("glClock") private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    private fun today(): LocalDate = LocalDate.now(clock.withZone(ZoneId.of("America/Guayaquil")))

    suspend fun status(): EinvoicingStatus {
        val a = access.require(ErpPermission.AR_READ)
        val link = links.find(a.tenantId) ?: return EinvoicingStatus(false)
        return EinvoicingStatus(true, link.connectedOn, link.syncedThrough, link.lastError)
    }

    /** Comprueba la clave contra Facturación antes de guardarla. Se traen las facturas desde hoy, o desde [from]. */
    suspend fun connect(apiKey: String, from: LocalDate?): EinvoicingStatus {
        val a = access.require(ErpPermission.ACCESS_ADMIN)
        val key = apiKey.trim()
        if (!key.startsWith("stv_") || key.length > 200) throw GlValidationException("pegue la clave de API creada en Facturación (empieza con stv_)")
        val since = from ?: today()
        if (since.isAfter(today()) || since.isBefore(today().minusYears(2))) throw GlValidationException("la fecha inicial debe estar en los últimos dos años")
        try {
            client.authorizedInvoices(key, since, 0, 1)
        } catch (e: EinvoicingUnavailableException) {
            throw GlValidationException(e.message ?: "no se pudo comprobar la clave")
        }
        links.save(EinvoicingLink(a.tenantId, cipher.encrypt(key, context(a.tenantId)), since, null, null, null, a.userId))
        return EinvoicingStatus(true, since)
    }

    suspend fun disconnect() = links.delete(access.require(ErpPermission.ACCESS_ADMIN).tenantId)

    /** Importa hasta [max] facturas nuevas. Lo ya importado se salta, así que repetir es seguro. */
    suspend fun sync(max: Int = 200): SyncReport {
        val a = access.require(ErpPermission.AR_WRITE)
        val link = links.find(a.tenantId) ?: throw GlValidationException("la organización no está conectada a Facturación")
        val attempt = link.copy(lastAttempt = Instant.now(clock), lastError = null)
        links.save(attempt)
        var imported = 0
        var pending = false
        val failures = mutableListOf<SyncFailure>()
        try {
            val key = cipher.decrypt(link.encryptedKey, context(a.tenantId))
            // Unos días de margen: una factura puede autorizarse después de creada.
            val from = maxOf(link.connectedOn, link.syncedThrough?.minusDays(OVERLAP_DAYS) ?: link.connectedOn)
            var offset = 0
            while (!pending) {
                val page = client.authorizedInvoices(key, from, offset, PAGE)
                for (document in page) {
                    if (receivables.invoiceBySource(SalesIntakeService.SOURCE, document.accessKey) != null) continue
                    if (imported + failures.size >= max) { pending = true; break }
                    try {
                        intake.importInvoice(client.authorizedXml(key, document.id))
                        imported++
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: EinvoicingUnavailableException) {
                        throw e
                    } catch (e: Exception) {
                        failures += SyncFailure(document.accessKey, e.message?.take(200) ?: "no se pudo importar")
                    }
                }
                if (page.size < PAGE) break
                offset += PAGE
            }
            val error = failures.firstOrNull()?.let { "${failures.size} factura(s) sin importar: ${it.reason}".take(500) }
            // Con fallos o pendientes no se avanza la marca: se vuelven a intentar.
            links.save(attempt.copy(syncedThrough = if (pending || failures.isNotEmpty()) link.syncedThrough else today(), lastError = error))
        } catch (e: EinvoicingUnavailableException) {
            links.save(attempt.copy(lastError = e.message))
            throw GlValidationException(e.message ?: "Facturación no disponible")
        }
        return SyncReport(imported, pending, failures)
    }

    /** Al abrir la cartera: trae lo nuevo como mucho cada cinco minutos. Un fallo nunca impide ver la cartera. */
    suspend fun refreshIfStale() {
        try {
            val actor = access.currentActor()
            if (!actor.can(ErpPermission.AR_WRITE)) return
            val link = links.find(actor.tenantId) ?: return
            if (link.lastAttempt?.isAfter(Instant.now(clock).minus(STALE)) == true) return
            sync(AUTOMATIC_BATCH)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.warn("facturas de Facturación no sincronizadas: {}", e.javaClass.simpleName)
        }
    }

    private fun context(tenantId: java.util.UUID) = "einvoicing:$tenantId"

    private companion object {
        const val PAGE = 100
        const val AUTOMATIC_BATCH = 25
        const val OVERLAP_DAYS = 3L
        val STALE: Duration = Duration.ofMinutes(5)
    }
}
