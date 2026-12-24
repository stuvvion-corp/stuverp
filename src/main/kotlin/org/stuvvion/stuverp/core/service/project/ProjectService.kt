package org.stuvvion.stuverp.core.service.project

import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.model.erp.ErpPermission
import org.stuvvion.stuverp.core.model.gl.GlConflictException
import org.stuvvion.stuverp.core.model.gl.GlNotFoundException
import org.stuvvion.stuverp.core.model.gl.GlValidationException
import org.stuvvion.stuverp.core.model.hr.access.HrAuditEvent
import org.stuvvion.stuverp.core.model.project.*
import org.stuvvion.stuverp.core.port.output.hr.HrAuditPort
import org.stuvvion.stuverp.core.port.output.hr.HrUnitOfWork
import org.stuvvion.stuverp.core.port.output.project.ProjectRepositoryPort
import org.stuvvion.stuverp.core.port.output.receivables.ReceivablesRepositoryPort
import org.stuvvion.stuverp.core.service.erp.ErpAccessService
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

data class NewProject(
    val code: String, val name: String, val customerId: UUID?, val costCenterId: UUID?, val startDate: LocalDate, val endDate: LocalDate?,
    val budget: BigDecimal, val hourlyCost: BigDecimal,
)
data class ProjectDetail(val project: Project, val tasks: List<ProjectTask>, val summary: ProjectSummary)

/** Proyectos: tareas, horas y costo real contra presupuesto. Las horas las registra cada persona a su nombre. */
@Service
class ProjectService(
    private val access: ErpAccessService,
    private val repo: ProjectRepositoryPort,
    private val customers: ReceivablesRepositoryPort,
    private val audit: HrAuditPort,
    private val uow: HrUnitOfWork,
) {
    private suspend fun log(userId: UUID, tenantId: UUID, action: String, id: UUID, after: Map<String, Any?>) =
        audit.record(HrAuditEvent(UUID.randomUUID(), tenantId, userId, action, "PROJECT", id, null, after, Instant.now()))

    private fun money(v: BigDecimal, what: String): BigDecimal {
        if (v.signum() < 0 || v.scale() > 2 || v >= BigDecimal("1000000000000")) throw GlValidationException("$what inválido")
        return v.setScale(2)
    }

    suspend fun create(n: NewProject): Project {
        val a = access.require(ErpPermission.PRJ_WRITE)
        val code = n.code.trim().uppercase(); val name = n.name.trim()
        if (!Regex("^[A-Z0-9_-]{1,20}$").matches(code) || name.isEmpty() || name.length > 200) throw GlValidationException("código (A-Z, 0-9, _-, máx. 20) o nombre inválido")
        if (n.endDate != null && n.endDate.isBefore(n.startDate)) throw GlValidationException("el fin no puede ser anterior al inicio")
        val budget = money(n.budget, "presupuesto"); val rate = money(n.hourlyCost, "costo por hora")
        return uow.inTransaction {
            if (n.customerId != null) customers.customer(a.tenantId, n.customerId, false) ?: throw GlNotFoundException("Cliente no existe")
            if (n.costCenterId != null && !repo.costCenterExists(a.tenantId, n.costCenterId)) throw GlNotFoundException("Centro de costo no existe")
            val p = Project(UUID.randomUUID(), a.tenantId, code, name, n.customerId, n.costCenterId, n.startDate, n.endDate, budget, rate, ProjectStatus.PLANNED, a.userId)
            if (!repo.insert(p)) throw GlConflictException("Ya existe el proyecto $code")
            log(a.userId, a.tenantId, "PRJ_CREATED", p.id, mapOf("code" to code, "budget" to budget.toPlainString())); p
        }
    }

    suspend fun list(): List<Project> = repo.list(access.require(ErpPermission.PRJ_READ).tenantId)

    suspend fun detail(id: UUID): ProjectDetail {
        val t = access.require(ErpPermission.PRJ_READ).tenantId
        val p = repo.find(t, id, false) ?: throw GlNotFoundException("Proyecto no existe")
        val tasks = repo.tasks(t, id)
        val ledger = p.costCenterId?.let { repo.ledgerCost(t, it) } ?: BigDecimal.ZERO
        return ProjectDetail(p, tasks, ProjectRules.summary(p, tasks, ledger, LocalDate.now()))
    }

    suspend fun setStatus(id: UUID, status: ProjectStatus): Project {
        val a = access.require(ErpPermission.PRJ_WRITE)
        return uow.inTransaction {
            val p = open(a.tenantId, id)
            repo.setStatus(a.tenantId, id, status)
            log(a.userId, a.tenantId, "PRJ_STATUS", id, mapOf("from" to p.status.name, "to" to status.name)); p.copy(status = status)
        }
    }

    suspend fun addTask(projectId: UUID, title: String, dueDate: LocalDate?, estimatedHours: BigDecimal): ProjectTask {
        val a = access.require(ErpPermission.PRJ_WRITE)
        val text = title.trim()
        if (text.isEmpty() || text.length > 200) throw GlValidationException("título obligatorio (máx. 200)")
        if (estimatedHours.signum() < 0 || estimatedHours.scale() > 2 || estimatedHours > BigDecimal("100000")) throw GlValidationException("horas estimadas inválidas")
        return uow.inTransaction {
            open(a.tenantId, projectId)
            val task = ProjectTask(UUID.randomUUID(), projectId, text, dueDate, estimatedHours.setScale(2), TaskStatus.TODO)
            repo.insertTask(a.tenantId, task); task
        }
    }

    suspend fun setTaskStatus(taskId: UUID, status: TaskStatus) {
        val a = access.require(ErpPermission.PRJ_WRITE)
        uow.inTransaction {
            val task = repo.task(a.tenantId, taskId) ?: throw GlNotFoundException("Tarea no existe")
            open(a.tenantId, task.projectId)
            repo.setTaskStatus(a.tenantId, taskId, status)
        }
    }

    suspend fun logTime(taskId: UUID, date: LocalDate, hours: BigDecimal, note: String?): TimeEntry {
        val a = access.require(ErpPermission.WF_SUBMIT)
        if (hours.signum() <= 0 || hours.scale() > 2 || hours > DAY) throw GlValidationException("horas inválidas (más de 0 y hasta 24)")
        if (date.isAfter(LocalDate.now().plusDays(1))) throw GlValidationException("no se registran horas futuras")
        val text = note?.trim()?.takeIf { it.isNotEmpty() }?.also { if (it.length > 300) throw GlValidationException("nota demasiado larga") }
        return uow.inTransaction {
            val task = repo.task(a.tenantId, taskId) ?: throw GlNotFoundException("Tarea no existe")
            val p = repo.find(a.tenantId, task.projectId, true) ?: throw GlNotFoundException("Proyecto no existe")
            if (p.status != ProjectStatus.ACTIVE) throw GlConflictException("el proyecto no está activo (${p.status})")
            if (repo.lockDayHours(a.tenantId, a.userId, date) + hours > DAY) throw GlConflictException("superaría las 24 horas del día")
            val entry = TimeEntry(UUID.randomUUID(), taskId, a.userId, date, hours.setScale(2), text)
            repo.insertTime(a.tenantId, entry); entry
        }
    }

    suspend fun time(projectId: UUID): List<TimeEntry> {
        val t = access.require(ErpPermission.PRJ_READ).tenantId
        repo.find(t, projectId, false) ?: throw GlNotFoundException("Proyecto no existe")
        return repo.time(t, projectId)
    }

    private suspend fun open(tenantId: UUID, id: UUID): Project {
        val p = repo.find(tenantId, id, true) ?: throw GlNotFoundException("Proyecto no existe")
        if (p.status == ProjectStatus.CLOSED) throw GlConflictException("el proyecto está cerrado")
        return p
    }

    private companion object { val DAY = BigDecimal("24") }
}
