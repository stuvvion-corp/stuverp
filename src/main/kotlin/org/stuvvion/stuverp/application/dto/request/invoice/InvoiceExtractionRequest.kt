package org.stuvvion.stuverp.application.dto.request.invoice

import org.stuvvion.stuverp.application.dto.response.accounting.AccountingPattern
import org.stuvvion.stuverp.core.enums.type.DocumentType

data class InvoiceExtractionRequest(
    val imageData: ByteArray,
    val documentType: DocumentType,
    val historicalPatterns: List<AccountingPattern> = emptyList()
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other == null || this::class != other::class) return false
        other as InvoiceExtractionRequest
        if (!imageData.contentEquals(other.imageData)) return false
        if (documentType != other.documentType) return false
        if (historicalPatterns != other.historicalPatterns) return false
        return true
    }

    override fun hashCode(): Int {
        var result = imageData.contentHashCode()
        result = 31 * result + documentType.hashCode()
        result = 31 * result + historicalPatterns.hashCode()
        return result
    }
}
