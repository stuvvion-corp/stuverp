package org.stuvvion.stuverp.core.service.pos

import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.enums.status.PosSessionStatus
import org.stuvvion.stuverp.core.enums.type.PaymentType
import org.stuvvion.stuverp.core.model.pos.*
import org.stuvvion.stuverp.core.port.output.pos.PosOrderRepositoryPort
import org.stuvvion.stuverp.core.port.output.pos.PosSessionRepositoryPort
import org.stuvvion.stuverp.core.service.print.ThermalPrintService
import java.math.BigDecimal
import java.time.Instant
import java.util.*

@Service
class PosService(
    private val sessionRepo: PosSessionRepositoryPort,
    private val orderRepo: PosOrderRepositoryPort,
    private val printService: ThermalPrintService
) {
    private val logger = LoggerFactory.getLogger(PosService::class.java)

    suspend fun openSession(tenantId: UUID, cashierId: UUID, initialCash: BigDecimal): PosSession {
        logger.info("[POS] Opening session for Cashier $cashierId in Tenant $tenantId")
        val session = PosSession(tenantId = tenantId, cashierId = cashierId, initialCash = initialCash)
        return sessionRepo.save(session)
    }

    suspend fun processOrder(order: PosOrder): PosOrder {
        val session = sessionRepo.findById(order.sessionId)
            ?: throw IllegalArgumentException("POS session not found: ${order.sessionId}")
        if (session.status != PosSessionStatus.OPEN) {
            throw IllegalStateException("An order cannot be registered in a closed session: ${session.id}")
        }

        logger.info("[POS] Processing Order ${order.id} for amount ${order.totalAmount}")
        val saved = orderRepo.save(order.copy(isSyncPending = false))

        printService.generateTicketHeader("MY BUSINESS CORP", "1712345678001")

        return saved
    }

    suspend fun closeSession(sessionId: UUID, reportedCash: BigDecimal): PosSession {
        val session = sessionRepo.findById(sessionId)
            ?: throw IllegalArgumentException("POS session not found: $sessionId")
        if (session.status != PosSessionStatus.OPEN) {
            throw IllegalStateException("The session $sessionId is already closed")
        }

        val orders = orderRepo.findBySessionId(sessionId)
        val cashCollected = orders
            .filter { it.payment.type == PaymentType.CASH }
            .sumOf { it.payment.amountPaid - it.payment.changeAmount }

        val expectedCash = session.initialCash + cashCollected
        val discrepancy = reportedCash - expectedCash

        logger.info("[POS] Closing session $sessionId. Expected: $expectedCash, Reported: $reportedCash, Discrepancy: $discrepancy")

        val closed = session.copy(
            closedAt = Instant.now(),
            expectedCash = expectedCash,
            reportedCash = reportedCash,
            discrepancy = discrepancy,
            status = PosSessionStatus.CLOSED
        )
        return sessionRepo.save(closed)
    }
}