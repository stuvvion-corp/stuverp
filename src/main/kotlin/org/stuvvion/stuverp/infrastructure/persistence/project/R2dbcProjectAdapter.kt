package org.stuvvion.stuverp.infrastructure.persistence.project

import io.r2dbc.spi.Readable
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.reactor.awaitSingle
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.r2dbc.core.awaitOneOrNull
import org.springframework.r2dbc.core.awaitRowsUpdated
import org.springframework.r2dbc.core.flow
import org.springframework.stereotype.Component
import org.stuvvion.stuverp.core.model.project.*
import org.stuvvion.stuverp.core.port.output.project.ProjectRepositoryPort
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

/** Toda consulta filtra por tenant_id. */
@Component
class R2dbcProjectAdapter(@Qualifier("writeDatabaseClient") private val db: DatabaseClient) : ProjectRepositoryPort {
    private fun Readable.uuid(c: String) = get(c, UUID::class.java)!!
    private fun Readable.dec(c: String) = get(c, BigDecimal::class.java)!!
    private fun Readable.text(c: String) = get(c, String::class.java)!!
    private fun <T : Any> DatabaseClient.GenericExecuteSpec.bindOrNull(name: String, value: T?, type: Class<T>) =
        if (value == null) bindNull(name, type) else bind(name, value)

    private fun toProject(r: Readable) = Project(r.uuid("id"), r.uuid("tenant_id"), r.text("code"), r.text("name"), r.get("customer_id", UUID::class.java),
        r.get("cost_center_id", UUID::class.java), r.get("start_date", LocalDate::class.java)!!, r.get("end_date", LocalDate::class.java),
        r.dec("budget"), r.dec("hourly_cost"), ProjectStatus.valueOf(r.text("status")), r.uuid("created_by"))

    private fun toTask(r: Readable) = ProjectTask(r.uuid("id"), r.uuid("project_id"), r.text("title"), r.get("due_date", LocalDate::class.java),
        r.dec("estimated_hours"), TaskStatus.valueOf(r.text("status")), r.dec("logged"))

    private val taskSql = "SELECT k.*, COALESCE((SELECT SUM(e.hours) FROM prj_time e WHERE e.task_id = k.id), 0) AS logged FROM prj_tasks k WHERE k.tenant_id = :t"

    override suspend fun insert(p: Project): Boolean =
        db.sql("""INSERT INTO prj_projects (id, tenant_id, code, name, customer_id, cost_center_id, start_date, end_date, budget, hourly_cost, status, created_by)
                  VALUES (:id, :t, :c, :n, :cu, :cc, :s, :e, :b, :h, :st, :u) ON CONFLICT (tenant_id, code) DO NOTHING""")
            .bind("id", p.id).bind("t", p.tenantId).bind("c", p.code).bind("n", p.name).bind("s", p.startDate).bind("b", p.budget).bind("h", p.hourlyCost)
            .bind("st", p.status.name).bind("u", p.createdBy).bindOrNull("cu", p.customerId, UUID::class.java).bindOrNull("cc", p.costCenterId, UUID::class.java)
            .bindOrNull("e", p.endDate, LocalDate::class.java).fetch().awaitRowsUpdated() > 0

    override suspend fun find(tenantId: UUID, id: UUID, lock: Boolean): Project? =
        db.sql("SELECT * FROM prj_projects WHERE tenant_id = :t AND id = :id" + if (lock) " FOR UPDATE" else "").bind("t", tenantId).bind("id", id).map(::toProject).awaitOneOrNull()

    override suspend fun list(tenantId: UUID): List<Project> =
        db.sql("SELECT * FROM prj_projects WHERE tenant_id = :t ORDER BY status = 'CLOSED', code LIMIT 500").bind("t", tenantId).map(::toProject).flow().toList()

    override suspend fun setStatus(tenantId: UUID, id: UUID, status: ProjectStatus) {
        db.sql("UPDATE prj_projects SET status = :s WHERE tenant_id = :t AND id = :id").bind("s", status.name).bind("t", tenantId).bind("id", id).fetch().awaitRowsUpdated()
    }

    override suspend fun costCenterExists(tenantId: UUID, id: UUID): Boolean =
        db.sql("SELECT count(*) AS n FROM hr_cost_centers WHERE tenant_id = :t AND id = :id").bind("t", tenantId).bind("id", id)
            .map { r -> r.get("n", java.lang.Long::class.java)!!.toLong() }.awaitOneOrNull() == 1L

    override suspend fun insertTask(tenantId: UUID, t: ProjectTask) {
        db.sql("INSERT INTO prj_tasks (id, tenant_id, project_id, title, due_date, estimated_hours, status) VALUES (:id, :t, :p, :n, :d, :h, :s)")
            .bind("id", t.id).bind("t", tenantId).bind("p", t.projectId).bind("n", t.title).bind("h", t.estimatedHours).bind("s", t.status.name)
            .bindOrNull("d", t.dueDate, LocalDate::class.java).fetch().awaitRowsUpdated()
    }

    override suspend fun tasks(tenantId: UUID, projectId: UUID): List<ProjectTask> =
        db.sql("$taskSql AND k.project_id = :p ORDER BY k.due_date NULLS LAST, k.title").bind("t", tenantId).bind("p", projectId).map(::toTask).flow().toList()

    override suspend fun task(tenantId: UUID, taskId: UUID): ProjectTask? =
        db.sql("$taskSql AND k.id = :id").bind("t", tenantId).bind("id", taskId).map(::toTask).awaitOneOrNull()

    override suspend fun setTaskStatus(tenantId: UUID, taskId: UUID, status: TaskStatus) {
        db.sql("UPDATE prj_tasks SET status = :s WHERE tenant_id = :t AND id = :id").bind("s", status.name).bind("t", tenantId).bind("id", taskId).fetch().awaitRowsUpdated()
    }

    override suspend fun lockDayHours(tenantId: UUID, userId: UUID, date: LocalDate): BigDecimal {
        db.sql("SELECT pg_advisory_xact_lock(hashtext(:k))").bind("k", "prj-time:$tenantId:$userId:$date").fetch().rowsUpdated().awaitSingle()
        return db.sql("SELECT COALESCE(SUM(hours), 0) AS h FROM prj_time WHERE tenant_id = :t AND user_id = :u AND work_date = :d")
            .bind("t", tenantId).bind("u", userId).bind("d", date).map { r -> r.dec("h") }.awaitOneOrNull()!!
    }

    override suspend fun insertTime(tenantId: UUID, e: TimeEntry) {
        db.sql("INSERT INTO prj_time (id, tenant_id, task_id, user_id, work_date, hours, note) VALUES (:id, :t, :k, :u, :d, :h, :n)")
            .bind("id", e.id).bind("t", tenantId).bind("k", e.taskId).bind("u", e.userId).bind("d", e.date).bind("h", e.hours)
            .bindOrNull("n", e.note, String::class.java).fetch().awaitRowsUpdated()
    }

    override suspend fun time(tenantId: UUID, projectId: UUID): List<TimeEntry> =
        db.sql("SELECT e.* FROM prj_time e JOIN prj_tasks k ON k.id = e.task_id WHERE e.tenant_id = :t AND k.project_id = :p ORDER BY e.work_date DESC LIMIT 1000")
            .bind("t", tenantId).bind("p", projectId).map { r ->
                TimeEntry(r.uuid("id"), r.uuid("task_id"), r.uuid("user_id"), r.get("work_date", LocalDate::class.java)!!, r.dec("hours"), r.get("note", String::class.java))
            }.flow().toList()

    override suspend fun ledgerCost(tenantId: UUID, costCenterId: UUID): BigDecimal =
        db.sql("""SELECT COALESCE(SUM(l.debit - l.credit), 0) AS s FROM gl_journal_lines l JOIN gl_journal_entries e ON e.id = l.entry_id
                  JOIN gl_accounts a ON a.id = l.account_id
                  WHERE l.tenant_id = :t AND l.cost_center_id = :c AND a.type = 'EXPENSE' AND e.source <> 'YEARCLOSE'""")
            .bind("t", tenantId).bind("c", costCenterId).map { r -> r.dec("s") }.awaitOneOrNull()!!
}
