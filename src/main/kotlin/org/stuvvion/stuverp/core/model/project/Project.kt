package org.stuvvion.stuverp.core.model.project

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.util.UUID

enum class ProjectStatus { PLANNED, ACTIVE, ON_HOLD, CLOSED }
enum class TaskStatus { TODO, DOING, DONE }

data class Project(
    val id: UUID, val tenantId: UUID, val code: String, val name: String, val customerId: UUID?, val costCenterId: UUID?,
    val startDate: LocalDate, val endDate: LocalDate?, val budget: BigDecimal, val hourlyCost: BigDecimal, val status: ProjectStatus, val createdBy: UUID,
)
data class ProjectTask(val id: UUID, val projectId: UUID, val title: String, val dueDate: LocalDate?, val estimatedHours: BigDecimal, val status: TaskStatus, val loggedHours: BigDecimal = BigDecimal.ZERO)
data class TimeEntry(val id: UUID, val taskId: UUID, val userId: UUID, val date: LocalDate, val hours: BigDecimal, val note: String?)

/**
 * Costo del proyecto: horas registradas al costo por hora, más los gastos contables de su centro de costo.
 * [overdueTasks] cuenta tareas sin terminar con fecha pasada; [progress] es la parte de tareas terminadas (0 a 100).
 */
data class ProjectSummary(
    val hours: BigDecimal, val laborCost: BigDecimal, val accountingCost: BigDecimal, val totalCost: BigDecimal,
    val remainingBudget: BigDecimal, val progress: Int, val overdueTasks: Int,
)

object ProjectRules {
    fun summary(p: Project, tasks: List<ProjectTask>, accountingCost: BigDecimal, today: LocalDate): ProjectSummary {
        val hours = tasks.fold(BigDecimal.ZERO) { s, t -> s + t.loggedHours }
        val labor = (hours * p.hourlyCost).setScale(2, RoundingMode.HALF_UP)
        val ledger = accountingCost.setScale(2, RoundingMode.HALF_UP)
        val total = labor + ledger
        val progress = if (tasks.isEmpty()) 0 else tasks.count { it.status == TaskStatus.DONE } * 100 / tasks.size
        return ProjectSummary(hours, labor, ledger, total, p.budget - total, progress, tasks.count { it.status != TaskStatus.DONE && it.dueDate?.isBefore(today) == true })
    }
}
