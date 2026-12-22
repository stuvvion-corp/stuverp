package org.stuvvion.stuverp.core.service.hr.analytics

import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.model.hr.HrForbiddenException
import org.stuvvion.stuverp.core.model.hr.HrValidationException
import org.stuvvion.stuverp.core.model.hr.access.HrPermission
import org.stuvvion.stuverp.core.model.hr.employee.EmployeeFilter
import org.stuvvion.stuverp.core.model.hr.employee.EmployeeRecord
import org.stuvvion.stuverp.core.model.hr.employee.EmployeeStatus
import org.stuvvion.stuverp.core.model.hr.offboarding.TurnoverMonth
import org.stuvvion.stuverp.core.model.hr.onboarding.OnboardingStatus
import org.stuvvion.stuverp.core.model.hr.payroll.RunStatus
import org.stuvvion.stuverp.core.model.hr.recruitment.VacancyStatus
import org.stuvvion.stuverp.core.port.output.hr.EmployeeFileRepositoryPort
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService
import org.stuvvion.stuverp.core.service.hr.attendance.AttendanceService.Companion.DEFAULT_ZONE
import org.stuvvion.stuverp.core.service.hr.contract.ContractService
import org.stuvvion.stuverp.core.service.hr.development.DevelopmentService
import org.stuvvion.stuverp.core.service.hr.employee.EmployeeProfileService
import org.stuvvion.stuverp.core.service.hr.offboarding.OffboardingService
import org.stuvvion.stuverp.core.service.hr.onboarding.OnboardingService
import org.stuvvion.stuverp.core.service.hr.payroll.PayrollService
import org.stuvvion.stuverp.core.service.hr.recruitment.RecruitmentService
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.UUID

data class WorkforceKpi(val active: Int, val suspended: Int, val byOrgUnit: Map<UUID?, Int>, val hiredLast12Months: Int, val averageTenureYears: BigDecimal)
data class TurnoverKpi(val months: List<TurnoverMonth>, val separationsYtd: Int, val averageMonthlyRate: BigDecimal)
data class PayrollMonthKpi(val period: LocalDate, val status: RunStatus, val employees: Int, val gross: BigDecimal, val net: BigDecimal, val employerCost: BigDecimal)
data class PayrollKpi(val months: List<PayrollMonthKpi>, val totalLaborCostYtd: BigDecimal)
data class TrainingKpi(val totalHours: BigDecimal, val trainedEmployees: Int, val avgHoursPerTrainedEmployee: BigDecimal)
data class RecruitmentKpi(val openVacancies: Int, val activeApplications: Int, val applicationsByStage: Map<String, Int>)
data class OnboardingKpi(val activePlans: Int, val overdueTasks: Int)
data class ExpiryKpi(val contractsExpiring: Int?, val certificationsExpiring: Int?, val days: Int)

/**
 * Dashboard ejecutivo de RR. HH. (sección 11): reúne indicadores de los módulos. Cada bloque exige el permiso del módulo de origen;
 * sin permiso el bloque va en `null` (no se filtra información). Los montos de nómina solo los ve quien tiene `PAYROLL_READ`.
 */
data class HrDashboard(
    val year: Int,
    val workforce: WorkforceKpi?, val turnover: TurnoverKpi?, val payroll: PayrollKpi?, val training: TrainingKpi?,
    val recruitment: RecruitmentKpi?, val onboarding: OnboardingKpi?, val expiries: ExpiryKpi?,
)

@Service
class HrDashboardService(
    private val access: HrAccessService,
    private val employees: EmployeeFileRepositoryPort,
    private val offboarding: OffboardingService,
    private val payroll: PayrollService,
    private val development: DevelopmentService,
    private val recruitment: RecruitmentService,
    private val onboarding: OnboardingService,
    private val contracts: ContractService,
    private val profile: EmployeeProfileService,
) {
    suspend fun dashboard(year: Int?, expiryDays: Int = 30): HrDashboard {
        val actor = access.currentActor()
        val today = LocalDate.now(DEFAULT_ZONE)
        val y = year ?: today.year
        if (y !in 2000..2100 || expiryDays !in 1..365) throw HrValidationException("Parámetros fuera de rango")
        return HrDashboard(
            y,
            section(actor.can(HrPermission.EMPLOYEE_READ)) { workforce(actor.tenantId, today) },
            section(actor.can(HrPermission.OFFBOARDING_READ)) { turnover(y) },
            section(actor.can(HrPermission.PAYROLL_READ)) { payroll(y) },
            section(actor.can(HrPermission.DEVELOPMENT_READ)) { training(y) },
            section(actor.can(HrPermission.RECRUITMENT_READ)) { recruitment() },
            section(actor.can(HrPermission.EMPLOYEE_READ)) { OnboardingKpi(onboarding.plans(OnboardingStatus.ACTIVE).size, onboarding.overdue().size) },
            ExpiryKpi(
                section(actor.can(HrPermission.CONTRACT_READ)) { contracts.expiring(expiryDays).size },
                section(actor.can(HrPermission.EMPLOYEE_READ)) { profile.expiringCertifications(expiryDays).size },
                expiryDays,
            ).takeIf { it.contractsExpiring != null || it.certificationsExpiring != null },
        )
    }

    private suspend fun <T> section(allowed: Boolean, block: suspend () -> T): T? =
        if (!allowed) null else try { block() } catch (e: HrForbiddenException) { null }

    private suspend fun workforce(tenantId: UUID, today: LocalDate): WorkforceKpi {
        val all = mutableListOf<EmployeeRecord>()
        var offset = 0
        while (true) {
            val page = employees.list(tenantId, EmployeeFilter(limit = PAGE, offset = offset))
            all += page
            if (page.size < PAGE) break
            offset += PAGE
        }
        val active = all.filter { it.status == EmployeeStatus.ACTIVE }
        val days = active.sumOf { ChronoUnit.DAYS.between(it.hireDate, today).coerceAtLeast(0) }
        val avg = if (active.isEmpty()) BigDecimal.ZERO.setScale(2) else BigDecimal(days).divide(BigDecimal(active.size) * BigDecimal("365.25"), 2, RoundingMode.HALF_UP)
        return WorkforceKpi(active.size, all.count { it.status == EmployeeStatus.SUSPENDED }, active.groupingBy { it.orgUnitId }.eachCount(),
            active.count { !it.hireDate.isBefore(today.minusMonths(12)) }, avg)
    }

    private suspend fun turnover(year: Int): TurnoverKpi {
        val months = offboarding.turnover(year)
        val avg = if (months.isEmpty()) BigDecimal.ZERO.setScale(4) else months.fold(BigDecimal.ZERO) { a, m -> a + m.rate }.divide(BigDecimal(months.size), 4, RoundingMode.HALF_UP)
        return TurnoverKpi(months, months.sumOf { it.separations }, avg)
    }

    private suspend fun payroll(year: Int): PayrollKpi {
        val runs = payroll.runs(year).filter { it.status == RunStatus.APPROVED }.sortedBy { it.period }
        val months = runs.map { PayrollMonthKpi(it.period, it.status, it.employees, it.totalGross, it.totalNet, it.totalGross + it.totalEmployer) }
        return PayrollKpi(months, months.fold(BigDecimal.ZERO) { a, m -> a + m.employerCost })
    }

    private suspend fun training(year: Int): TrainingKpi {
        val rows = development.trainingHours(year)
        val total = rows.fold(BigDecimal.ZERO) { a, r -> a + r.hours }
        val avg = if (rows.isEmpty()) BigDecimal.ZERO.setScale(2) else total.divide(BigDecimal(rows.size), 2, RoundingMode.HALF_UP)
        return TrainingKpi(total, rows.size, avg)
    }

    private suspend fun recruitment(): RecruitmentKpi {
        val open = recruitment.vacancies(VacancyStatus.OPEN)
        val apps = open.flatMap { recruitment.applications(it.id) }.filter { it.application.status == org.stuvvion.stuverp.core.model.hr.recruitment.ApplicationStatus.ACTIVE }
        return RecruitmentKpi(open.size, apps.size, apps.groupingBy { it.stage.name }.eachCount())
    }

    private companion object { const val PAGE = 200 }
}
