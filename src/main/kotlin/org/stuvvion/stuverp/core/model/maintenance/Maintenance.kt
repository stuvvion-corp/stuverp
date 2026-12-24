package org.stuvvion.stuverp.core.model.maintenance

import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

enum class WorkType { PREVENTIVE, CORRECTIVE }
enum class WorkStatus { OPEN, DONE, CANCELLED }

data class Equipment(val id: UUID, val tenantId: UUID, val code: String, val name: String, val location: String?)
data class MaintenancePlan(val id: UUID, val equipmentId: UUID, val title: String, val everyDays: Int, val nextDue: LocalDate)
data class WorkOrder(
    val id: UUID, val tenantId: UUID, val number: Long, val equipmentId: UUID, val planId: UUID?, val type: WorkType, val description: String,
    val dueDate: LocalDate, val status: WorkStatus, val doneDate: LocalDate?, val partsCost: BigDecimal, val laborCost: BigDecimal, val notes: String?,
)
