package org.stuvvion.stuverp.application.dto.hr

import org.stuvvion.stuverp.core.model.hr.onboarding.OnboardingItem
import org.stuvvion.stuverp.core.service.hr.onboarding.OnboardingTemplateCommand
import org.stuvvion.stuverp.core.service.hr.onboarding.OnboardingView
import java.time.LocalDate
import java.util.UUID

data class OnboardingTemplateRequest(
    val code: String,
    val name: String,
    val positionId: UUID? = null,
    val items: List<OnboardingItem>,
    val active: Boolean = true,
    val version: Long? = null,
) {
    fun toCommand() = OnboardingTemplateCommand(code, name, positionId, items)
}

data class StartOnboardingRequest(val templateId: UUID? = null, val startDate: LocalDate? = null)
data class CompleteOnboardingTaskRequest(val version: Long, val notes: String? = null)

data class OnboardingViewResponse(val plan: Any, val tasks: List<Any>, val total: Int, val done: Int, val progressPct: Int, val overdue: Int) {
    companion object {
        fun of(v: OnboardingView, today: LocalDate) = OnboardingViewResponse(v.plan, v.tasks, v.total, v.done, v.progressPct, v.overdue(today))
    }
}
