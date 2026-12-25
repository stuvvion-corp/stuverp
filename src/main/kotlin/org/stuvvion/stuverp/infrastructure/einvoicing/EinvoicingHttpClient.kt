package org.stuvvion.stuverp.infrastructure.einvoicing

import kotlinx.coroutines.CancellationException
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import org.springframework.web.reactive.function.client.WebClient
import org.springframework.web.reactive.function.client.WebClientResponseException
import org.springframework.web.reactive.function.client.awaitBody
import org.stuvvion.stuverp.core.port.output.intake.EinvoicingClientPort
import org.stuvvion.stuverp.core.port.output.intake.EinvoicingUnavailableException
import org.stuvvion.stuverp.core.port.output.intake.IssuedDocument
import java.time.Duration
import java.time.LocalDate
import java.util.UUID

/** Cliente de STUVVION Facturación con la clave de API de la organización. Nunca registra cuerpos ni la clave. */
@Component
class EinvoicingHttpClient(@Value("\${app.einvoicing.base-url:http://einvoicing-api:8080}") baseUrl: String) : EinvoicingClientPort {
    private val http = WebClient.builder().baseUrl(baseUrl).codecs { it.defaultCodecs().maxInMemorySize(4 * 1024 * 1024) }.build()

    override suspend fun authorizedInvoices(apiKey: String, from: LocalDate, offset: Int, limit: Int): List<IssuedDocument> {
        val page = call {
            http.get().uri("/api/v1/documents/search?type=01&state=AUTHORIZED&environment=2&from={f}&offset={o}&limit={l}", from, offset, limit)
                .headers { it.setBearerAuth(apiKey) }.retrieve().awaitBody<Map<String, Any?>>()
        }
        return (page["items"] as? List<*>).orEmpty().mapNotNull { item ->
            val row = item as? Map<*, *> ?: return@mapNotNull null
            IssuedDocument(UUID.fromString(row["id"] as String), row["accessKey"] as String)
        }
    }

    override suspend fun authorizedXml(apiKey: String, documentId: UUID): String = call {
        http.get().uri("/api/v1/invoices/{id}/xml?kind=XML_AUTHORIZED", documentId).headers { it.setBearerAuth(apiKey) }.retrieve().awaitBody<String>()
    }

    private suspend fun <T> call(request: suspend () -> T): T = try {
        kotlinx.coroutines.withTimeout(TIMEOUT.toMillis()) { request() }
    } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
        throw EinvoicingUnavailableException("Facturación no respondió a tiempo")
    } catch (e: CancellationException) {
        throw e
    } catch (e: WebClientResponseException.Unauthorized) {
        throw EinvoicingUnavailableException("Facturación rechazó la clave: créela de nuevo y vuelva a conectar")
    } catch (e: WebClientResponseException) {
        throw EinvoicingUnavailableException("Facturación respondió ${e.statusCode.value()}")
    } catch (e: Exception) {
        throw EinvoicingUnavailableException("no se pudo contactar a Facturación")
    }

    private companion object { val TIMEOUT: Duration = Duration.ofSeconds(15) }
}
