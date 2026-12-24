package org.stuvvion.stuverp.core.model.quality

import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

enum class NonConformityStatus { OPEN, CLOSED }

data class Check(val name: String, val passed: Boolean, val note: String? = null)
data class Inspection(
    val id: UUID, val tenantId: UUID, val itemId: UUID, val lotId: UUID?, val reference: String, val quantity: BigDecimal, val date: LocalDate,
    val passed: Boolean, val inspectedBy: UUID, val checks: List<Check>,
)
data class NonConformity(
    val id: UUID, val tenantId: UUID, val inspectionId: UUID, val itemId: UUID, val lotId: UUID?, val description: String,
    val status: NonConformityStatus, val correctiveAction: String?, val createdBy: UUID, val closedBy: UUID?,
)
