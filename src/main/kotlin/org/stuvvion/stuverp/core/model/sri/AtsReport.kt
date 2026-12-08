package org.stuvvion.stuverp.core.model.sri

import java.time.Instant
import java.util.UUID

data class AtsReport(
    val id: UUID = UUID.randomUUID(),
    val period: String,
    val xmlContent: String,
    val createdAt: Instant = Instant.now()
)