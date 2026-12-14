package org.stuvvion.stuverp.core.service.hr.development

import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.model.hr.HrConflictException
import org.stuvvion.stuverp.core.model.hr.HrForbiddenException
import org.stuvvion.stuverp.core.model.hr.HrNotFoundException
import org.stuvvion.stuverp.core.model.hr.HrValidationException
import org.stuvvion.stuverp.core.model.hr.access.HrActor
import org.stuvvion.stuverp.core.model.hr.access.HrPermission
import org.stuvvion.stuverp.core.model.hr.development.*
import org.stuvvion.stuverp.core.model.hr.employee.*
import org.stuvvion.stuverp.core.port.output.hr.*
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService.Companion.event
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService.Companion.now
import org.stuvvion.stuverp.core.service.hr.org.OrgStructureService.Companion.normalizeCode
import org.stuvvion.stuverp.core.service.hr.org.OrgStructureService.Companion.optionalText
import org.stuvvion.stuverp.core.service.hr.org.OrgStructureService.Companion.requireName
import java.math.BigDecimal
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.UUID

data class CourseCommand(
    val code: String,
    val name: String,
    val description: String?,
    val provider: String?,
    val modality: TrainingModality,
    val hours: BigDecimal,
    val competencies: Map<String, Int>,
    val certificationIssuer: String?,
    val certificationValidityMonths: Int?,
)

data class SessionCommand(
    val courseId: UUID,
    val startDate: LocalDate,
    val endDate: LocalDate,
    val capacity: Int,
    val location: String?,
    val instructor: String?,
    val costPerParticipant: BigDecimal?,
    val minAttendancePct: Int,
    val passingScore: BigDecimal?,
)

data class CareerPathCommand(val name: String, val description: String?, val steps: List<CareerStep>)

data class CareerPlanCommand(val employeeId: UUID, val pathId: UUID, val targetPositionId: UUID, val mentorId: UUID?, val targetDate: LocalDate, val notes: String?)

data class SessionView(val session: TrainingSession, val course: TrainingCourse, val enrolled: Int, val requested: Int)

data class EnrollmentView(val enrollment: TrainingEnrollment, val session: TrainingSession, val course: TrainingCourse)

data class CourseSuggestion(val course: TrainingCourse, val covers: List<String>, val upcomingSessions: List<TrainingSession>)

/** Brecha del colaborador frente a un cargo: cálculo determinista + cursos del catálogo que la cubren. Apoyo, no decisión. */
data class EmployeeGapReport(
    val employeeId: UUID,
    val positionId: UUID,
    val analysis: GapAnalysis,
    /** Meses en el cargo actual (desde la asignación vigente). */
    val monthsInCurrentRole: Long?,
    val suggestions: List<CourseSuggestion>,
)

data class CompetencyGapSummary(val competency: String, val employeesBelow: Int, val employeesAssessed: Int, val averageGap: BigDecimal)

data class TrainingHoursRow(val employeeId: UUID, val hours: BigDecimal)

/**
 * Desarrollo profesional (§4.7, parte 2): catálogo de cursos, convocatorias con cupo, inscripción con aprobación humana,
 * resultados (asistencia/nota con criterios de la convocatoria) que acreditan competencias y certificaciones en el expediente,
 * requisitos de competencias por cargo, brechas individuales y por unidad, rutas y planes de carrera.
 */
@Service
class DevelopmentService(
    private val access: HrAccessService,
    private val employees: EmployeeFileRepositoryPort,
    private val org: OrgStructureRepositoryPort,
    private val profile: EmployeeProfileRepositoryPort,
    private val repo: HrDevelopmentRepositoryPort,
    private val audit: HrAuditPort,
    private val uow: HrUnitOfWork,
) {

    // ---------------- Requisitos por cargo ----------------

    suspend fun requirements(positionId: UUID): List<PositionRequirement> {
        val actor = access.currentActor()
        org.findPosition(actor.tenantId, positionId) ?: throw HrNotFoundException("Cargo $positionId no existe")
        return repo.requirements(actor.tenantId, positionId)
    }

    /** Reemplaza el conjunto de competencias exigidas por el cargo (auditoría con el antes y el después). */
    suspend fun setRequirements(positionId: UUID, list: List<PositionRequirement>): List<PositionRequirement> {
        val actor = access.require(HrPermission.DEVELOPMENT_WRITE)
        if (list.size > 40) throw HrValidationException("Máximo 40 competencias por cargo")
        val clean = list.map {
            if (it.requiredLevel !in 1..5) throw HrValidationException("requiredLevel va de 1 a 5")
            it.copy(competency = requireName(it.competency, "competency").take(120))
        }
        if (clean.map { it.competency.lowercase() }.toSet().size != clean.size) throw HrValidationException("Competencia repetida")
        return uow.inTransaction {
            org.findPosition(actor.tenantId, positionId) ?: throw HrNotFoundException("Cargo $positionId no existe")
            val before = repo.requirements(actor.tenantId, positionId)
            repo.replaceRequirements(actor.tenantId, positionId, clean)
            audit.record(event(actor, "POSITION_REQUIREMENTS_SET", positionId, mapOf("requirements" to before.map(::reqSnap)),
                mapOf("requirements" to clean.map(::reqSnap)), ENTITY_POSITION_REQ))
            clean
        }
    }

    // ---------------- Catálogo ----------------

    suspend fun createCourse(cmd: CourseCommand): TrainingCourse {
        val actor = access.require(HrPermission.DEVELOPMENT_WRITE)
        val c = validateCourse(cmd)
        return uow.inTransaction {
            if (repo.courseCodeExists(actor.tenantId, c.code, null)) throw HrConflictException("Ya existe el curso ${c.code}")
            val ts = now()
            val course = TrainingCourse(UUID.randomUUID(), actor.tenantId, c.code, c.name, c.description, c.provider, c.modality, c.hours, c.competencies,
                c.certificationIssuer, c.certificationValidityMonths, true, 0, ts, ts)
            repo.insertCourse(course)
            audit.record(event(actor, "COURSE_CREATED", course.id, null, course.auditSnapshot(), ENTITY_COURSE))
            course
        }
    }

    suspend fun updateCourse(id: UUID, expectedVersion: Long, cmd: CourseCommand, active: Boolean): TrainingCourse {
        val actor = access.require(HrPermission.DEVELOPMENT_WRITE)
        val c = validateCourse(cmd)
        return uow.inTransaction {
            val cur = loadCourse(actor, id)
            if (repo.courseCodeExists(actor.tenantId, c.code, id)) throw HrConflictException("Ya existe el curso ${c.code}")
            val saved = repo.updateCourse(cur.copy(code = c.code, name = c.name, description = c.description, provider = c.provider, modality = c.modality,
                hours = c.hours, competencies = c.competencies, certificationIssuer = c.certificationIssuer,
                certificationValidityMonths = c.certificationValidityMonths, active = active, updatedAt = now()), expectedVersion) ?: conflict()
            audit.record(event(actor, "COURSE_UPDATED", id, cur.auditSnapshot(), saved.auditSnapshot(), ENTITY_COURSE))
            saved
        }
    }

    /** El catálogo activo es visible para cualquier colaborador (autoservicio); los inactivos solo con permiso. */
    suspend fun courses(includeInactive: Boolean): List<TrainingCourse> {
        val actor = access.currentActor()
        return repo.listCourses(actor.tenantId, includeInactive && actor.can(HrPermission.DEVELOPMENT_READ))
    }

    // ---------------- Convocatorias ----------------

    suspend fun scheduleSession(cmd: SessionCommand): TrainingSession {
        val actor = access.require(HrPermission.DEVELOPMENT_WRITE)
        validateSession(cmd)
        return uow.inTransaction {
            val course = loadCourse(actor, cmd.courseId)
            if (!course.active) throw HrConflictException("El curso está inactivo")
            val ts = now()
            val s = TrainingSession(UUID.randomUUID(), actor.tenantId, course.id, cmd.startDate, cmd.endDate, cmd.capacity, optionalText(cmd.location, "location", 200),
                optionalText(cmd.instructor, "instructor", 150), cmd.costPerParticipant, cmd.minAttendancePct, cmd.passingScore, SessionStatus.PLANNED,
                actor.userId, 0, ts, ts)
            repo.insertSession(s)
            audit.record(event(actor, "SESSION_SCHEDULED", s.id, null, s.auditSnapshot(), ENTITY_SESSION))
            s
        }
    }

    suspend fun sessions(courseId: UUID?, status: SessionStatus?): List<SessionView> {
        val actor = access.currentActor()
        // Sin permiso, solo las convocatorias abiertas (para autoinscripción).
        val effective = if (actor.can(HrPermission.DEVELOPMENT_READ)) status else SessionStatus.PLANNED
        return repo.sessions(actor.tenantId, courseId, effective).map { s ->
            val enr = repo.enrollmentsBySession(actor.tenantId, s.id)
            SessionView(s, loadCourse(actor, s.courseId), enr.count { it.status.occupiesSeat }, enr.count { it.status == EnrollmentStatus.REQUESTED })
        }
    }

    suspend fun sessionEnrollments(sessionId: UUID): List<TrainingEnrollment> {
        val actor = access.require(HrPermission.DEVELOPMENT_READ)
        loadSession(actor, sessionId)
        return repo.enrollmentsBySession(actor.tenantId, sessionId)
    }

    /** Cierra la convocatoria: exige resultado para cada inscrito; las solicitudes sin decidir se rechazan con constancia. */
    suspend fun completeSession(id: UUID, expectedVersion: Long): TrainingSession {
        val actor = access.require(HrPermission.DEVELOPMENT_WRITE)
        return uow.inTransaction {
            val s = loadSession(actor, id)
            if (s.status != SessionStatus.PLANNED) throw HrConflictException("La convocatoria no está planificada")
            val enr = repo.enrollmentsBySession(actor.tenantId, id)
            val missing = enr.count { it.status == EnrollmentStatus.ENROLLED }
            if (missing > 0) throw HrConflictException("Faltan $missing resultados por registrar")
            enr.filter { it.status == EnrollmentStatus.REQUESTED }.forEach {
                repo.updateEnrollment(it.copy(status = EnrollmentStatus.REJECTED, decidedBy = actor.userId, decisionComment = "Convocatoria cerrada", updatedAt = now()), it.version)
            }
            val saved = repo.updateSession(s.copy(status = SessionStatus.COMPLETED, updatedAt = now()), expectedVersion) ?: conflict()
            audit.record(event(actor, "SESSION_COMPLETED", id, s.auditSnapshot(), saved.auditSnapshot(), ENTITY_SESSION))
            saved
        }
    }

    /** Cancela la convocatoria: las inscripciones abiertas pasan a retiradas. */
    suspend fun cancelSession(id: UUID, expectedVersion: Long, reason: String): TrainingSession {
        val actor = access.require(HrPermission.DEVELOPMENT_WRITE)
        val text = optionalText(reason, "reason", 2000) ?: throw HrValidationException("reason es obligatorio")
        return uow.inTransaction {
            val s = loadSession(actor, id)
            if (s.status != SessionStatus.PLANNED) throw HrConflictException("La convocatoria no está planificada")
            repo.enrollmentsBySession(actor.tenantId, id).filter { it.status.open }.forEach {
                repo.updateEnrollment(it.copy(status = EnrollmentStatus.WITHDRAWN, decisionComment = text, updatedAt = now()), it.version)
            }
            val saved = repo.updateSession(s.copy(status = SessionStatus.CANCELLED, updatedAt = now()), expectedVersion) ?: conflict()
            audit.record(event(actor, "SESSION_CANCELLED", id, s.auditSnapshot(), saved.auditSnapshot() + ("reason" to text), ENTITY_SESSION))
            saved
        }
    }

    // ---------------- Inscripciones ----------------

    /**
     * Inscripción. RR. HH. (`DEVELOPMENT_WRITE`) o el jefe directo inscriben directamente (sujeto a cupo);
     * el propio colaborador solo solicita y otra persona aprueba.
     */
    suspend fun enroll(sessionId: UUID, employeeId: UUID?, reason: String?): TrainingEnrollment {
        val actor = access.currentActor()
        val text = optionalText(reason, "reason", 2000)
        return uow.inTransaction {
            val me = employees.findIdByUser(actor.tenantId, actor.userId)
            val targetId = employeeId ?: me ?: throw HrForbiddenException("Su usuario no está vinculado a un colaborador")
            val emp = loadEmployee(actor, targetId)
            if (emp.status != EmployeeStatus.ACTIVE) throw HrConflictException("El colaborador no está activo")
            val self = me == emp.id
            val direct = !self && (actor.can(HrPermission.DEVELOPMENT_WRITE) || (me != null && emp.managerId == me))
            if (!self && !direct) throw HrForbiddenException("Solo RR. HH. o el jefe directo inscribe a otra persona")
            val s = loadSession(actor, sessionId)
            if (s.status != SessionStatus.PLANNED) throw HrConflictException("La convocatoria no admite inscripciones")
            val existing = repo.enrollmentsBySession(actor.tenantId, sessionId)
            if (existing.any { it.employeeId == emp.id && (it.status.open || it.status.occupiesSeat) }) throw HrConflictException("El colaborador ya está inscrito o con solicitud pendiente")
            if (direct && existing.count { it.status.occupiesSeat } >= s.capacity) throw HrConflictException("Cupo completo (${s.capacity})")
            val ts = now()
            val e = TrainingEnrollment(UUID.randomUUID(), actor.tenantId, sessionId, emp.id, if (direct) EnrollmentStatus.ENROLLED else EnrollmentStatus.REQUESTED,
                text, actor.userId, if (direct) actor.userId else null, null, null, null, null, 0, ts, ts)
            repo.insertEnrollment(e)
            audit.record(event(actor, if (direct) "ENROLLMENT_CREATED" else "ENROLLMENT_REQUESTED", e.id, null, e.auditSnapshot(), ENTITY_ENROLLMENT))
            e
        }
    }

    /** Aprueba o rechaza una solicitud: jefe directo o `DEVELOPMENT_WRITE`, nunca el propio solicitante. */
    suspend fun decide(enrollmentId: UUID, expectedVersion: Long, approve: Boolean, comment: String?): TrainingEnrollment {
        val actor = access.currentActor()
        val text = optionalText(comment, "comment", 2000)
        if (!approve && text == null) throw HrValidationException("El rechazo exige comentario")
        return uow.inTransaction {
            val e = loadEnrollment(actor, enrollmentId)
            if (e.status != EnrollmentStatus.REQUESTED) throw HrConflictException("La solicitud ya fue decidida")
            val emp = loadEmployee(actor, e.employeeId)
            val me = employees.findIdByUser(actor.tenantId, actor.userId)
            if (me == emp.id || e.requestedBy == actor.userId) throw HrForbiddenException("No puede decidir su propia solicitud")
            if (!actor.can(HrPermission.DEVELOPMENT_WRITE) && (me == null || emp.managerId != me)) throw HrForbiddenException("Solo el jefe directo o RR. HH. decide")
            val s = loadSession(actor, e.sessionId)
            if (s.status != SessionStatus.PLANNED) throw HrConflictException("La convocatoria ya no está abierta")
            if (approve && repo.enrollmentsBySession(actor.tenantId, s.id).count { it.status.occupiesSeat } >= s.capacity) throw HrConflictException("Cupo completo (${s.capacity})")
            val saved = repo.updateEnrollment(e.copy(status = if (approve) EnrollmentStatus.ENROLLED else EnrollmentStatus.REJECTED, decidedBy = actor.userId,
                decisionComment = text, updatedAt = now()), expectedVersion) ?: conflict()
            audit.record(event(actor, if (approve) "ENROLLMENT_APPROVED" else "ENROLLMENT_REJECTED", e.id, e.auditSnapshot(), saved.auditSnapshot(), ENTITY_ENROLLMENT))
            saved
        }
    }

    suspend fun withdraw(enrollmentId: UUID, expectedVersion: Long, reason: String?): TrainingEnrollment {
        val actor = access.currentActor()
        val text = optionalText(reason, "reason", 2000)
        return uow.inTransaction {
            val e = loadEnrollment(actor, enrollmentId)
            if (!e.status.open) throw HrConflictException("La inscripción ya está cerrada")
            val me = employees.findIdByUser(actor.tenantId, actor.userId)
            val emp = loadEmployee(actor, e.employeeId)
            if (me != emp.id && !actor.can(HrPermission.DEVELOPMENT_WRITE) && (me == null || emp.managerId != me)) throw HrForbiddenException("Sin autorización para retirar esta inscripción")
            val saved = repo.updateEnrollment(e.copy(status = EnrollmentStatus.WITHDRAWN, decisionComment = text, updatedAt = now()), expectedVersion) ?: conflict()
            audit.record(event(actor, "ENROLLMENT_WITHDRAWN", e.id, e.auditSnapshot(), saved.auditSnapshot(), ENTITY_ENROLLMENT))
            saved
        }
    }

    /**
     * Registra el resultado con los criterios de la convocatoria. Aprobar acredita en el expediente las competencias del curso
     * (solo si superan el último nivel valorado; se conserva el histórico) y, si el curso certifica, la certificación con vencimiento.
     */
    suspend fun recordResult(enrollmentId: UUID, expectedVersion: Long, attendancePct: Int, score: BigDecimal?): TrainingEnrollment {
        val actor = access.require(HrPermission.DEVELOPMENT_WRITE)
        if (attendancePct !in 0..100) throw HrValidationException("attendancePct va de 0 a 100")
        if (score != null && (score < BigDecimal.ZERO || score > HUNDRED || score.scale() > 2)) throw HrValidationException("score va de 0 a 100 (2 decimales)")
        return uow.inTransaction {
            val e = loadEnrollment(actor, enrollmentId)
            if (e.status != EnrollmentStatus.ENROLLED) throw HrConflictException("Solo se registra resultado de inscritos")
            val s = loadSession(actor, e.sessionId)
            if (s.status != SessionStatus.PLANNED) throw HrConflictException("La convocatoria ya está cerrada")
            if (s.passingScore != null && score == null) throw HrValidationException("La convocatoria exige nota")
            val course = loadCourse(actor, s.courseId)
            val passed = attendancePct >= s.minAttendancePct && (s.passingScore == null || score!! >= s.passingScore)
            val ts = now()
            var certId: UUID? = null
            if (passed) {
                val latest = latestLevels(actor, e.employeeId)
                course.competencies.forEach { (name, level) ->
                    if ((latest[name.lowercase()] ?: 0) < level) {
                        profile.insertCompetency(Competency(UUID.randomUUID(), actor.tenantId, e.employeeId, name, CompetencyCategory.TECHNICAL, level,
                            CompetencySource.TRAINING, s.endDate, "Curso ${course.code}", actor.userId, ts))
                    }
                }
                course.certificationIssuer?.let { issuer ->
                    val cert = Certification(UUID.randomUUID(), actor.tenantId, e.employeeId, course.name, issuer, "TRN-${e.id.toString().take(8).uppercase()}", s.endDate,
                        course.certificationValidityMonths?.let { s.endDate.plusMonths(it.toLong()) }, ts)
                    profile.insertCertification(cert)
                    certId = cert.id
                }
            }
            val saved = repo.updateEnrollment(e.copy(status = if (passed) EnrollmentStatus.PASSED else EnrollmentStatus.FAILED, attendancePct = attendancePct,
                score = score, certificationId = certId, updatedAt = ts), expectedVersion) ?: conflict()
            audit.record(event(actor, "ENROLLMENT_RESULT", e.id, e.auditSnapshot(), saved.auditSnapshot(), ENTITY_ENROLLMENT))
            saved
        }
    }

    suspend fun pendingApprovals(): List<EnrollmentView> {
        val actor = access.currentActor()
        val me = employees.findIdByUser(actor.tenantId, actor.userId)
        val all = repo.pendingEnrollments(actor.tenantId)
        val visible = if (actor.can(HrPermission.DEVELOPMENT_WRITE)) all
        else all.filter { me != null && it.employeeId != me && employees.find(actor.tenantId, it.employeeId)?.managerId == me }
        return visible.filter { it.requestedBy != actor.userId }.map { view(actor, it) }
    }

    suspend fun history(employeeId: UUID?): List<EnrollmentView> {
        val actor = access.currentActor()
        val id = employeeId ?: employees.findIdByUser(actor.tenantId, actor.userId) ?: throw HrForbiddenException("Su usuario no está vinculado a un colaborador")
        ensureCanView(actor, loadEmployee(actor, id))
        return repo.enrollmentsByEmployee(actor.tenantId, id).map { view(actor, it) }
    }

    /** Horas de capacitación aprobadas por colaborador en el año (sesiones cerradas dentro del año). */
    suspend fun trainingHours(year: Int): List<TrainingHoursRow> {
        val actor = access.require(HrPermission.DEVELOPMENT_READ)
        if (year !in 2000..2100) throw HrValidationException("year inválido")
        return repo.trainingHours(actor.tenantId, LocalDate.of(year, 1, 1), LocalDate.of(year, 12, 31)).map { TrainingHoursRow(it.key, it.value) }.sortedByDescending { it.hours }
    }

    // ---------------- Brechas ----------------

    /** Brecha del colaborador frente a su cargo actual o a un cargo objetivo, con cursos sugeridos (solo orientación). */
    suspend fun gapReport(employeeId: UUID?, targetPositionId: UUID?): EmployeeGapReport {
        val actor = access.currentActor()
        val id = employeeId ?: employees.findIdByUser(actor.tenantId, actor.userId) ?: throw HrForbiddenException("Su usuario no está vinculado a un colaborador")
        val emp = loadEmployee(actor, id)
        ensureCanView(actor, emp)
        return buildGap(actor, emp, targetPositionId ?: emp.positionId ?: throw HrValidationException("El colaborador no tiene cargo; indique targetPositionId"))
    }

    internal suspend fun buildGap(actor: HrActor, emp: EmployeeRecord, positionId: UUID): EmployeeGapReport {
        org.findPosition(actor.tenantId, positionId) ?: throw HrNotFoundException("Cargo $positionId no existe")
        val analysis = GapCalculator.compute(repo.requirements(actor.tenantId, positionId), latestLevels(actor, emp.id))
        val open = analysis.gaps.filter { it.gap > 0 }
        val upcoming = repo.sessions(actor.tenantId, null, SessionStatus.PLANNED).filter { !it.startDate.isBefore(LocalDate.now()) }
        val suggestions = if (open.isEmpty()) emptyList() else repo.listCourses(actor.tenantId, false).mapNotNull { c ->
            val levels = c.competencies.mapKeys { it.key.lowercase() }
            val covers = open.filter { g -> (levels[g.competency.lowercase()] ?: 0) >= g.requiredLevel }.map { it.competency }
            if (covers.isEmpty()) null else CourseSuggestion(c, covers, upcoming.filter { it.courseId == c.id })
        }.sortedByDescending { it.covers.size }
        val months = employees.currentAssignment(actor.tenantId, emp.id)?.effectiveFrom?.let { ChronoUnit.MONTHS.between(it, LocalDate.now()) }
        return EmployeeGapReport(emp.id, positionId, analysis, months, suggestions)
    }

    /** Brechas agregadas por competencia de los colaboradores activos (opcionalmente de una unidad) frente a su cargo actual. */
    suspend fun gapSummary(orgUnitId: UUID?): List<CompetencyGapSummary> {
        val actor = access.require(HrPermission.DEVELOPMENT_READ)
        val staff = employees.list(actor.tenantId, EmployeeFilter(status = EmployeeStatus.ACTIVE, orgUnitId = orgUnitId, positionId = null, search = null, limit = 5000, offset = 0))
        val reqCache = mutableMapOf<UUID, List<PositionRequirement>>()
        val gaps = staff.filter { it.positionId != null }.flatMap { e ->
            val reqs = reqCache.getOrPut(e.positionId!!) { repo.requirements(actor.tenantId, e.positionId) }
            if (reqs.isEmpty()) emptyList() else GapCalculator.compute(reqs, latestLevels(actor, e.id)).gaps
        }
        return gaps.groupBy { it.competency.lowercase() }.map { (_, list) ->
            CompetencyGapSummary(list.first().competency, list.count { it.gap > 0 }, list.size,
                BigDecimal(list.sumOf { it.gap }).divide(BigDecimal(list.size), 2, java.math.RoundingMode.HALF_UP))
        }.sortedWith(compareByDescending<CompetencyGapSummary> { it.employeesBelow }.thenBy { it.competency })
    }

    // ---------------- Rutas y planes de carrera ----------------

    suspend fun createPath(cmd: CareerPathCommand): CareerPath {
        val actor = access.require(HrPermission.DEVELOPMENT_WRITE)
        val c = validatePath(cmd)
        return uow.inTransaction {
            ensurePositions(actor, c.steps)
            val ts = now()
            val p = CareerPath(UUID.randomUUID(), actor.tenantId, c.name, c.description, c.steps, true, 0, ts, ts)
            repo.insertPath(p)
            audit.record(event(actor, "CAREER_PATH_CREATED", p.id, null, p.auditSnapshot(), ENTITY_PATH))
            p
        }
    }

    suspend fun updatePath(id: UUID, expectedVersion: Long, cmd: CareerPathCommand, active: Boolean): CareerPath {
        val actor = access.require(HrPermission.DEVELOPMENT_WRITE)
        val c = validatePath(cmd)
        return uow.inTransaction {
            val cur = repo.findPath(actor.tenantId, id) ?: throw HrNotFoundException("Ruta $id no existe")
            ensurePositions(actor, c.steps)
            val saved = repo.updatePath(cur.copy(name = c.name, description = c.description, steps = c.steps, active = active, updatedAt = now()), expectedVersion) ?: conflict()
            audit.record(event(actor, "CAREER_PATH_UPDATED", id, cur.auditSnapshot(), saved.auditSnapshot(), ENTITY_PATH))
            saved
        }
    }

    suspend fun paths(includeInactive: Boolean): List<CareerPath> {
        val actor = access.currentActor()
        return repo.listPaths(actor.tenantId, includeInactive && actor.can(HrPermission.DEVELOPMENT_READ))
    }

    /** Plan de carrera: lo define RR. HH. o el jefe directo (nunca para sí); un plan activo por colaborador. */
    suspend fun createCareerPlan(cmd: CareerPlanCommand): CareerPlan {
        val actor = access.currentActor()
        val notes = optionalText(cmd.notes, "notes", 4000)
        if (cmd.targetDate.isBefore(LocalDate.now())) throw HrValidationException("targetDate debe ser futura")
        return uow.inTransaction {
            val emp = loadEmployee(actor, cmd.employeeId)
            ensureCanManage(actor, emp)
            if (!actor.isOwner && employees.findIdByUser(actor.tenantId, actor.userId) == emp.id) throw HrForbiddenException("No puede definir su propio plan de carrera")
            val path = repo.findPath(actor.tenantId, cmd.pathId)?.takeIf { it.active } ?: throw HrValidationException("Ruta ${cmd.pathId} no existe o está inactiva")
            if (path.steps.none { it.positionId == cmd.targetPositionId }) throw HrValidationException("El cargo objetivo no pertenece a la ruta")
            if (cmd.targetPositionId == emp.positionId) throw HrValidationException("El cargo objetivo es el cargo actual")
            cmd.mentorId?.let { if (it == emp.id) throw HrValidationException("El mentor no puede ser el propio colaborador"); loadEmployee(actor, it) }
            if (repo.careerPlansByEmployee(actor.tenantId, emp.id).any { it.status == CareerPlanStatus.ACTIVE }) throw HrConflictException("El colaborador ya tiene un plan de carrera activo")
            val ts = now()
            val p = CareerPlan(UUID.randomUUID(), actor.tenantId, emp.id, path.id, cmd.targetPositionId, cmd.mentorId, cmd.targetDate, notes, CareerPlanStatus.ACTIVE,
                null, actor.userId, 0, ts, ts)
            repo.insertCareerPlan(p)
            audit.record(event(actor, "CAREER_PLAN_CREATED", p.id, null, p.auditSnapshot(), ENTITY_CAREER_PLAN))
            p
        }
    }

    suspend fun closeCareerPlan(id: UUID, expectedVersion: Long, status: CareerPlanStatus, outcome: String): CareerPlan {
        val actor = access.currentActor()
        if (status == CareerPlanStatus.ACTIVE) throw HrValidationException("status debe ser ACHIEVED o CANCELLED")
        val text = optionalText(outcome, "outcome", 4000) ?: throw HrValidationException("outcome es obligatorio")
        return uow.inTransaction {
            val p = repo.findCareerPlan(actor.tenantId, id) ?: throw HrNotFoundException("Plan $id no existe")
            if (p.status != CareerPlanStatus.ACTIVE) throw HrConflictException("El plan ya está cerrado")
            val emp = loadEmployee(actor, p.employeeId)
            ensureCanManage(actor, emp)
            if (!actor.isOwner && employees.findIdByUser(actor.tenantId, actor.userId) == emp.id) throw HrForbiddenException("No puede cerrar su propio plan")
            val saved = repo.updateCareerPlan(p.copy(status = status, outcome = text, updatedAt = now()), expectedVersion) ?: conflict()
            audit.record(event(actor, "CAREER_PLAN_${status.name}", id, p.auditSnapshot(), saved.auditSnapshot() + ("outcome" to text), ENTITY_CAREER_PLAN))
            saved
        }
    }

    suspend fun careerPlans(employeeId: UUID?): List<CareerPlan> {
        val actor = access.currentActor()
        val id = employeeId ?: employees.findIdByUser(actor.tenantId, actor.userId) ?: throw HrForbiddenException("Su usuario no está vinculado a un colaborador")
        ensureCanView(actor, loadEmployee(actor, id))
        return repo.careerPlansByEmployee(actor.tenantId, id)
    }

    // ---------------- Reglas ----------------

    internal suspend fun latestLevels(actor: HrActor, employeeId: UUID): Map<String, Int> =
        profile.competencies(actor.tenantId, employeeId).sortedWith(compareBy<Competency> { it.assessedOn }.thenBy { it.createdAt })
            .associate { it.name.trim().lowercase() to it.level }

    private suspend fun view(actor: HrActor, e: TrainingEnrollment): EnrollmentView {
        val s = loadSession(actor, e.sessionId)
        return EnrollmentView(e, s, loadCourse(actor, s.courseId))
    }

    internal suspend fun isDirectManager(actor: HrActor, employeeId: UUID): Boolean {
        val emp = employees.find(actor.tenantId, employeeId) ?: return false
        val me = employees.findIdByUser(actor.tenantId, actor.userId) ?: return false
        return emp.managerId == me
    }

    private suspend fun ensureCanManage(actor: HrActor, emp: EmployeeRecord) {
        if (actor.can(HrPermission.DEVELOPMENT_WRITE)) return
        val me = employees.findIdByUser(actor.tenantId, actor.userId)
        if (me == null || emp.managerId != me) throw HrForbiddenException("Solo el jefe directo o RR. HH. puede hacerlo")
    }

    private suspend fun ensureCanView(actor: HrActor, emp: EmployeeRecord) {
        if (actor.can(HrPermission.DEVELOPMENT_READ)) return
        val me = employees.findIdByUser(actor.tenantId, actor.userId)
        if (me == null || (emp.id != me && emp.managerId != me)) throw HrForbiddenException("Sin acceso a la información de desarrollo de este colaborador")
    }

    private suspend fun ensurePositions(actor: HrActor, steps: List<CareerStep>) =
        steps.forEach { org.findPosition(actor.tenantId, it.positionId) ?: throw HrValidationException("Cargo ${it.positionId} no existe") }

    private fun validateCourse(c: CourseCommand): CourseCommand {
        if (c.hours <= BigDecimal.ZERO || c.hours > BigDecimal(2000) || c.hours.scale() > 2) throw HrValidationException("hours debe estar entre 0 y 2000 (2 decimales)")
        if (c.competencies.size > 20) throw HrValidationException("Máximo 20 competencias por curso")
        val comps = c.competencies.entries.associate { (k, v) ->
            if (v !in 1..5) throw HrValidationException("El nivel de cada competencia va de 1 a 5")
            requireName(k, "competencia").take(120) to v
        }
        if (comps.keys.map { it.lowercase() }.toSet().size != comps.size) throw HrValidationException("Competencia repetida")
        val issuer = optionalText(c.certificationIssuer, "certificationIssuer", 150)
        if (c.certificationValidityMonths != null && (issuer == null || c.certificationValidityMonths !in 1..240)) throw HrValidationException("certificationValidityMonths (1–240) requiere certificationIssuer")
        return c.copy(code = normalizeCode(c.code), name = requireName(c.name, "name"), description = optionalText(c.description, "description", 4000),
            provider = optionalText(c.provider, "provider", 150), competencies = comps, certificationIssuer = issuer)
    }

    private fun validateSession(c: SessionCommand) {
        if (c.endDate.isBefore(c.startDate)) throw HrValidationException("endDate debe ser igual o posterior a startDate")
        if (c.capacity !in 1..1000) throw HrValidationException("capacity va de 1 a 1000")
        if (c.minAttendancePct !in 0..100) throw HrValidationException("minAttendancePct va de 0 a 100")
        c.passingScore?.let { if (it < BigDecimal.ZERO || it > HUNDRED || it.scale() > 2) throw HrValidationException("passingScore va de 0 a 100") }
        c.costPerParticipant?.let { if (it < BigDecimal.ZERO || it.scale() > 2) throw HrValidationException("costPerParticipant inválido") }
    }

    private fun validatePath(c: CareerPathCommand): CareerPathCommand {
        if (c.steps.size !in 2..15) throw HrValidationException("La ruta tiene entre 2 y 15 pasos")
        if (c.steps.map { it.positionId }.toSet().size != c.steps.size) throw HrValidationException("Cargo repetido en la ruta")
        if (c.steps.any { it.minMonthsInPrevious !in 0..240 }) throw HrValidationException("minMonthsInPrevious va de 0 a 240")
        return c.copy(name = requireName(c.name, "name"), description = optionalText(c.description, "description", 4000))
    }

    private fun reqSnap(r: PositionRequirement) = "${r.competency}:${r.requiredLevel}${if (r.critical) "*" else ""}"

    private suspend fun loadCourse(actor: HrActor, id: UUID) = repo.findCourse(actor.tenantId, id) ?: throw HrNotFoundException("Curso $id no existe")
    private suspend fun loadSession(actor: HrActor, id: UUID) = repo.findSession(actor.tenantId, id) ?: throw HrNotFoundException("Convocatoria $id no existe")
    private suspend fun loadEnrollment(actor: HrActor, id: UUID) = repo.findEnrollment(actor.tenantId, id) ?: throw HrNotFoundException("Inscripción $id no existe")
    private suspend fun loadEmployee(actor: HrActor, id: UUID) = employees.find(actor.tenantId, id) ?: throw HrNotFoundException("Colaborador $id no existe")

    private fun conflict(): Nothing = throw HrConflictException("El registro fue modificado por otro usuario; recargue y reintente")

    companion object {
        const val ENTITY_POSITION_REQ = "POSITION_REQUIREMENTS"
        const val ENTITY_COURSE = "TRAINING_COURSE"
        const val ENTITY_SESSION = "TRAINING_SESSION"
        const val ENTITY_ENROLLMENT = "TRAINING_ENROLLMENT"
        const val ENTITY_PATH = "CAREER_PATH"
        const val ENTITY_CAREER_PLAN = "CAREER_PLAN"
        private val HUNDRED = BigDecimal(100)
    }
}
