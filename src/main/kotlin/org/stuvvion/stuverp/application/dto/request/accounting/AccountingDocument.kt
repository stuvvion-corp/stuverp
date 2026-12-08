package org.stuvvion.stuverp.application.dto.request.accounting

import org.stuvvion.stuverp.core.enums.type.FileType

data class AccountingDocument(
    val fileBytes: ByteArray,
    val fileType: org.stuvvion.stuverp.core.enums.type.FileType,
    val documentType: String
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is AccountingDocument) return false
        if (!fileBytes.contentEquals(other.fileBytes)) return false
        if (fileType != other.fileType) return false
        if (documentType != other.documentType) return false
        return true
    }

    override fun hashCode(): Int {
        var result = fileBytes.contentHashCode()
        result = 31 * result + fileType.hashCode()
        result = 31 * result + documentType.hashCode()
        return result
    }
}
