package org.stuvvion.stuverp.core.model.hr.attendance

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID

data class ScheduleDay(val dayOfWeek: DayOfWeek, val start: LocalTime, val end: LocalTime, val breakMinutes: Int) {
    val crossesMidnight get() = !end.isAfter(start)
    /** Minutos efectivos programados (tramo − descanso). */
    val scheduledMinutes: Long get() {
        val span = if (crossesMidnight) 24 * 60 - java.time.Duration.between(end, start).toMinutes() else java.time.Duration.between(start, end).toMinutes()
        return (span - breakMinutes).coerceAtLeast(0)
    }
}

/** Jornada semanal. La zona horaria define qué es "el día" y la hora de entrada esperada. */
data class WorkSchedule(
    val id: UUID,
    val tenantId: UUID,
    val code: String,
    val name: String,
    val timeZone: ZoneId,
    val toleranceMinutes: Int,
    val days: List<ScheduleDay>,
    val active: Boolean,
    val version: Long,
    val createdAt: Instant,
    val updatedAt: Instant,
) {
    fun day(d: DayOfWeek) = days.firstOrNull { it.dayOfWeek == d }

    fun auditSnapshot(): Map<String, Any?> = mapOf(
        "code" to code, "name" to name, "timeZone" to timeZone.id, "toleranceMinutes" to toleranceMinutes, "active" to active,
        "days" to days.joinToString(",") { "${it.dayOfWeek.value}:${it.start}-${it.end}/${it.breakMinutes}" }, "version" to version,
    )
}

data class EmployeeSchedule(
    val id: UUID,
    val tenantId: UUID,
    val employeeId: UUID,
    val scheduleId: UUID,
    val effectiveFrom: LocalDate,
    val effectiveTo: LocalDate?,
    val createdBy: UUID,
    val createdAt: Instant,
) {
    fun covers(date: LocalDate) = !date.isBefore(effectiveFrom) && (effectiveTo == null || !date.isAfter(effectiveTo))
}

data class Holiday(val id: UUID, val tenantId: UUID, val date: LocalDate, val name: String, val createdAt: Instant)

enum class PunchType { IN, OUT }

/** SELF: el propio colaborador (hora del servidor). MANUAL: RR. HH. con motivo. DEVICE: reloj/biométrico vía integración. */
enum class PunchSource { SELF, MANUAL, DEVICE }

data class Punch(
    val id: UUID,
    val tenantId: UUID,
    val employeeId: UUID,
    val at: Instant,
    val type: PunchType,
    val source: PunchSource,
    val externalId: String?,
    val latitude: Double?,
    val longitude: Double?,
    val ipAddress: String?,
    val reason: String?,
    val recordedBy: UUID,
    val voided: Boolean,
    val voidReason: String?,
    val createdAt: Instant,
) {
    fun auditSnapshot(): Map<String, Any?> = mapOf(
        "at" to at.toString(), "type" to type.name, "source" to source.name, "externalId" to externalId, "reason" to reason,
        "voided" to voided, "voidReason" to voidReason,
    )
}

enum class DayStatus { PRESENT, LATE, ABSENT, INCOMPLETE, HOLIDAY, REST_DAY, NO_SCHEDULE, PENDING, ON_LEAVE }

/**
 * Resumen diario calculado (no almacenado) a partir de jornada, feriados y marcaciones.
 * [extraMinutes] son minutos trabajados por encima de lo programado; su clasificación legal (suplementarias/extraordinarias)
 * la hace nómina con reglas parametrizadas, no este módulo.
 */
data class DailyAttendance(
    val date: LocalDate,
    val status: DayStatus,
    val scheduledStart: Instant?,
    val scheduledEnd: Instant?,
    val scheduledMinutes: Long,
    val holiday: String?,
    /** Ausencias aprobadas del día (día completo o por horas). */
    val leaves: List<String>,
    val firstIn: Instant?,
    val lastOut: Instant?,
    val workedMinutes: Long,
    val lateMinutes: Long,
    val earlyLeaveMinutes: Long,
    val extraMinutes: Long,
    /** Marcaciones sin pareja (p. ej. OUT sin IN previo). */
    val anomalies: List<String>,
)
