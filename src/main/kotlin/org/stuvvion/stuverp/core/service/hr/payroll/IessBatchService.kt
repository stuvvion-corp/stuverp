package org.stuvvion.stuverp.core.service.hr.payroll

import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.model.hr.HrConflictException
import org.stuvvion.stuverp.core.model.hr.HrValidationException
import org.stuvvion.stuverp.core.model.hr.access.HrActor
import org.stuvvion.stuverp.core.model.hr.access.HrAuditEvent
import org.stuvvion.stuverp.core.model.hr.access.HrPermission
import org.stuvvion.stuverp.core.model.hr.employee.*
import org.stuvvion.stuverp.core.model.hr.payroll.*
import org.stuvvion.stuverp.core.port.output.hr.*
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService
import java.math.BigDecimal
import java.text.Normalizer
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.UUID

/** Movimientos de carga batch del IESS que el sistema sabe llenar con sus datos. */
enum class IessMovement { ENT, SAL, MSU, INS, PFM }

/** Códigos del anexo del IESS para avisos de entrada. El anexo no es público: los define la empresa. */
data class IessEntryCodes(val workday: String, val insurance: String, val employerType: String, val relation: String, val paymentOrigin: String)

data class IessBatchCommand(
    val ruc: String,
    val branch: String = "0001",
    /** ENT */
    val entry: IessEntryCodes? = null,
    /** ENT: código de actividad sectorial (13 dígitos) por colaborador. */
    val sectorCodes: Map<UUID, String> = emptyMap(),
    /** SAL: causa del anexo por tipo de salida. */
    val exitCauses: Map<UUID, String> = emptyMap(),
    /** SAL: solo cuando la salida es por fallecimiento. */
    val deathDates: Map<UUID, LocalDate> = emptyMap(),
    /** INS: causa del anexo. */
    val extraCause: String? = null,
)

data class IessOmission(val employeeId: UUID, val name: String, val reason: String)
data class IessBatchFile(val fileName: String, val records: Int, val content: String, val omitted: List<IessOmission>)

/**
 * Archivos planos de novedades para la carga batch del IESS, según los formatos publicados en
 * https://hl5.iess.gob.ec/emp/PrjEmpNovBatJSPhtml/ksempm1320b.html (ASCII, separador ';', punto decimal, un registro por afiliado).
 * Solo genera el archivo: una persona lo revisa y lo sube con la clave patronal. Quien no pueda reportarse sale en [IessBatchFile.omitted].
 */
@Service
class IessBatchService(
    private val access: HrAccessService,
    private val employees: EmployeeFileRepositoryPort,
    private val payroll: HrPayrollRepositoryPort,
    private val offboarding: HrOffboardingRepositoryPort,
    private val org: OrgStructureRepositoryPort,
    private val audit: HrAuditPort,
) {
    private val day = DateTimeFormatter.BASIC_ISO_DATE

    private inner class Batch(val period: YearMonth, val movement: IessMovement, val cmd: IessBatchCommand) {
        val lines = mutableListOf<String>()
        val omitted = mutableListOf<IessOmission>()

        fun omit(e: EmployeeRecord, reason: String) { omitted += IessOmission(e.id, "${e.lastName} ${e.firstName}", reason) }

        fun add(e: EmployeeRecord, vararg fields: String) {
            if (e.idType != IdType.CEDULA || !Regex("^[0-9]{10}$").matches(e.idNumber)) return omit(e, "el archivo exige cédula de 10 dígitos")
            lines += (listOf(cmd.ruc, cmd.branch, "%04d".format(period.year), "%02d".format(period.monthValue), movement.name, e.idNumber) + fields).joinToString(";")
        }
    }

    suspend fun generate(movement: IessMovement, period: YearMonth, cmd: IessBatchCommand): IessBatchFile {
        val actor = access.require(HrPermission.PAYROLL_READ)
        if (!Regex("^[0-9]{10}001$").matches(cmd.ruc)) throw HrValidationException("RUC inválido")
        if (!Regex("^[0-9]{4}$").matches(cmd.branch)) throw HrValidationException("la sucursal lleva 4 dígitos")
        if (period.year !in 2000..2100) throw HrValidationException("período inválido")
        val b = Batch(period, movement, cmd)
        when (movement) {
            IessMovement.ENT -> entries(actor, b)
            IessMovement.SAL -> exits(actor, b)
            IessMovement.MSU -> salaries(actor, b)
            IessMovement.INS -> extras(actor, b)
            IessMovement.PFM -> reserveFunds(actor, b)
        }
        audit.record(HrAuditEvent(UUID.randomUUID(), actor.tenantId, actor.userId, "IESS_BATCH_GENERATED", "IESS_BATCH", UUID.randomUUID(), null,
            mapOf("movement" to movement.name, "period" to period.toString(), "records" to b.lines.size, "omitted" to b.omitted.size), Instant.now()))
        return IessBatchFile("${movement.name}_${cmd.ruc}_${period.format(DateTimeFormatter.ofPattern("yyyyMM"))}.txt", b.lines.size,
            b.lines.joinToString("") { it + "\r\n" }, b.omitted)
    }

    private suspend fun entries(actor: HrActor, b: Batch) {
        val c = b.cmd.entry ?: throw HrValidationException("indique los códigos del anexo para el aviso de entrada")
        listOf(c.workday to 1, c.insurance to 1, c.employerType to 2, c.relation to 2, c.paymentOrigin to 1).forEach { (v, max) -> code(v, max) }
        if (!Regex("^[0-9]{2}$").matches(c.relation)) throw HrValidationException("la relación de trabajo lleva 2 dígitos")
        everyone(actor).filter { YearMonth.from(it.hireDate) == b.period }.forEach { e ->
            val sector = b.cmd.sectorCodes[e.id]
            val title = e.positionId?.let { org.findPosition(actor.tenantId, it)?.title }?.let(::ascii)?.take(64)?.trim()
            when {
                sector == null || !Regex("^[0-9]{13}$").matches(sector) -> b.omit(e, "falta el código sectorial de 13 dígitos")
                title.isNullOrEmpty() -> b.omit(e, "no tiene cargo asignado")
                (hireSalary(actor, e) ?: BigDecimal.ZERO).signum() <= 0 -> b.omit(e, "no tiene sueldo")
                else -> b.add(e, e.hireDate.format(day), LocalDate.now().format(day), c.workday, c.insurance, c.employerType, c.relation, title, sector,
                    money(hireSalary(actor, e)!!), c.paymentOrigin)
            }
        }
    }

    private suspend fun hireSalary(actor: HrActor, e: EmployeeRecord): BigDecimal? =
        employees.assignments(actor.tenantId, e.id).minByOrNull { it.effectiveFrom }?.baseSalary ?: e.baseSalary

    private suspend fun exits(actor: HrActor, b: Batch) {
        offboarding.closedBetween(actor.tenantId, b.period.atDay(1), b.period.atEndOfMonth()).sortedBy { it.lastWorkingDay }.forEach { s ->
            val e = employees.find(actor.tenantId, s.employeeId) ?: return@forEach
            val cause = b.cmd.exitCauses[s.typeId] ?: return@forEach b.omit(e, "falta la causa del IESS para su tipo de salida")
            code(cause, 1)
            b.add(e, s.lastWorkingDay.format(day), cause, b.cmd.deathDates[e.id]?.format(day) ?: "00000000")
        }
    }

    /** Cambios de sueldo con vigencia en el mes; el ingreso se reporta con ENT. */
    private suspend fun salaries(actor: HrActor, b: Batch) {
        everyone(actor).filter { it.status != EmployeeStatus.TERMINATED }.forEach { e ->
            val history = employees.assignments(actor.tenantId, e.id).sortedBy { it.effectiveFrom }
            val before = history.lastOrNull { it.effectiveFrom.isBefore(b.period.atDay(1)) }?.baseSalary ?: return@forEach
            val after = history.lastOrNull { YearMonth.from(it.effectiveFrom) == b.period }?.baseSalary ?: return@forEach
            if (after.compareTo(before) != 0) b.add(e, money(after))
        }
    }

    /** Horas extra, comisiones y bonos que integran la base de aportación, del rol aprobado. */
    private suspend fun extras(actor: HrActor, b: Batch) {
        val cause = b.cmd.extraCause ?: throw HrValidationException("indique la causa del anexo para los valores extras")
        code(cause, 1)
        approvedLines(actor, b.period).forEach { (e, line) ->
            val amount = line.entries.filter { it.kind == EntryKind.EARNING && it.code in EXTRA_CODES }.fold(BigDecimal.ZERO) { s, x -> s + x.amount }
            if (amount.signum() > 0) b.add(e, money(amount), cause)
        }
    }

    /** Fondos de reserva que se depositan en el IESS (los mensualizados se pagan en el rol y no van en este archivo). */
    private suspend fun reserveFunds(actor: HrActor, b: Batch) {
        approvedLines(actor, b.period).forEach { (e, line) ->
            val fund = line.entries.firstOrNull { it.code == "RESERVE_FUND" } ?: return@forEach
            if (fund.kind != EntryKind.PROVISION) return@forEach b.omit(e, "recibe el fondo de reserva en su rol")
            val base = line.entries.filter { it.kind == EntryKind.EARNING && (it.code in EXTRA_CODES || it.code == "SALARY" || it.code == "UNPAID_HOURS") }
                .fold(BigDecimal.ZERO) { s, x -> s + x.amount }
            b.add(e, money(base), "${b.period} A ${b.period}", "01", "G")
        }
    }

    private suspend fun approvedLines(actor: HrActor, period: YearMonth): List<Pair<EmployeeRecord, PayrollLine>> {
        val run = payroll.findRunByPeriod(actor.tenantId, period.atDay(1))
        if (run?.status != RunStatus.APPROVED) throw HrConflictException("El rol de $period no está aprobado")
        return payroll.lines(actor.tenantId, run.id).mapNotNull { l -> employees.find(actor.tenantId, l.employeeId)?.let { it to l } }.sortedBy { it.first.idNumber }
    }

    private suspend fun everyone(actor: HrActor): List<EmployeeRecord> {
        val out = mutableListOf<EmployeeRecord>()
        while (true) {
            val page = employees.list(actor.tenantId, EmployeeFilter(limit = PAGE, offset = out.size))
            out += page
            if (page.size < PAGE) return out.sortedBy { it.idNumber }
        }
    }

    private fun code(value: String, max: Int) {
        if (!Regex("^[A-Z0-9]{1,$max}$").matches(value)) throw HrValidationException("código del anexo inválido: '${value.take(5)}'")
    }

    private fun money(v: BigDecimal): String = v.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString()

    private fun ascii(v: String): String =
        Normalizer.normalize(v, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").replace(Regex("[^ -~]|;"), " ")

    private companion object {
        const val PAGE = 200
        val EXTRA_CODES = PayrollConcept.entries.filter { it.kind == ItemKind.EARNING && it.iessBase }.map { it.name }.toSet()
    }
}
