package org.stuvvion.stuverp.application.dto.request.organization

import org.stuvvion.stuverp.core.enums.status.EntityStatus

data class UpdateStatusRequest(
    val status: EntityStatus
)
