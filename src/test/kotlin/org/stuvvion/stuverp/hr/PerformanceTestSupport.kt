package org.stuvvion.stuverp.hr

import org.stuvvion.stuverp.core.model.hr.performance.*
import org.stuvvion.stuverp.core.port.output.hr.HrPerformanceRepositoryPort
import java.util.UUID

class InMemoryPerformance : HrPerformanceRepositoryPort {
    val cycles = linkedMapOf<UUID, ReviewCycle>()
    val kpis = linkedMapOf<UUID, Kpi>()
    val goals = linkedMapOf<UUID, Goal>()
    val reviews = linkedMapOf<UUID, PerformanceReview>()
    val responses = linkedMapOf<UUID, ReviewResponse>()
    val plans = linkedMapOf<UUID, ImprovementPlan>()
    val actions = linkedMapOf<UUID, ImprovementAction>()

    private fun <T> upd(map: MutableMap<UUID, T>, id: UUID, version: (T) -> Long, expected: Long, next: T): T? {
        if (map[id]?.let(version) != expected) return null
        map[id] = next; return next
    }

    override suspend fun findCycle(tenantId: UUID, id: UUID) = cycles[id]?.takeIf { it.tenantId == tenantId }
    override suspend fun listCycles(tenantId: UUID) = cycles.values.filter { it.tenantId == tenantId }
    override suspend fun insertCycle(c: ReviewCycle) { cycles[c.id] = c }
    override suspend fun updateCycle(c: ReviewCycle, expectedVersion: Long) = upd(cycles, c.id, { it.version }, expectedVersion, c.copy(version = expectedVersion + 1))

    override suspend fun findKpi(tenantId: UUID, id: UUID) = kpis[id]?.takeIf { it.tenantId == tenantId }
    override suspend fun kpisByPosition(tenantId: UUID, positionId: UUID, includeInactive: Boolean) =
        kpis.values.filter { it.tenantId == tenantId && it.positionId == positionId && (includeInactive || it.active) }
    override suspend fun kpiCodeExists(tenantId: UUID, positionId: UUID, code: String) = kpis.values.any { it.tenantId == tenantId && it.positionId == positionId && it.code == code }
    override suspend fun insertKpi(k: Kpi) { kpis[k.id] = k }
    override suspend fun setKpiActive(tenantId: UUID, id: UUID, active: Boolean) { kpis[id] = kpis[id]!!.copy(active = active) }

    override suspend fun findGoal(tenantId: UUID, id: UUID) = goals[id]?.takeIf { it.tenantId == tenantId }
    override suspend fun goalsByEmployee(tenantId: UUID, cycleId: UUID, employeeId: UUID) = goals.values.filter { it.tenantId == tenantId && it.cycleId == cycleId && it.employeeId == employeeId }
    override suspend fun goalsByUnit(tenantId: UUID, cycleId: UUID, orgUnitId: UUID) = goals.values.filter { it.tenantId == tenantId && it.cycleId == cycleId && it.orgUnitId == orgUnitId }
    override suspend fun insertGoal(g: Goal) { goals[g.id] = g }
    override suspend fun updateGoal(g: Goal, expectedVersion: Long) = upd(goals, g.id, { it.version }, expectedVersion, g.copy(version = expectedVersion + 1))

    override suspend fun findReview(tenantId: UUID, id: UUID) = reviews[id]?.takeIf { it.tenantId == tenantId }
    override suspend fun findReview(tenantId: UUID, cycleId: UUID, employeeId: UUID) = reviews.values.firstOrNull { it.tenantId == tenantId && it.cycleId == cycleId && it.employeeId == employeeId }
    override suspend fun reviewsByCycle(tenantId: UUID, cycleId: UUID) = reviews.values.filter { it.tenantId == tenantId && it.cycleId == cycleId }
    override suspend fun reviewsByEmployee(tenantId: UUID, employeeId: UUID) = reviews.values.filter { it.tenantId == tenantId && it.employeeId == employeeId }
    override suspend fun insertReview(r: PerformanceReview) { reviews[r.id] = r }
    override suspend fun updateReview(r: PerformanceReview, expectedVersion: Long) = upd(reviews, r.id, { it.version }, expectedVersion, r.copy(version = expectedVersion + 1))

    override suspend fun findResponse(tenantId: UUID, id: UUID) = responses[id]?.takeIf { it.tenantId == tenantId }
    override suspend fun responsesByReview(tenantId: UUID, reviewId: UUID) = responses.values.filter { it.tenantId == tenantId && it.reviewId == reviewId }
    override suspend fun pendingByReviewer(tenantId: UUID, reviewerId: UUID) = responses.values.filter { it.tenantId == tenantId && it.reviewerId == reviewerId && it.status == ResponseStatus.PENDING }
    override suspend fun insertResponse(r: ReviewResponse) { responses[r.id] = r }
    override suspend fun updateResponse(r: ReviewResponse) { responses[r.id] = r }

    override suspend fun findPlan(tenantId: UUID, id: UUID) = plans[id]?.takeIf { it.tenantId == tenantId }
    override suspend fun plansByEmployee(tenantId: UUID, employeeId: UUID) = plans.values.filter { it.tenantId == tenantId && it.employeeId == employeeId }
    override suspend fun insertPlan(p: ImprovementPlan) { plans[p.id] = p }
    override suspend fun updatePlan(p: ImprovementPlan, expectedVersion: Long) = upd(plans, p.id, { it.version }, expectedVersion, p.copy(version = expectedVersion + 1))
    override suspend fun actions(tenantId: UUID, planId: UUID) = actions.values.filter { it.tenantId == tenantId && it.planId == planId }
    override suspend fun insertAction(a: ImprovementAction) { actions[a.id] = a }
    override suspend fun updateAction(a: ImprovementAction) { actions[a.id] = a }
}
