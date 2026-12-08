package org.stuvvion.stuverp.infrastructure.persistence.adapters

import kotlinx.coroutines.flow.toList
import org.springframework.stereotype.Component
import org.stuvvion.stuverp.application.mapper.pos.PosMapper
import org.stuvvion.stuverp.core.model.pos.PosOrder
import org.stuvvion.stuverp.core.port.output.pos.PosOrderRepositoryPort
import org.stuvvion.stuverp.infrastructure.persistence.repository.pos.R2DBCPosOrderItemRepository
import org.stuvvion.stuverp.infrastructure.persistence.repository.pos.R2DBCPosOrderRepository
import java.util.UUID

@Component
class PosOrderPersistenceAdapter(
    private val orderRepo: R2DBCPosOrderRepository,
    private val itemRepo: R2DBCPosOrderItemRepository
) : PosOrderRepositoryPort {

    override suspend fun save(order: PosOrder): PosOrder {
        val savedOrder = orderRepo.save(PosMapper.toEntity(order))
        val savedItems = PosMapper.toItemEntities(order.copy(id = savedOrder.id))
            .map { itemRepo.save(it) }
        return PosMapper.toDomain(savedOrder, savedItems)
    }

    override suspend fun findBySessionId(sessionId: UUID): List<PosOrder> =
        orderRepo.findBySessionId(sessionId).toList().map { orderEntity ->
            val items = itemRepo.findByOrderId(orderEntity.id).toList()
            PosMapper.toDomain(orderEntity, items)
        }
}