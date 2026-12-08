package org.stuvvion.stuverp.application.dto.request.banking

import java.util.UUID

data class ReconcileConfirmRequest(
    val accountId: UUID,
    val transactionId: UUID
)