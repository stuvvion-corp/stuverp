package org.stuvvion.stuverp.infrastructure.sri

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.reactor.awaitSingleOrNull
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import org.springframework.web.reactive.function.client.WebClient
import org.stuvvion.stuverp.core.model.companysetup.Taxpayer
import org.stuvvion.stuverp.core.model.companysetup.TaxpayerEstablishment
import org.stuvvion.stuverp.core.port.output.companysetup.RegistryResult
import org.stuvvion.stuverp.core.port.output.companysetup.TaxpayerRegistryPort
import tools.jackson.databind.JsonNode
import java.time.Duration

/**
 * Catastro público del SRI, el mismo que consulta Facturación. Sin clave y SIN documentación oficial: rutas y campos vienen del
 * uso público del servicio y deben verificarse con un RUC real desde el servidor.
 */
@Component
class SriCatastroClient(
    @Value("\${app.sri.catastro.enabled:true}") private val enabled: Boolean,
    @Value("\${app.sri.catastro.base-url:https://srienlinea.sri.gob.ec}") baseUrl: String,
    @Value("\${app.sri.catastro.timeout-ms:6000}") timeoutMs: Long,
) : TaxpayerRegistryPort {
    private val log = LoggerFactory.getLogger(javaClass)
    private val http = WebClient.builder().baseUrl(baseUrl).build()
    private val timeout = Duration.ofMillis(timeoutMs)
    private val base = "/sri-catastro-sujeto-servicio-internet/rest"

    private suspend fun get(path: String, ruc: String): JsonNode? =
        http.get().uri("$base/$path", ruc).retrieve().bodyToMono(JsonNode::class.java).timeout(timeout).awaitSingleOrNull()

    override suspend fun find(ruc: String): RegistryResult {
        if (!enabled) return RegistryResult.Unavailable
        return try {
            val root = get("ConsolidadoContribuyente/obtenerPorNumerosRuc?&ruc={r}", ruc)?.takeIf { it.isArray && it.size() > 0 }?.get(0)
                ?: return RegistryResult.NotFound
            // El nombre de la ruta de establecimientos varía entre referencias; si ninguna responde se omiten.
            var establishments: JsonNode? = null
            for (op in listOf("consultarPorNumeroRuc", "consultaPorNumeroRuc")) {
                establishments = try { get("Establecimiento/$op?numeroRuc={r}", ruc) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
                if (establishments != null) break
            }
            SriCatastroJson.taxpayer(root, ruc, establishments)?.let { RegistryResult.Found(it) } ?: RegistryResult.Unavailable
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.warn("Catastro SRI no disponible: {}", e.javaClass.simpleName)
            RegistryResult.Unavailable
        }
    }
}

/** Traduce el JSON del catastro; tolera campos ausentes. */
object SriCatastroJson {
    private fun JsonNode.text(name: String): String? = path(name).takeIf { it.isString }?.asString()?.trim()?.takeIf { it.isNotEmpty() }
    private fun yesNo(s: String?): Boolean? = when (s?.uppercase()) { "SI", "S", "SÍ" -> true; "NO", "N" -> false; else -> null }

    fun taxpayer(root: JsonNode, ruc: String, establishments: JsonNode?): Taxpayer? {
        val name = root.text("razonSocial") ?: return null
        val list = establishments?.takeIf { it.isArray }?.let { a -> (0 until a.size()).map { a.get(it) } }.orEmpty().mapNotNull { e ->
            val code = e.text("numeroEstablecimiento") ?: return@mapNotNull null
            val state = e.text("estado")?.uppercase() ?: "ABIERTO"
            TaxpayerEstablishment(
                code.padStart(3, '0'), e.text("nombreFantasiaComercial"), e.text("direccionCompleta") ?: e.text("direccion"),
                state.startsWith("ABI") || state == "ACTIVO",
            )
        }
        return Taxpayer(
            ruc, name, root.text("estadoContribuyenteRuc"), root.text("tipoContribuyente"), root.text("regimen"), root.text("categoria"),
            root.text("actividadEconomicaPrincipal"), yesNo(root.text("obligadoLlevarContabilidad")), yesNo(root.text("agenteRetencion")),
            yesNo(root.text("contribuyenteEspecial")), list,
        )
    }
}
