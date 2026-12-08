package org.stuvvion.stuverp.application.dto.request.document

import org.stuvvion.stuverp.core.enums.type.FileType

data class OcrRequest(
    val fileBytes: ByteArray,
    val fileType: FileType,
    val language: String = "spa",
    val detectOrientation: Boolean = true
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is OcrRequest) return false
        if (!fileBytes.contentEquals(other.fileBytes)) return false
        if (fileType != other.fileType) return false
        return true
    }

    override fun hashCode(): Int {
        var result = fileBytes.contentHashCode()
        result = 31 * result + fileType.hashCode()
        return result
    }
}
