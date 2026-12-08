package org.stuvvion.stuverp.core.model.auth

import java.time.Instant
import java.util.UUID

data class AccessContext(

    val organizationId: UUID?,
    val branchId: UUID?,
    val time: Instant = Instant.now()
)