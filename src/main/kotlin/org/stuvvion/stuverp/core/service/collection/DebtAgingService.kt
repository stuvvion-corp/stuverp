package org.stuvvion.stuverp.core.service.collection

import kotlinx.coroutines.reactor.awaitSingleOrNull
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.stereotype.Service
import java.math.BigDecimal
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

@Service
class DebtAgingService(
    @Qualifier("readDatabaseClient")
    private val readDatabaseClient: DatabaseClient
) {
    private val logger = LoggerFactory.getLogger(DebtAgingService::class.java)

    /**
     * Calcula la cartera vencida agrupada por cliente desde la DB del tenant activo.
     * Usa DATE_TRUNC y AGE de PostgreSQL para los tramos de antigüedad.
     */
    suspend fun calculateAgedReceivables(): List<AgedDebt> {
        logger.info("[COLLECTION] Calculating aged receivables")
        return readDatabaseClient.sql(
            """
            SELECT
                customer_id                                         AS client_id,
                MAX(customer_name)                                  AS client_name,
                COALESCE(SUM(total) FILTER (
                    WHERE EXTRACT(DAY FROM NOW() - created_at) <= 30
                    AND status NOT IN ('CANCELLED', 'AUTHORIZED')
                ), 0)                                               AS balance_30,
                COALESCE(SUM(total) FILTER (
                    WHERE EXTRACT(DAY FROM NOW() - created_at) BETWEEN 31 AND 60
                    AND status NOT IN ('CANCELLED', 'AUTHORIZED')
                ), 0)                                               AS balance_60,
                COALESCE(SUM(total) FILTER (
                    WHERE EXTRACT(DAY FROM NOW() - created_at) BETWEEN 61 AND 90
                    AND status NOT IN ('CANCELLED', 'AUTHORIZED')
                ), 0)                                               AS balance_90,
                COALESCE(SUM(total) FILTER (
                    WHERE EXTRACT(DAY FROM NOW() - created_at) > 90
                    AND status NOT IN ('CANCELLED', 'AUTHORIZED')
                ), 0)                                               AS balance_plus_90,
                COALESCE(SUM(total) FILTER (
                    WHERE status NOT IN ('CANCELLED', 'AUTHORIZED')
                ), 0)                                               AS total_balance
            FROM invoices
            GROUP BY customer_id
            HAVING SUM(total) FILTER (
                WHERE status NOT IN ('CANCELLED', 'AUTHORIZED')
            ) > 0
            ORDER BY total_balance DESC
            """
        )
            .map { row, _ ->
                AgedDebt(
                    clientId      = java.util.UUID.fromString(row.get("client_id", String::class.java)!!),
                    clientName    = row.get("client_name", String::class.java)!!,
                    balance30     = row.get("balance_30", BigDecimal::class.java) ?: BigDecimal.ZERO,
                    balance60     = row.get("balance_60", BigDecimal::class.java) ?: BigDecimal.ZERO,
                    balance90     = row.get("balance_90", BigDecimal::class.java) ?: BigDecimal.ZERO,
                    balancePlus90 = row.get("balance_plus_90", BigDecimal::class.java) ?: BigDecimal.ZERO,
                    totalBalance  = row.get("total_balance", BigDecimal::class.java) ?: BigDecimal.ZERO
                )
            }
            .all()
            .collectList()
            .awaitSingleOrNull() ?: emptyList()
    }

    fun generateWhatsAppLink(clientName: String, amount: BigDecimal, paymentUrl: String): String {
        val message = "Dear $clientName, has an outstanding balance of $amount. " +
                "You can make your payment here: $paymentUrl"
        val encoded = URLEncoder.encode(message, StandardCharsets.UTF_8)
        return "https://wa.me/?text=$encoded"
    }
}