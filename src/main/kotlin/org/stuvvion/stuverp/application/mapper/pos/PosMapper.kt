package org.stuvvion.stuverp.application.mapper.pos

import org.stuvvion.stuverp.core.enums.status.PosSessionStatus
import org.stuvvion.stuverp.core.enums.type.PaymentType
import org.stuvvion.stuverp.core.model.pos.PosOrder
import org.stuvvion.stuverp.core.model.pos.PosOrderItem
import org.stuvvion.stuverp.core.model.pos.PosOrderPayment
import org.stuvvion.stuverp.core.model.pos.PosSession
import org.stuvvion.stuverp.infrastructure.persistence.entity.pos.PosOrderEntity
import org.stuvvion.stuverp.infrastructure.persistence.entity.pos.PosOrderItemEntity
import org.stuvvion.stuverp.infrastructure.persistence.entity.pos.PosSessionEntity

object PosMapper {

    fun toEntity(session: PosSession): PosSessionEntity = PosSessionEntity(
        id = session.id,
        tenantId = session.tenantId,
        cashierId = session.cashierId,
        openedAt = session.openedAt,
        closedAt = session.closedAt,
        initialCash = session.initialCash,
        expectedCash = session.expectedCash,
        reportedCash = session.reportedCash,
        discrepancy = session.discrepancy,
        status = session.status.name
    )

    fun toDomain(entity: PosSessionEntity): PosSession = PosSession(
        id = entity.id,
        tenantId = entity.tenantId,
        cashierId = entity.cashierId,
        openedAt = entity.openedAt,
        closedAt = entity.closedAt,
        initialCash = entity.initialCash,
        expectedCash = entity.expectedCash,
        reportedCash = entity.reportedCash,
        discrepancy = entity.discrepancy,
        status = PosSessionStatus.valueOf(entity.status)
    )

    fun toEntity(order: PosOrder): PosOrderEntity = PosOrderEntity(
        id = order.id,
        sessionId = order.sessionId,
        totalAmount = order.totalAmount,
        discountAmount = order.discountAmount,
        paymentType = order.payment.type.name,
        amountPaid = order.payment.amountPaid,
        changeAmount = order.payment.changeAmount,
        timestamp = order.timestamp,
        isSyncPending = order.isSyncPending
    )

    fun toItemEntities(order: PosOrder): List<PosOrderItemEntity> = order.items.map {
        PosOrderItemEntity(
            orderId = order.id,
            productId = it.productId,
            quantity = it.quantity,
            unitPrice = it.unitPrice,
            taxAmount = it.taxAmount
        )
    }

    fun toDomain(entity: PosOrderEntity, items: List<PosOrderItemEntity>): PosOrder = PosOrder(
        id = entity.id,
        sessionId = entity.sessionId,
        totalAmount = entity.totalAmount,
        discountAmount = entity.discountAmount,
        items = items.map {
            PosOrderItem(
                productId = it.productId,
                quantity = it.quantity,
                unitPrice = it.unitPrice,
                taxAmount = it.taxAmount
            )
        },
        payment = PosOrderPayment(
            type = PaymentType.valueOf(entity.paymentType),
            amountPaid = entity.amountPaid,
            changeAmount = entity.changeAmount
        ),
        timestamp = entity.timestamp,
        isSyncPending = entity.isSyncPending
    )
}