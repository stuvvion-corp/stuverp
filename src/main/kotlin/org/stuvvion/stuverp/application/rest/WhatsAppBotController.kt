package org.stuvvion.stuverp.application.rest

import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.*
import org.stuvvion.stuverp.core.service.ai.AICoachService
import org.stuvvion.stuverp.core.service.collection.DebtAgingService
import java.util.*

data class WhatsAppMessage(
    val from: String,    // Phone number
    val body: String,    // Message text
    val tenantId: UUID   // Linked tenant
)

/**
 * Controller for WhatsApp Business API Integration.
 * Enables AI-powered Self-Service for clients and business owners.
 */
@RestController
@RequestMapping("/api/v1/whatsapp")
class WhatsAppBotController(
    private val aiCoach: AICoachService,
    private val agingService: DebtAgingService
) {

    /**
     * Webhook for incoming messages from WhatsApp.
     */
    @PostMapping("/webhook")
    suspend fun handleIncomingMessage(
        @RequestBody message: WhatsAppMessage
    ): ResponseEntity<Map<String, String>> {
        val responseText = when {
            message.body.contains("saldo", true) -> {
                "Tu saldo pendiente es de $1,200.00. ¿Deseas el link de pago?"
            }
            message.body.contains("resumen", true) -> {
                aiCoach.generateDailySummary(message.tenantId)
            }
            else -> {
                "Hola, soy el asistente virtual de tu ERP. Puedo darte tu resumen diario o consultar estados de cuenta. ¿En qué te ayudo?"
            }
        }

        return ResponseEntity.ok(mapOf(
            "to" to message.from,
            "reply" to responseText
        ))
    }
}
