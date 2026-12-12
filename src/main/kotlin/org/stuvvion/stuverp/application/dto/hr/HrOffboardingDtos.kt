package org.stuvvion.stuverp.application.dto.hr

import org.stuvvion.stuverp.core.model.hr.offboarding.AdjustmentKind
import org.stuvvion.stuverp.core.model.hr.offboarding.TaskKind
import org.stuvvion.stuverp.core.service.hr.offboarding.SeparationTypeCommand
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

data class SeparationTypeRequest(
    val code: String,
    val name: String,
    val selfService: Boolean = false,
    val paysUnusedVacation: Boolean = true,
    val severanceRatePerYear: BigDecimal? = null,
    val indemnityEnabled: Boolean = false,
    val indemnityYearsThreshold: Int? = null,
    val indemnityMinMonths: BigDecimal? = null,
    val indemnityMonthsPerYear: BigDecimal? = null,
    val indemnityMaxMonths: BigDecimal? = null,
    val roundUpPartialYears: Boolean = false,
    val legalReference: String? = null,
    val version: Long? = null,
    val active: Boolean = true,
) {
    fun toCommand() = SeparationTypeCommand(code, name, selfService, paysUnusedVacation, severanceRatePerYear, indemnityEnabled,
        indemnityYearsThreshold, indemnityMinMonths, indemnityMonthsPerYear, indemnityMaxMonths, roundUpPartialYears, legalReference)
}

data class SeparationRequest(val employeeId: UUID, val typeId: UUID, val noticeDate: LocalDate, val lastWorkingDay: LocalDate, val reason: String? = null)

data class ResignationRequest(val typeId: UUID, val lastWorkingDay: LocalDate, val reason: String? = null)

data class VersionedComment(val version: Long, val comment: String? = null)

data class SeparationTaskRequest(val kind: TaskKind, val description: String)

data class SeparationAdjustmentRequest(val kind: AdjustmentKind, val amount: BigDecimal, val description: String)
