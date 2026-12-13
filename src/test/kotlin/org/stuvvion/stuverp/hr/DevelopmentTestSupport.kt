package org.stuvvion.stuverp.hr

import org.stuvvion.stuverp.core.model.hr.development.*
import org.stuvvion.stuverp.core.port.output.hr.HrDevelopmentRepositoryPort
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

class InMemoryDevelopment : HrDevelopmentRepositoryPort {
    val reqs = mutableMapOf<Pair<UUID, UUID>, List<PositionRequirement>>()
    val courses = linkedMapOf<UUID, TrainingCourse>()
    val sessions = linkedMapOf<UUID, TrainingSession>()
    val enrollments = linkedMapOf<UUID, TrainingEnrollment>()
    val paths = linkedMapOf<UUID, CareerPath>()
    val plans = linkedMapOf<UUID, CareerPlan>()
    val succession = linkedMapOf<UUID, SuccessionPlan>()
    val candidates = linkedMapOf<UUID, SuccessionCandidate>()

    private fun <T> upd(map: MutableMap<UUID, T>, id: UUID, version: (T) -> Long, expected: Long, next: T): T? {
        if (map[id]?.let(version) != expected) return null
        map[id] = next; return next
    }

    override suspend fun requirements(tenantId: UUID, positionId: UUID) = reqs[tenantId to positionId].orEmpty()
    override suspend fun replaceRequirements(tenantId: UUID, positionId: UUID, requirements: List<PositionRequirement>) { reqs[tenantId to positionId] = requirements }

    override suspend fun findCourse(tenantId: UUID, id: UUID) = courses[id]?.takeIf { it.tenantId == tenantId }
    override suspend fun listCourses(tenantId: UUID, includeInactive: Boolean) = courses.values.filter { it.tenantId == tenantId && (includeInactive || it.active) }
    override suspend fun courseCodeExists(tenantId: UUID, code: String, excludeId: UUID?) = courses.values.any { it.tenantId == tenantId && it.code == code && it.id != excludeId }
    override suspend fun insertCourse(c: TrainingCourse) { courses[c.id] = c }
    override suspend fun updateCourse(c: TrainingCourse, expectedVersion: Long) = upd(courses, c.id, { it.version }, expectedVersion, c.copy(version = expectedVersion + 1))

    override suspend fun findSession(tenantId: UUID, id: UUID) = sessions[id]?.takeIf { it.tenantId == tenantId }
    override suspend fun sessions(tenantId: UUID, courseId: UUID?, status: SessionStatus?) =
        sessions.values.filter { it.tenantId == tenantId && (courseId == null || it.courseId == courseId) && (status == null || it.status == status) }
    override suspend fun insertSession(s: TrainingSession) { sessions[s.id] = s }
    override suspend fun updateSession(s: TrainingSession, expectedVersion: Long) = upd(sessions, s.id, { it.version }, expectedVersion, s.copy(version = expectedVersion + 1))

    override suspend fun findEnrollment(tenantId: UUID, id: UUID) = enrollments[id]?.takeIf { it.tenantId == tenantId }
    override suspend fun enrollmentsBySession(tenantId: UUID, sessionId: UUID) = enrollments.values.filter { it.tenantId == tenantId && it.sessionId == sessionId }
    override suspend fun enrollmentsByEmployee(tenantId: UUID, employeeId: UUID) = enrollments.values.filter { it.tenantId == tenantId && it.employeeId == employeeId }
    override suspend fun pendingEnrollments(tenantId: UUID) = enrollments.values.filter { it.tenantId == tenantId && it.status == EnrollmentStatus.REQUESTED }
    override suspend fun insertEnrollment(e: TrainingEnrollment) { enrollments[e.id] = e }
    override suspend fun updateEnrollment(e: TrainingEnrollment, expectedVersion: Long) = upd(enrollments, e.id, { it.version }, expectedVersion, e.copy(version = expectedVersion + 1))
    override suspend fun trainingHours(tenantId: UUID, from: LocalDate, to: LocalDate): Map<UUID, BigDecimal> =
        enrollments.values.filter { it.tenantId == tenantId && it.status == EnrollmentStatus.PASSED }
            .mapNotNull { e -> sessions[e.sessionId]?.takeIf { !it.endDate.isBefore(from) && !it.endDate.isAfter(to) }?.let { e.employeeId to courses[it.courseId]!!.hours } }
            .groupBy({ it.first }, { it.second }).mapValues { it.value.reduce(BigDecimal::add) }

    override suspend fun findPath(tenantId: UUID, id: UUID) = paths[id]?.takeIf { it.tenantId == tenantId }
    override suspend fun listPaths(tenantId: UUID, includeInactive: Boolean) = paths.values.filter { it.tenantId == tenantId && (includeInactive || it.active) }
    override suspend fun insertPath(p: CareerPath) { paths[p.id] = p }
    override suspend fun updatePath(p: CareerPath, expectedVersion: Long) = upd(paths, p.id, { it.version }, expectedVersion, p.copy(version = expectedVersion + 1))

    override suspend fun findCareerPlan(tenantId: UUID, id: UUID) = plans[id]?.takeIf { it.tenantId == tenantId }
    override suspend fun careerPlansByEmployee(tenantId: UUID, employeeId: UUID) = plans.values.filter { it.tenantId == tenantId && it.employeeId == employeeId }
    override suspend fun insertCareerPlan(p: CareerPlan) { plans[p.id] = p }
    override suspend fun updateCareerPlan(p: CareerPlan, expectedVersion: Long) = upd(plans, p.id, { it.version }, expectedVersion, p.copy(version = expectedVersion + 1))

    override suspend fun findSuccession(tenantId: UUID, id: UUID) = succession[id]?.takeIf { it.tenantId == tenantId }
    override suspend fun listSuccession(tenantId: UUID, status: SuccessionStatus?) = succession.values.filter { it.tenantId == tenantId && (status == null || it.status == status) }
    override suspend fun activeSuccessionFor(tenantId: UUID, positionId: UUID) =
        succession.values.firstOrNull { it.tenantId == tenantId && it.positionId == positionId && it.status == SuccessionStatus.ACTIVE }
    override suspend fun insertSuccession(p: SuccessionPlan) { succession[p.id] = p }
    override suspend fun updateSuccession(p: SuccessionPlan, expectedVersion: Long) = upd(succession, p.id, { it.version }, expectedVersion, p.copy(version = expectedVersion + 1))
    override suspend fun candidates(tenantId: UUID, planId: UUID) = candidates.values.filter { it.tenantId == tenantId && it.planId == planId }
    override suspend fun insertCandidate(c: SuccessionCandidate) { candidates[c.id] = c }
    override suspend fun updateCandidate(c: SuccessionCandidate) { candidates[c.id] = c }
}
