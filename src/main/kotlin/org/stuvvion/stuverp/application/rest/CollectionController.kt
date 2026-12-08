package org.stuvvion.stuverp.application.rest

import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.*
import org.stuvvion.stuverp.core.service.collection.AgedDebt
import org.stuvvion.stuverp.core.service.collection.DebtAgingService
import java.math.BigDecimal
import java.util.UUID

@RestController
@RequestMapping("/api/v1/collection")
class CollectionController(
    private val agingService: DebtAgingService
) {

    @GetMapping("/aging")
    suspend fun getAgingReport(): ResponseEntity<List<AgedDebt>> {
        val report = agingService.calculateAgedReceivables()
        return ResponseEntity.ok(report)
    }

    @PostMapping("/remind/{clientId}")
    suspend fun sendReminder(
        @PathVariable clientId: UUID,
        @RequestParam clientName: String,
        @RequestParam amount: BigDecimal
    ): ResponseEntity<Map<String, String>> {
        val nuveiUrl = "https://checkout.nuvei.com/pay?token=XYZ"
        val waLink   = agingService.generateWhatsAppLink(clientName, amount, nuveiUrl)
        return ResponseEntity.ok(mapOf(
            "status"        to "success",
            "whatsappLink"  to waLink
        ))
    }
}