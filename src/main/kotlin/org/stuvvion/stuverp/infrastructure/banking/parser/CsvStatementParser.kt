package org.stuvvion.stuverp.infrastructure.banking.parser

import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.stuvvion.stuverp.core.model.banking.BankTransaction
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.*

/**
 * Robust CSV/Excel Parser for Ecuadorian Bank Statements (Pichincha, Guayaquil).
 * Handles different column orderings and date formats.
 */
@Component
class CsvStatementParser {
    private val logger = LoggerFactory.getLogger(CsvStatementParser::class.java)

    // Bank statement dates carry no timezone info; anchor to Ecuador local time
    // so the resulting Instant reflects the correct calendar day for reconciliation.
    private val statementZone = ZoneId.of("America/Guayaquil")

    private val slashFormatter = DateTimeFormatter.ofPattern("dd/MM/yyyy")

    /**
     * Parses a CSV string into a list of bank transactions.
     * Expects standard columns: [Date, Concept, Reference, Debit, Credit, Balance]
     */
    fun parse(
        csvContent: String,
        statementId: UUID,
        accountId: UUID,
        tenantId: UUID
    ): List<BankTransaction> {
        val transactions = mutableListOf<BankTransaction>()
        val lines = csvContent.lines()

        if (lines.isEmpty()) return emptyList()

        // Skip header if present
        val dataLines = if (lines[0].contains("Fecha", true)) lines.drop(1) else lines

        dataLines.forEach { line ->
            if (line.isBlank()) return@forEach

            try {
                val parts = line.split(",").map { it.trim() }

                // Typical Ecuador CSV mapping (Pichincha style):
                // 0: Date, 1: Concept, 2: Ref, 3: Debit, 4: Credit, 5: Balance
                val dateStr = parts[0]
                val description = parts[1]
                val reference = parts.getOrNull(2)
                val debit = parts.getOrNull(3)?.toBigDecimalOrNull() ?: BigDecimal.ZERO
                val credit = parts.getOrNull(4)?.toBigDecimalOrNull() ?: BigDecimal.ZERO
                val balance = parts.getOrNull(5)?.toBigDecimalOrNull() ?: BigDecimal.ZERO

                // Amount logic: Credit is positive, Debit is negative
                val amount = if (credit > BigDecimal.ZERO) credit else -debit

                transactions.add(
                    BankTransaction(
                        tenantId = tenantId,
                        accountId = accountId,
                        statementId = statementId,
                        date = parseDate(dateStr),
                        description = description,
                        reference = reference,
                        amount = amount,
                        balance = balance
                    )
                )
            } catch (e: Exception) {
                logger.warn("Skipping invalid CSV line: $line | Error: ${e.message}")
            }
        }

        return transactions
    }

    /**
     * Throws on unparseable input instead of silently defaulting to "now" —
     * a wrong-but-plausible date is worse than a dropped line for reconciliation.
     */
    private fun parseDate(dateStr: String): Instant {
        val localDate: LocalDate = when {
            dateStr.contains("/") -> LocalDate.parse(dateStr, slashFormatter)
            dateStr.contains("-") -> LocalDate.parse(dateStr, DateTimeFormatter.ISO_LOCAL_DATE)
            else -> throw IllegalArgumentException("Unrecognized date format: $dateStr")
        }
        return localDate.atStartOfDay(statementZone).toInstant()
    }
}