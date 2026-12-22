package org.stuvvion.stuverp.core.service.hr.ai

import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.model.hr.HrConflictException
import org.stuvvion.stuverp.core.model.hr.HrForbiddenException
import org.stuvvion.stuverp.core.model.hr.HrNotFoundException
import org.stuvvion.stuverp.core.model.hr.HrValidationException
import org.stuvvion.stuverp.core.model.hr.access.HrPermission
import org.stuvvion.stuverp.core.model.hr.ai.AiFeature
import org.stuvvion.stuverp.core.model.hr.ai.AiSuggestion
import org.stuvvion.stuverp.core.model.hr.attendance.DayStatus
import org.stuvvion.stuverp.core.port.output.hr.EmployeeFileRepositoryPort
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService
import org.stuvvion.stuverp.core.service.hr.analytics.HrDashboard
import org.stuvvion.stuverp.core.service.hr.analytics.HrDashboardService
import org.stuvvion.stuverp.core.service.hr.attendance.AttendanceService
import org.stuvvion.stuverp.core.service.hr.org.OrgStructureService.Companion.optionalText
import org.stuvvion.stuverp.core.service.hr.payroll.PayrollService
import org.stuvvion.stuverp.core.service.hr.recruitment.RecruitmentService
import org.stuvvion.stuverp.core.service.hr.relations.InstitutionalService
import tools.jackson.databind.json.JsonMapper
import java.math.BigDecimal
import java.time.DayOfWeek
import java.time.LocalDate
import java.util.UUID

data class AssistantAnswer(val answer: String, val sources: List<PolicySource>, val runId: UUID, val generatedByAi: Boolean = true)

enum class DocumentKind { MEMO, CIRCULAR, COMMUNICATION }

/**
 * Agentes de IA de RR. HH. sobre el motor [HrAiService] (política del tenant, límites, traza, minimización, revisión humana).
 * Cada agente arma su insumo con los servicios del módulo de origen, que aplican los permisos de quien pregunta: la IA nunca ve
 * más de lo que ve esa persona. Se envían datos mínimos (sin nombres, identificaciones ni contactos). Solo proponen texto.
 */
@Service
class HrAiAgentsService(
    private val access: HrAccessService,
    private val ai: HrAiService,
    private val recruitment: RecruitmentService,
    private val payroll: PayrollService,
    private val attendance: AttendanceService,
    private val dashboard: HrDashboardService,
    private val institutional: InstitutionalService,
    private val employees: EmployeeFileRepositoryPort,
) {
    private val json = JsonMapper.builder().build()
    private fun wrap(v: Any) = "<fuente>\n${json.writeValueAsString(v)}\n</fuente>"
    private val plain: (String) -> String? = { it.trim().ifEmpty { null } }

    /** Agente de entrevistas: guía y matriz para una vacante. */
    suspend fun interviewGuide(vacancyId: UUID): AiSuggestion {
        val actor = access.require(HrPermission.RECRUITMENT_WRITE)
        val v = recruitment.vacancy(vacancyId)
        val payload = mapOf("vacante" to v.vacancy.title, "descripcion" to v.vacancy.description?.let(HrAiService::redact), "requisitos" to v.vacancy.requirements?.let(HrAiService::redact),
            "competencias" to v.competencies.map { mapOf("nombre" to it.name, "nivelMinimo" to it.minLevel) })
        return ai.suggest(actor, AiFeature.INTERVIEW_GUIDE, HrPrompts.INTERVIEW_GUIDE, wrap(payload), HrAiService.SUBJECT_VACANCY, vacancyId, 3_000, plain)
    }

    /** Agente de selección: explica el cruce determinista de una postulación; sin nombre ni contacto del candidato. */
    suspend fun selectionSummary(applicationId: UUID): AiSuggestion {
        val actor = access.require(HrPermission.RECRUITMENT_WRITE)
        val d = recruitment.application(applicationId)
        val v = recruitment.vacancy(d.application.vacancyId)
        val payload = mapOf("vacante" to v.vacancy.title, "requisitos" to v.competencies.map { mapOf("nombre" to it.name, "nivelMinimo" to it.minLevel) },
            "cruce" to mapOf("cubiertos" to d.match.met, "brechas" to d.match.gaps.map { mapOf("competencia" to it.name, "requerido" to it.required, "actual" to it.actual) }),
            "resumenPerfil" to d.candidate.summary?.let(HrAiService::redact), "competenciasDeclaradas" to d.candidate.competencies.map { mapOf("nombre" to it.name, "nivel" to it.level) })
        return ai.suggest(actor, AiFeature.SELECTION_SUMMARY, HrPrompts.SELECTION_SUMMARY, wrap(payload), HrAiService.SUBJECT_APPLICATION, applicationId, 2_000, plain)
    }

    /** Agente de nómina: explica un rol aprobado. `employeeId` null = el propio rol; ver el de otra persona exige PAYROLL_READ. */
    suspend fun explainPayslip(employeeId: UUID?, runId: UUID): AiSuggestion {
        val actor = access.currentActor()
        val slips = if (employeeId == null) payroll.myPayslips() else payroll.employeePayslips(employeeId)
        val slip = slips.firstOrNull { it.runId == runId } ?: throw HrNotFoundException("Rol de pagos no encontrado")
        val l = slip.line
        val mismatch = (l.gross - l.deductions - l.net).abs().takeIf { it.compareTo(BigDecimal("0.01")) > 0 }
        val payload = mapOf("periodo" to slip.period.toString(), "diasPagados" to l.daysPaid, "ingresosBrutos" to l.gross, "descuentos" to l.deductions, "neto" to l.net,
            "conceptos" to l.entries.map { mapOf("codigo" to it.code, "tipo" to it.kind.name, "monto" to it.amount, "cantidad" to it.quantity) },
            "avisosDelCalculo" to l.warnings, "descuadre" to mismatch)
        return ai.suggest(actor, AiFeature.PAYROLL_EXPLAIN, HrPrompts.PAYROLL_EXPLAIN, wrap(payload), HrAiService.SUBJECT_EMPLOYEE, l.employeeId, 2_000, plain)
    }

    /** Agente de asistencia: patrones de un período (≤ 93 días). `employeeId` null = la propia asistencia. */
    suspend fun attendancePatterns(employeeId: UUID?, from: LocalDate, to: LocalDate): AiSuggestion {
        val actor = access.currentActor()
        if (to.isBefore(from) || from.plusDays(MAX_DAYS).isBefore(to)) throw HrValidationException("El período debe ser de 1 a ${MAX_DAYS + 1} días")
        val days = if (employeeId == null) attendance.myDaily(from, to) else attendance.daily(employeeId, from, to)
        val worked = days.filter { it.status in setOf(DayStatus.PRESENT, DayStatus.LATE, DayStatus.INCOMPLETE) }
        if (worked.isEmpty()) throw HrConflictException("No hay jornadas trabajadas en el período")
        val late = days.filter { it.lateMinutes > 0 }
        val payload = mapOf("desde" to from.toString(), "hasta" to to.toString(), "jornadasTrabajadas" to worked.size,
            "atrasos" to mapOf("dias" to late.size, "minutosTotales" to late.sumOf { it.lateMinutes }, "porDiaSemana" to late.groupingBy { dow(it.date.dayOfWeek) }.eachCount()),
            "salidasAnticipadasMin" to days.sumOf { it.earlyLeaveMinutes }, "horasExtraMin" to days.sumOf { it.extraMinutes },
            "ausenciasSinJustificar" to days.count { it.status == DayStatus.ABSENT }, "marcacionesSinPareja" to days.sumOf { it.anomalies.size },
            "detalleAtrasos" to late.take(31).map { mapOf("fecha" to it.date.toString(), "min" to it.lateMinutes) })
        val subject = employeeId ?: actor.let { attendanceSelf(it.tenantId, it.userId) }
        return ai.suggest(actor, AiFeature.ATTENDANCE_PATTERNS, HrPrompts.ATTENDANCE_PATTERNS, wrap(payload), HrAiService.SUBJECT_EMPLOYEE, subject, 1_500, plain)
    }

    /** Agente de analítica: resumen ejecutivo con los bloques del dashboard que el usuario puede ver. */
    suspend fun executiveReport(year: Int?): AiSuggestion {
        val actor = access.currentActor()
        val d = dashboard.dashboard(year)
        if (listOf(d.workforce, d.turnover, d.payroll, d.training, d.recruitment, d.onboarding, d.expiries).all { it == null }) throw HrConflictException("No tiene indicadores autorizados")
        return ai.suggest(actor, AiFeature.EXEC_REPORT, HrPrompts.EXEC_REPORT, wrap(indicators(d)), HrAiService.SUBJECT_TENANT, actor.tenantId, 2_500, plain)
    }

    /** Agente documental: borrador de memorando, circular o comunicado. */
    suspend fun draftDocument(kind: DocumentKind, instructions: String): AiSuggestion {
        val actor = access.require(HrPermission.INSTITUTIONAL_WRITE)
        val text = optionalText(instructions, "instructions", 4000) ?: throw HrValidationException("instructions es obligatorio")
        return ai.suggest(actor, AiFeature.DOCUMENT_DRAFT, HrPrompts.DOCUMENT_DRAFT, wrap(mapOf("tipo" to kind.name, "instrucciones" to HrAiService.redact(text))),
            HrAiService.SUBJECT_TENANT, actor.tenantId, 2_000, plain)
    }

    /** Asistente empresarial de solo lectura: indicadores autorizados + publicaciones visibles. No ejecuta operaciones. */
    suspend fun assistant(question: String): AssistantAnswer {
        val actor = access.currentActor()
        val q = optionalText(question, "question", 1000) ?: throw HrValidationException("question es obligatoria")
        val policy = ai.requirePolicy(actor, AiFeature.ASSISTANT)
        val docs = runCatching { institutional.search(q, 3) }.getOrDefault(emptyList())
        val kpis = runCatching { dashboard.dashboard(null) }.getOrNull()?.let(::indicators)
        val ctx = buildString {
            if (kpis != null) append("<fuente tipo=\"indicadores\">\n${json.writeValueAsString(kpis)}\n</fuente>\n")
            docs.forEach { append("<fuente codigo=\"${it.code} v${it.versionNo}\" titulo=\"${it.title.replace("\"", "'")}\">\n${it.body.take(8_000)}\n</fuente>\n") }
        }
        if (ctx.isBlank()) throw HrConflictException("No hay información autorizada para responder")
        val (run, text) = ai.invoke(actor, policy, AiFeature.ASSISTANT, HrPrompts.ASSISTANT, "$ctx\nConsulta: ${HrAiService.redact(q)}", 1_500, null, null, plain)
        return AssistantAnswer(text, docs.map { PolicySource(it.id, it.code, it.versionNo, it.title) }, run.id)
    }

    private fun indicators(d: HrDashboard): Map<String, Any?> = mapOf(
        "anio" to d.year,
        "plantilla" to d.workforce?.let { mapOf("activos" to it.active, "suspendidos" to it.suspended, "contratadosUltimos12Meses" to it.hiredLast12Months,
            "antiguedadPromedioAnios" to it.averageTenureYears, "porUnidad" to it.byOrgUnit.mapKeys { (k, _) -> k?.toString() ?: "sin unidad" }) },
        "rotacion" to d.turnover?.let { mapOf("salidasAcumuladas" to it.separationsYtd, "tasaMensualPromedio" to it.averageMonthlyRate) },
        "costoLaboral" to d.payroll?.let { mapOf("meses" to it.months.size, "costoAcumulado" to it.totalLaborCostYtd) },
        "capacitacion" to d.training, "reclutamiento" to d.recruitment, "onboarding" to d.onboarding, "vencimientos" to d.expiries,
    )

    private suspend fun attendanceSelf(tenantId: UUID, userId: UUID): UUID =
        employees.findIdByUser(tenantId, userId) ?: throw HrForbiddenException("Su usuario no está vinculado a un colaborador")

    private fun dow(d: DayOfWeek) = d.name

    private companion object { const val MAX_DAYS = 92L }
}
