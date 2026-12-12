package org.stuvvion.stuverp.infrastructure.persistence.hr

import io.r2dbc.spi.Readable
import kotlinx.coroutines.flow.toList
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.r2dbc.core.awaitOne
import org.springframework.r2dbc.core.awaitOneOrNull
import org.springframework.r2dbc.core.awaitRowsUpdated
import org.springframework.r2dbc.core.flow
import org.springframework.stereotype.Component
import org.stuvvion.stuverp.core.model.hr.attendance.*
import org.stuvvion.stuverp.core.port.output.hr.HrAttendanceRepositoryPort
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID

@Component
class R2dbcHrAttendanceAdapter(@Qualifier("writeDatabaseClient") private val db: DatabaseClient) : HrAttendanceRepositoryPort {

    // ---------------- Jornadas ----------------

    override suspend fun findSchedule(tenantId: UUID, id: UUID): WorkSchedule? {
        val head = db.sql("SELECT * FROM hr_work_schedules WHERE tenant_id = :t AND id = :id")
            .bind("t", tenantId).bind("id", id).map(::toScheduleHead).awaitOneOrNull() ?: return null
        return head.copy(days = days(listOf(id))[id].orEmpty())
    }

    override suspend fun listSchedules(tenantId: UUID, includeInactive: Boolean): List<WorkSchedule> {
        val heads = db.sql("SELECT * FROM hr_work_schedules WHERE tenant_id = :t AND (active OR :all) ORDER BY code")
            .bind("t", tenantId).bind("all", includeInactive).map(::toScheduleHead).flow().toList()
        if (heads.isEmpty()) return heads
        val byId = days(heads.map { it.id })
        return heads.map { it.copy(days = byId[it.id].orEmpty()) }
    }

    private suspend fun days(ids: List<UUID>): Map<UUID, List<ScheduleDay>> =
        db.sql("SELECT * FROM hr_work_schedule_days WHERE schedule_id = ANY(:ids) ORDER BY day_of_week")
            .bind("ids", ids.toTypedArray())
            .map { r -> r.uuid("schedule_id") to ScheduleDay(DayOfWeek.of(r.get("day_of_week", java.lang.Short::class.java)!!.toInt()),
                r.get("start_time", LocalTime::class.java)!!, r.get("end_time", LocalTime::class.java)!!, r.int("break_minutes")) }
            .flow().toList().groupBy({ it.first }, { it.second })

    override suspend fun scheduleCodeExists(tenantId: UUID, code: String, excludeId: UUID?): Boolean =
        db.sql("SELECT COUNT(*) AS n FROM hr_work_schedules WHERE tenant_id = :t AND code = :c AND (CAST(:ex AS uuid) IS NULL OR id <> :ex)")
            .bind("t", tenantId).bind("c", code).bindOrNull("ex", excludeId, UUID::class.java)
            .map { r -> r.long("n") }.awaitOne() > 0

    override suspend fun insertSchedule(s: WorkSchedule) {
        db.sql(
            """INSERT INTO hr_work_schedules (id, tenant_id, code, name, time_zone, tolerance_minutes, active, version, created_at, updated_at)
               VALUES (:id, :t, :code, :name, :tz, :tol, :active, :v, :c, :u)"""
        ).bind("id", s.id).bind("t", s.tenantId).bind("code", s.code).bind("name", s.name).bind("tz", s.timeZone.id)
            .bind("tol", s.toleranceMinutes).bind("active", s.active).bind("v", s.version)
            .bind("c", s.createdAt.toOffset()).bind("u", s.updatedAt.toOffset()).fetch().awaitRowsUpdated()
        insertDays(s.id, s.days)
    }

    override suspend fun updateSchedule(s: WorkSchedule, expectedVersion: Long): WorkSchedule? {
        val n = db.sql(
            """UPDATE hr_work_schedules SET code = :code, name = :name, time_zone = :tz, tolerance_minutes = :tol, active = :active,
                   version = version + 1, updated_at = :u
               WHERE tenant_id = :t AND id = :id AND version = :v"""
        ).bind("code", s.code).bind("name", s.name).bind("tz", s.timeZone.id).bind("tol", s.toleranceMinutes).bind("active", s.active)
            .bind("u", s.updatedAt.toOffset()).bind("t", s.tenantId).bind("id", s.id).bind("v", expectedVersion)
            .fetch().awaitRowsUpdated()
        if (n == 0L) return null
        db.sql("DELETE FROM hr_work_schedule_days WHERE schedule_id = :id").bind("id", s.id).fetch().awaitRowsUpdated()
        insertDays(s.id, s.days)
        return s.copy(version = expectedVersion + 1)
    }

    private suspend fun insertDays(scheduleId: UUID, days: List<ScheduleDay>) {
        days.forEach { d ->
            db.sql("INSERT INTO hr_work_schedule_days (schedule_id, day_of_week, start_time, end_time, break_minutes) VALUES (:s, :d, :st, :en, :b)")
                .bind("s", scheduleId).bind("d", d.dayOfWeek.value.toShort()).bind("st", d.start).bind("en", d.end).bind("b", d.breakMinutes)
                .fetch().awaitRowsUpdated()
        }
    }

    override suspend fun countOpenAssignments(tenantId: UUID, scheduleId: UUID): Int =
        db.sql("SELECT COUNT(*) AS n FROM hr_employee_schedules WHERE tenant_id = :t AND schedule_id = :s AND effective_to IS NULL")
            .bind("t", tenantId).bind("s", scheduleId).map { r -> r.long("n") }.awaitOne().toInt()

    private fun toScheduleHead(r: Readable) = WorkSchedule(
        r.uuid("id"), r.uuid("tenant_id"), r.string("code"), r.string("name"), ZoneId.of(r.string("time_zone")), r.int("tolerance_minutes"),
        emptyList(), r.bool("active"), r.long("version"), r.instant("created_at"), r.instant("updated_at"),
    )

    // ---------------- Horario del colaborador ----------------

    override suspend fun employeeSchedules(tenantId: UUID, employeeId: UUID): List<EmployeeSchedule> =
        db.sql("SELECT * FROM hr_employee_schedules WHERE tenant_id = :t AND employee_id = :e ORDER BY effective_from DESC")
            .bind("t", tenantId).bind("e", employeeId)
            .map { r -> EmployeeSchedule(r.uuid("id"), r.uuid("tenant_id"), r.uuid("employee_id"), r.uuid("schedule_id"),
                r.get("effective_from", LocalDate::class.java)!!, r.get("effective_to", LocalDate::class.java), r.uuid("created_by"), r.instant("created_at")) }
            .flow().toList()

    override suspend fun insertEmployeeSchedule(a: EmployeeSchedule) {
        db.sql(
            """INSERT INTO hr_employee_schedules (id, tenant_id, employee_id, schedule_id, effective_from, effective_to, created_by, created_at)
               VALUES (:id, :t, :e, :s, :f, :to, :by, :at)"""
        ).bind("id", a.id).bind("t", a.tenantId).bind("e", a.employeeId).bind("s", a.scheduleId).bind("f", a.effectiveFrom)
            .bindOrNull("to", a.effectiveTo, LocalDate::class.java).bind("by", a.createdBy).bind("at", a.createdAt.toOffset())
            .fetch().awaitRowsUpdated()
    }

    override suspend fun closeEmployeeSchedule(tenantId: UUID, id: UUID, effectiveTo: LocalDate) {
        db.sql("UPDATE hr_employee_schedules SET effective_to = :to WHERE tenant_id = :t AND id = :id AND effective_to IS NULL")
            .bind("to", effectiveTo).bind("t", tenantId).bind("id", id).fetch().awaitRowsUpdated()
    }

    // ---------------- Feriados ----------------

    override suspend fun holidays(tenantId: UUID, from: LocalDate, to: LocalDate): List<Holiday> =
        db.sql("SELECT * FROM hr_holidays WHERE tenant_id = :t AND holiday_on BETWEEN :f AND :to ORDER BY holiday_on")
            .bind("t", tenantId).bind("f", from).bind("to", to).map(::toHoliday).flow().toList()

    override suspend fun insertHoliday(h: Holiday) {
        db.sql("INSERT INTO hr_holidays (id, tenant_id, holiday_on, name, created_at) VALUES (:id, :t, :d, :n, :at)")
            .bind("id", h.id).bind("t", h.tenantId).bind("d", h.date).bind("n", h.name).bind("at", h.createdAt.toOffset())
            .fetch().awaitRowsUpdated()
    }

    override suspend fun deleteHoliday(tenantId: UUID, id: UUID): Holiday? =
        db.sql("DELETE FROM hr_holidays WHERE tenant_id = :t AND id = :id RETURNING *")
            .bind("t", tenantId).bind("id", id).map(::toHoliday).awaitOneOrNull()

    private fun toHoliday(r: Readable) =
        Holiday(r.uuid("id"), r.uuid("tenant_id"), r.get("holiday_on", LocalDate::class.java)!!, r.string("name"), r.instant("created_at"))

    // ---------------- Marcaciones ----------------

    override suspend fun punches(tenantId: UUID, employeeId: UUID, from: Instant, to: Instant): List<Punch> =
        db.sql("SELECT * FROM hr_attendance_punches WHERE tenant_id = :t AND employee_id = :e AND punched_at >= :f AND punched_at < :to ORDER BY punched_at")
            .bind("t", tenantId).bind("e", employeeId).bind("f", from.toOffset()).bind("to", to.toOffset()).map(::toPunch).flow().toList()

    override suspend fun lastPunch(tenantId: UUID, employeeId: UUID): Punch? =
        db.sql("SELECT * FROM hr_attendance_punches WHERE tenant_id = :t AND employee_id = :e AND NOT voided ORDER BY punched_at DESC LIMIT 1")
            .bind("t", tenantId).bind("e", employeeId).map(::toPunch).awaitOneOrNull()

    override suspend fun findPunch(tenantId: UUID, id: UUID): Punch? =
        db.sql("SELECT * FROM hr_attendance_punches WHERE tenant_id = :t AND id = :id")
            .bind("t", tenantId).bind("id", id).map(::toPunch).awaitOneOrNull()

    override suspend fun insertPunch(p: Punch): Boolean =
        db.sql(
            """INSERT INTO hr_attendance_punches (id, tenant_id, employee_id, punched_at, punch_type, source, external_id, latitude, longitude,
                   ip_address, reason, recorded_by, voided, void_reason, created_at)
               VALUES (:id, :t, :e, :at, :type, :src, :ext, :lat, :lon, :ip, :reason, :by, :voided, :vr, :c)
               ON CONFLICT (tenant_id, source, external_id) WHERE external_id IS NOT NULL DO NOTHING"""
        ).bind("id", p.id).bind("t", p.tenantId).bind("e", p.employeeId).bind("at", p.at.toOffset()).bind("type", p.type.name)
            .bind("src", p.source.name).bindOrNull("ext", p.externalId, String::class.java)
            .bindOrNull("lat", p.latitude, java.lang.Double::class.java).bindOrNull("lon", p.longitude, java.lang.Double::class.java)
            .bindOrNull("ip", p.ipAddress, String::class.java).bindOrNull("reason", p.reason, String::class.java).bind("by", p.recordedBy)
            .bind("voided", p.voided).bindOrNull("vr", p.voidReason, String::class.java).bind("c", p.createdAt.toOffset())
            .fetch().awaitRowsUpdated() > 0

    override suspend fun voidPunch(tenantId: UUID, id: UUID, reason: String): Boolean =
        db.sql("UPDATE hr_attendance_punches SET voided = TRUE, void_reason = :r WHERE tenant_id = :t AND id = :id AND NOT voided")
            .bind("r", reason).bind("t", tenantId).bind("id", id).fetch().awaitRowsUpdated() > 0

    private fun toPunch(r: Readable) = Punch(
        r.uuid("id"), r.uuid("tenant_id"), r.uuid("employee_id"), r.instant("punched_at"), PunchType.valueOf(r.string("punch_type")),
        PunchSource.valueOf(r.string("source")), r.stringOrNull("external_id"), r.get("latitude", java.lang.Double::class.java)?.toDouble(),
        r.get("longitude", java.lang.Double::class.java)?.toDouble(), r.stringOrNull("ip_address"), r.stringOrNull("reason"),
        r.uuid("recorded_by"), r.bool("voided"), r.stringOrNull("void_reason"), r.instant("created_at"),
    )
}
