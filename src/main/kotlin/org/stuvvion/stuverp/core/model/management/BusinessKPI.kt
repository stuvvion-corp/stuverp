package org.stuvvion.stuverp.core.model.management

import java.math.BigDecimal
import java.time.Instant
import java.util.UUID

data class BusinessKPI(
    val id: UUID = UUID.randomUUID(),
    val name: String,
    val value: BigDecimal,
    val measuredAt: Instant = Instant.now()
)