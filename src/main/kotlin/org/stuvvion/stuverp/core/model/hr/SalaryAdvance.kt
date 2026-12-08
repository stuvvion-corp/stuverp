package org.stuvvion.stuverp.core.model.hr

import java.math.BigDecimal
import java.time.Instant
import java.util.UUID

data class SalaryAdvance(
    val id: UUID = UUID.randomUUID(),
    val employeeId: UUID,
    val amount: BigDecimal,
    val date: Instant = Instant.now(),
    val isApproved: Boolean = false,
    val authorizedBy: UUID? = null
)