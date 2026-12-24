package org.stuvvion.stuverp.core.model.crm

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

enum class Stage(val probability: Int) {
    NEW(10), QUALIFIED(30), PROPOSAL(60), WON(100), LOST(0);
    val closed get() = this == WON || this == LOST
}
enum class ActivityType { CALL, EMAIL, MEETING, TASK, NOTE }

data class Opportunity(
    val id: UUID, val tenantId: UUID, val title: String, val customerId: UUID?, val contactName: String?, val contactEmail: String?, val contactPhone: String?,
    val stage: Stage, val amount: BigDecimal, val expectedClose: LocalDate?, val lostReason: String?, val orderId: UUID?, val createdBy: UUID,
)
data class Activity(val id: UUID, val opportunityId: UUID, val type: ActivityType, val note: String, val dueDate: LocalDate?, val doneAt: Instant?, val createdBy: UUID)
data class StageTotal(val stage: Stage, val count: Int, val amount: BigDecimal, val weighted: BigDecimal)
/** Oportunidad abierta que pide atención: actividad vencida (o de hoy) o ninguna programada. */
data class FollowUp(val opportunity: Opportunity, val nextDue: LocalDate?, val reason: String)

object CrmRules {
    fun pipeline(all: List<Opportunity>): List<StageTotal> = Stage.entries.map { s ->
        val amount = all.filter { it.stage == s }.fold(BigDecimal.ZERO.setScale(2)) { a, o -> a + o.amount }
        StageTotal(s, all.count { it.stage == s }, amount, amount.multiply(BigDecimal(s.probability)).divide(BigDecimal(100), 2, RoundingMode.HALF_UP))
    }

    fun followUps(all: List<Opportunity>, pending: List<Activity>, today: LocalDate): List<FollowUp> {
        val byOpportunity = pending.groupBy { it.opportunityId }
        return all.filterNot { it.stage.closed }.mapNotNull { o ->
            val activities = byOpportunity[o.id].orEmpty()
            val next = activities.mapNotNull { it.dueDate }.minOrNull()
            when {
                activities.isEmpty() -> FollowUp(o, null, "SIN_SEGUIMIENTO")
                next != null && !next.isAfter(today) -> FollowUp(o, next, if (next.isBefore(today)) "VENCIDA" else "HOY")
                else -> null
            }
        }.sortedWith(compareBy(nullsLast<LocalDate>()) { f: FollowUp -> f.nextDue }.thenByDescending { it.opportunity.amount })
    }
}
