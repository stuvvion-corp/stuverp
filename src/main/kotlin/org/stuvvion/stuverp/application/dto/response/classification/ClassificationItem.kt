package org.stuvvion.stuverp.application.dto.response.classification

import org.stuvvion.stuverp.core.enums.status.OperationStatus

data class ClassificationItem(
    val input: ClassificationInput,
    val result: ClassificationResult,
    val status: OperationStatus
)