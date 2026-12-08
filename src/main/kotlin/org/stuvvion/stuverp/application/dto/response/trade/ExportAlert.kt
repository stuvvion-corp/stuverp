package org.stuvvion.stuverp.application.dto.response.trade

import org.stuvvion.stuverp.core.enums.status.SeverityStatus
import org.stuvvion.stuverp.core.enums.type.AlertType

data class ExportAlert(
    val type: AlertType,
    val severity: SeverityStatus,
    val message: String,
    val actionRequired: Boolean,
    val suggestedAction: String? = null
)