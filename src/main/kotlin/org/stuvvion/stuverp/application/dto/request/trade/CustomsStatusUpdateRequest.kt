package org.stuvvion.stuverp.application.dto.request.trade

import org.stuvvion.stuverp.core.enums.status.CustomsStatus


data class CustomsStatusUpdateRequest(
    val declarationNumber: String,
    val newStatus: CustomsStatus,
    val observation: String? = null
)