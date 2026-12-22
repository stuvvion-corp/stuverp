package org.stuvvion.stuverp.core.model.hr.onboarding

import java.time.Instant
import java.time.LocalDate
import java.util.UUID

enum class OnboardingCategory { DOCUMENTS, ACCESS, EQUIPMENT, TRAINING, INDUCTION, OTHER }

/** Quién ejecuta la tarea: RR. HH., el jefe directo o el propio colaborador. */
enum class OnboardingAssignee { HR, MANAGER, EMPLOYEE }

/** Tarea de plantilla; `dueDays` = días desde la fecha de ingreso (0..180). */
data class OnboardingItem(val title: String, val category: OnboardingCategory, val assignee: OnboardingAssignee, val dueDays: Int, val description: String? = null)

/** Plantilla de onboarding; `positionId` null = genérica (se usa si el cargo no tiene una propia). */
data class OnboardingTemplate(
    val id: UUID,
    val tenantId: UUID,
    val code: String,
    val name: String,
    val positionId: UUID?,
    val items: List<OnboardingItem>,
    val active: Boolean,
    val version: Long,
    val createdAt: Instant,
    val updatedAt: Instant,
)

enum class OnboardingStatus { ACTIVE, COMPLETED, CANCELLED }

data class OnboardingPlan(
    val id: UUID,
    val tenantId: UUID,
    val employeeId: UUID,
    val templateId: UUID?,
    val startDate: LocalDate,
    val status: OnboardingStatus,
    val startedBy: UUID,
    val completedAt: Instant?,
    val cancelReason: String?,
    val version: Long,
    val createdAt: Instant,
    val updatedAt: Instant,
)

data class OnboardingTask(
    val id: UUID,
    val tenantId: UUID,
    val planId: UUID,
    val employeeId: UUID,
    val title: String,
    val description: String?,
    val category: OnboardingCategory,
    val assignee: OnboardingAssignee,
    val dueDate: LocalDate,
    val done: Boolean,
    val notes: String?,
    val doneBy: UUID?,
    val doneAt: Instant?,
    val version: Long,
    val createdAt: Instant,
)
