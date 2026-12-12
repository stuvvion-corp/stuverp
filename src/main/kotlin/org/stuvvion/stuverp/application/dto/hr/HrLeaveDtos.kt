package org.stuvvion.stuverp.application.dto.hr

import org.stuvvion.stuverp.core.model.hr.leave.CountMode
import org.stuvvion.stuverp.core.model.hr.leave.LeaveUnit
import org.stuvvion.stuverp.core.service.hr.leave.LeaveRequestCommand
import org.stuvvion.stuverp.core.service.hr.leave.LeaveTypeCommand
import org.stuvvion.stuverp.core.service.hr.leave.VacationPolicyCommand
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID

data class LeaveTypeRequest(
    val code: String,
    val name: String,
    val unit: LeaveUnit,
    val countMode: CountMode = CountMode.CALENDAR,
    val paid: Boolean,
    val deductsVacation: Boolean = false,
    val requiresDocument: Boolean = false,
    /** Solo en actualización. */
    val version: Long? = null,
    val active: Boolean = true,
) {
    fun toCommand() = LeaveTypeCommand(code, name, unit, countMode, paid, deductsVacation, requiresDocument)
}

data class VacationPolicyRequest(
    val effectiveFrom: LocalDate,
    val baseDays: Int,
    val extraAfterYears: Int,
    val extraDaysPerYear: Int,
    val maxExtraDays: Int,
    val legalReference: String? = null,
) {
    fun toCommand() = VacationPolicyCommand(effectiveFrom, baseDays, extraAfterYears, extraDaysPerYear, maxExtraDays, legalReference)
}

data class LeaveAdjustmentRequest(val days: BigDecimal, val reason: String)

data class LeaveRequestBody(
    val leaveTypeId: UUID,
    val startDate: LocalDate,
    val endDate: LocalDate,
    val startTime: LocalTime? = null,
    val endTime: LocalTime? = null,
    val reason: String? = null,
    val documentId: UUID? = null,
) {
    fun toCommand() = LeaveRequestCommand(leaveTypeId, startDate, endDate, startTime, endTime, reason, documentId)
}

data class LeaveDecisionRequest(val version: Long, val comment: String? = null)
