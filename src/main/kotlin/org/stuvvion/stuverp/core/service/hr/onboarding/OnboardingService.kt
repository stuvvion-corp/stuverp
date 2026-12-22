package org.stuvvion.stuverp.core.service.hr.onboarding

import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.model.hr.HrConflictException
import org.stuvvion.stuverp.core.model.hr.HrForbiddenException
import org.stuvvion.stuverp.core.model.hr.HrNotFoundException
import org.stuvvion.stuverp.core.model.hr.HrValidationException
import org.stuvvion.stuverp.core.model.hr.access.HrActor
import org.stuvvion.stuverp.core.model.hr.access.HrPermission
import org.stuvvion.stuverp.core.model.hr.employee.EmployeeRecord
import org.stuvvion.stuverp.core.model.hr.employee.EmployeeStatus
import org.stuvvion.stuverp.core.model.hr.onboarding.*
import org.stuvvion.stuverp.core.port.output.hr.*
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService.Companion.event
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService.Companion.now
import org.stuvvion.stuverp.core.service.hr.attendance.AttendanceService.Companion.DEFAULT_ZONE
import org.stuvvion.stuverp.core.service.hr.org.OrgStructureService.Companion.normalizeCode
import org.stuvvion.stuverp.core.service.hr.org.OrgStructureService.Companion.optionalText
import org.stuvvion.stuverp.core.service.hr.org.OrgStructureService.Companion.requireName
import java.time.LocalDate
import java.util.UUID

data class OnboardingTemplateCommand(val code: String, val name: String, val positionId: UUID?, val items: List<OnboardingItem>)

data class OnboardingView(val plan: OnboardingPlan, val tasks: List<OnboardingTask>) {
    val total get() = tasks.size
    val done get() = tasks.count { it.done }
    val progressPct get() = if (tasks.isEmpty()) 100 else done * 100 / tasks.size
    fun overdue(today: LocalDate) = tasks.count { !it.done && it.dueDate.isBefore(today) }
}

/**
 * Onboarding institucional (sección 4.2): plantillas por cargo (o genérica) con tareas de documentos, accesos, equipo, capacitación
 * e inducción asignadas a RR. HH., al jefe directo o al colaborador, con vencimientos relativos a la fecha de ingreso. Un solo plan
 * activo por colaborador; cada responsable solo completa lo suyo (RR. HH. puede todo); al cerrar la última tarea el plan se completa.
 */
@Service
class OnboardingService(
    private val access: HrAccessService,
    private val employees: EmployeeFileRepositoryPort,
    private val org: OrgStructureRepositoryPort,
    private val repo: HrOnboardingRepositoryPort,
    private val audit: HrAuditPort,
    private val uow: HrUnitOfWork,
) {
    // ---------------- Plantillas ----------------

    suspend fun createTemplate(cmd: OnboardingTemplateCommand): OnboardingTemplate {
        val actor = access.require(HrPermission.EMPLOYEE_WRITE)
        val code = normalizeCode(cmd.code)
        val name = requireName(cmd.name, "name")
        val items = validateItems(cmd.items)
        return uow.inTransaction {
            if (repo.templateCodeExists(actor.tenantId, code, null)) throw HrConflictException("Ya existe una plantilla con código $code")
            checkPosition(actor, cmd.positionId)
            val t = OnboardingTemplate(UUID.randomUUID(), actor.tenantId, code, name, cmd.positionId, items, true, 0, now(), now())
            repo.insertTemplate(t)
            audit.record(event(actor, "ONBOARDING_TEMPLATE_CREATED", t.id, null, snap(t), ENTITY_TEMPLATE))
            t
        }
    }

    suspend fun updateTemplate(id: UUID, expectedVersion: Long, cmd: OnboardingTemplateCommand, active: Boolean): OnboardingTemplate {
        val actor = access.require(HrPermission.EMPLOYEE_WRITE)
        val code = normalizeCode(cmd.code)
        val name = requireName(cmd.name, "name")
        val items = validateItems(cmd.items)
        return uow.inTransaction {
            val cur = repo.findTemplate(actor.tenantId, id) ?: throw HrNotFoundException("Plantilla $id no existe")
            if (repo.templateCodeExists(actor.tenantId, code, id)) throw HrConflictException("Ya existe una plantilla con código $code")
            checkPosition(actor, cmd.positionId)
            val saved = repo.updateTemplate(cur.copy(code = code, name = name, positionId = cmd.positionId, items = items, active = active, updatedAt = now()), expectedVersion)
                ?: conflict()
            audit.record(event(actor, "ONBOARDING_TEMPLATE_UPDATED", id, snap(cur), snap(saved), ENTITY_TEMPLATE))
            saved
        }
    }

    suspend fun templates(includeInactive: Boolean): List<OnboardingTemplate> {
        val actor = access.require(HrPermission.EMPLOYEE_READ)
        return repo.templates(actor.tenantId, includeInactive)
    }

    // ---------------- Planes ----------------

    /** Inicia el onboarding. Plantilla: la indicada, la del cargo del colaborador o la genérica; las tareas heredan vencimientos desde el ingreso. */
    suspend fun start(employeeId: UUID, templateId: UUID?, startDate: LocalDate?): OnboardingView {
        val actor = access.require(HrPermission.EMPLOYEE_WRITE)
        return uow.inTransaction {
            val emp = employee(actor, employeeId)
            if (emp.status != EmployeeStatus.ACTIVE) throw HrConflictException("Solo se inicia onboarding para colaboradores activos")
            if (repo.activePlan(actor.tenantId, employeeId) != null) throw HrConflictException("El colaborador ya tiene un onboarding activo")
            val start = startDate ?: emp.hireDate
            if (start.isBefore(emp.hireDate.minusDays(30)) || start.isAfter(today().plusDays(MAX_FUTURE_DAYS))) throw HrValidationException("startDate fuera de rango")
            val template = if (templateId != null) {
                repo.findTemplate(actor.tenantId, templateId)?.takeIf { it.active } ?: throw HrNotFoundException("Plantilla $templateId no existe o está inactiva")
            } else {
                val all = repo.templates(actor.tenantId, false)
                all.firstOrNull { it.positionId != null && it.positionId == emp.positionId } ?: all.firstOrNull { it.positionId == null }
                    ?: throw HrConflictException("No hay plantilla de onboarding para el cargo ni genérica")
            }
            val plan = OnboardingPlan(UUID.randomUUID(), actor.tenantId, employeeId, template.id, start, OnboardingStatus.ACTIVE, actor.userId, null, null, 0, now(), now())
            repo.insertPlan(plan)
            val tasks = template.items.map {
                OnboardingTask(UUID.randomUUID(), actor.tenantId, plan.id, employeeId, it.title, it.description, it.category, it.assignee, start.plusDays(it.dueDays.toLong()),
                    false, null, null, null, 0, now())
            }
            repo.insertTasks(tasks)
            audit.record(event(actor, "ONBOARDING_STARTED", employeeId, null, mapOf("planId" to plan.id.toString(), "templateId" to template.id.toString(),
                "tasks" to tasks.size), ENTITY_EMPLOYEE))
            OnboardingView(plan, tasks)
        }
    }

    /** Plan vigente (o el último) de un colaborador: RR. HH., su jefe directo o él mismo. */
    suspend fun forEmployee(employeeId: UUID): OnboardingView? {
        val actor = access.currentActor()
        val emp = employee(actor, employeeId)
        ensureCanView(actor, emp)
        return latest(actor, employeeId)
    }

    suspend fun mine(): OnboardingView? {
        val actor = access.currentActor()
        val me = employees.findIdByUser(actor.tenantId, actor.userId) ?: throw HrNotFoundException("Su usuario no está vinculado a un colaborador")
        return latest(actor, me)
    }

    suspend fun plans(status: OnboardingStatus?): List<OnboardingPlan> {
        val actor = access.require(HrPermission.EMPLOYEE_READ)
        return repo.plans(actor.tenantId, status)
    }

    suspend fun overdue(): List<OnboardingTask> {
        val actor = access.require(HrPermission.EMPLOYEE_READ)
        return repo.overdueTasks(actor.tenantId, today())
    }

    suspend fun completeTask(planId: UUID, taskId: UUID, expectedVersion: Long, notes: String?): OnboardingView {
        val actor = access.currentActor()
        val text = optionalText(notes, "notes", 2000)
        return uow.inTransaction {
            val plan = repo.findPlan(actor.tenantId, planId) ?: throw HrNotFoundException("Plan $planId no existe")
            if (plan.status != OnboardingStatus.ACTIVE) throw HrConflictException("El plan no está activo")
            val task = repo.tasks(actor.tenantId, planId).firstOrNull { it.id == taskId } ?: throw HrNotFoundException("Tarea $taskId no existe")
            if (task.done) throw HrConflictException("La tarea ya está completada")
            val emp = employee(actor, plan.employeeId)
            if (!canExecute(actor, emp, task)) throw HrForbiddenException("Esta tarea corresponde a ${task.assignee}")
            repo.updateTask(task.copy(done = true, notes = text, doneBy = actor.userId, doneAt = now()), expectedVersion) ?: conflict()
            val all = repo.tasks(actor.tenantId, planId)
            var current = plan
            if (all.all { it.done }) {
                current = repo.updatePlan(plan.copy(status = OnboardingStatus.COMPLETED, completedAt = now(), updatedAt = now()), plan.version) ?: conflict()
            }
            audit.record(event(actor, "ONBOARDING_TASK_DONE", emp.id, null, mapOf("taskId" to taskId.toString(), "title" to task.title,
                "planCompleted" to (current.status == OnboardingStatus.COMPLETED)), ENTITY_EMPLOYEE))
            OnboardingView(current, all)
        }
    }

    suspend fun cancel(planId: UUID, expectedVersion: Long, reason: String): OnboardingPlan {
        val actor = access.require(HrPermission.EMPLOYEE_WRITE)
        val why = optionalText(reason, "reason", 1000) ?: throw HrValidationException("reason es obligatorio")
        return uow.inTransaction {
            val plan = repo.findPlan(actor.tenantId, planId) ?: throw HrNotFoundException("Plan $planId no existe")
            if (plan.status != OnboardingStatus.ACTIVE) throw HrConflictException("El plan no está activo")
            val saved = repo.updatePlan(plan.copy(status = OnboardingStatus.CANCELLED, cancelReason = why, updatedAt = now()), expectedVersion) ?: conflict()
            audit.record(event(actor, "ONBOARDING_CANCELLED", plan.employeeId, null, mapOf("planId" to planId.toString(), "reason" to why), ENTITY_EMPLOYEE))
            saved
        }
    }

    // ---------------- Reglas internas ----------------

    private suspend fun latest(actor: HrActor, employeeId: UUID): OnboardingView? {
        val plan = repo.activePlan(actor.tenantId, employeeId) ?: repo.plansByEmployee(actor.tenantId, employeeId).firstOrNull() ?: return null
        return OnboardingView(plan, repo.tasks(actor.tenantId, plan.id))
    }

    private suspend fun canExecute(actor: HrActor, emp: EmployeeRecord, task: OnboardingTask): Boolean {
        if (actor.can(HrPermission.EMPLOYEE_WRITE)) return true
        val me = employees.findIdByUser(actor.tenantId, actor.userId) ?: return false
        return when (task.assignee) {
            OnboardingAssignee.EMPLOYEE -> me == emp.id
            OnboardingAssignee.MANAGER -> emp.managerId == me
            OnboardingAssignee.HR -> false
        }
    }

    private suspend fun ensureCanView(actor: HrActor, emp: EmployeeRecord) {
        if (actor.can(HrPermission.EMPLOYEE_READ)) return
        val me = employees.findIdByUser(actor.tenantId, actor.userId)
        if (me == null || (me != emp.id && emp.managerId != me)) throw HrForbiddenException("Sin acceso al onboarding de este colaborador")
    }

    private suspend fun employee(actor: HrActor, id: UUID) = employees.find(actor.tenantId, id) ?: throw HrNotFoundException("Colaborador $id no existe")

    private suspend fun checkPosition(actor: HrActor, positionId: UUID?) {
        if (positionId != null) org.findPosition(actor.tenantId, positionId) ?: throw HrValidationException("Cargo $positionId no existe")
    }

    private fun validateItems(items: List<OnboardingItem>): List<OnboardingItem> {
        if (items.isEmpty() || items.size > MAX_ITEMS) throw HrValidationException("La plantilla requiere entre 1 y $MAX_ITEMS tareas")
        return items.map {
            if (it.dueDays !in 0..MAX_DUE_DAYS) throw HrValidationException("dueDays debe estar entre 0 y $MAX_DUE_DAYS")
            OnboardingItem(requireName(it.title, "title"), it.category, it.assignee, it.dueDays, optionalText(it.description, "description", 1000))
        }.also { l -> if (l.map { it.title.lowercase() }.toSet().size != l.size) throw HrValidationException("Hay tareas repetidas") }
    }

    private fun snap(t: OnboardingTemplate) = mapOf("code" to t.code, "name" to t.name, "positionId" to t.positionId?.toString(), "items" to t.items.size, "active" to t.active)

    private fun conflict(): Nothing = throw HrConflictException("El registro fue modificado por otro usuario; recargue y reintente")

    private fun today() = LocalDate.now(DEFAULT_ZONE)

    companion object {
        const val ENTITY_TEMPLATE = "ONBOARDING_TEMPLATE"
        const val ENTITY_EMPLOYEE = "EMPLOYEE"
        const val MAX_ITEMS = 50
        const val MAX_DUE_DAYS = 180
        const val MAX_FUTURE_DAYS = 365L
    }
}
