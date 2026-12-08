package org.stuvvion.stuverp.application.mapper.operations

import org.stuvvion.stuverp.core.model.procurement.VendorQuote
import org.stuvvion.stuverp.infrastructure.persistence.entity.operations.VendorQuoteEntity

object VendorQuoteMapper {

    fun VendorQuoteEntity.toDomain(): VendorQuote = VendorQuote(
        id = this.id,
        tenantId = this.tenantId,
        rfqId = this.rfqId,
        vendorId = this.vendorId,
        amount = this.amount,
        deliveryDays = this.deliveryDays,
        isSelected = this.isSelected
    )

    fun VendorQuote.toEntity(): VendorQuoteEntity = VendorQuoteEntity(
        id = this.id,
        tenantId = this.tenantId,
        rfqId = this.rfqId,
        vendorId = this.vendorId,
        amount = this.amount,
        deliveryDays = this.deliveryDays,
        isSelected = this.isSelected
    )
}