package org.stuvvion.stuverp.application.dto.response.document.batch

import org.stuvvion.stuverp.core.enums.type.FileType

data class ProcessingError(
    val fileIndex: Int,
    val error: String,
    val fileType: FileType
)