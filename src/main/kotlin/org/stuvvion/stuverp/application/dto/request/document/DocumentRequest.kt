package org.stuvvion.stuverp.application.dto.request.document

import org.stuvvion.stuverp.core.enums.type.DocumentType
import org.stuvvion.stuverp.core.enums.type.FileType

data class DocumentRequest(
    val fileBytes: ByteArray,
    val fileType: FileType,
    val documentType: DocumentType,
    val country: String
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is DocumentRequest) return false
        if (!fileBytes.contentEquals(other.fileBytes)) return false
        if (fileType != other.fileType) return false
        if (documentType != other.documentType) return false
        if (country != other.country) return false

        return true
    }

    override fun hashCode(): Int {
        var result = fileBytes.contentHashCode()
        result = 31 * result + fileType.hashCode()
        result = 31 * result + documentType.hashCode()
        result = 31 * result + country.hashCode()
        return result
    }
}
