package org.stuvvion.stuverp.core.service.gl

import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.enums.type.AccountType
import org.stuvvion.stuverp.core.model.erp.ErpPermission
import org.stuvvion.stuverp.core.model.gl.*
import org.stuvvion.stuverp.core.service.erp.ErpAccessService
import org.stuvvion.stuverp.core.model.hr.access.HrAuditEvent
import org.stuvvion.stuverp.core.port.output.gl.GlRepositoryPort
import org.stuvvion.stuverp.core.port.output.hr.HrAuditPort
import org.stuvvion.stuverp.core.port.output.hr.HrUnitOfWork
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

data class PostEntryCommand(
    val date: LocalDate, val description: String, val lines: List<JournalLine>,
    /** Origen y referencia idempotentes (p. ej. EINVOICE + clave de acceso): reintentos devuelven el asiento existente. */
    val source: String = "MANUAL", val sourceRef: String? = null,
)

/**
 * Libro mayor de partida doble. RBAC por permiso (ErpAccessService, fail-closed): GL_READ / GL_WRITE / GL_CLOSE. Asientos inmutables: se corrigen con reverso. Períodos cerrados no admiten asientos.
 */
@Service
class GlService(
    private val access: ErpAccessService,
    private val repo: GlRepositoryPort,
    private val audit: HrAuditPort,
    private val uow: HrUnitOfWork,
    @Qualifier("glClock") private val clock: Clock,
) {
    private data class Actor(val userId: UUID, val tenantId: UUID)

    private suspend fun actor(p: ErpPermission): Actor = access.require(p).let { Actor(it.userId, it.tenantId) }

    private suspend fun log(a: Actor, action: String, type: String, id: UUID, after: Map<String, Any?>) =
        audit.record(HrAuditEvent(UUID.randomUUID(), a.tenantId, a.userId, action, type, id, null, after, Instant.now(clock)))

    // ---------------- Plan de cuentas ----------------

    suspend fun seedChart(): Int {
        val a = actor(ErpPermission.GL_WRITE)
        return uow.inTransaction {
            val byCode = HashMap<String, GlAccount>()
            repo.accounts(a.tenantId, true).forEach { byCode[it.code] = it }
            var created = 0
            for (t in ChartTemplate.entries) {
                if (byCode.containsKey(t.code)) continue
                val acc = GlAccount(UUID.randomUUID(), a.tenantId, t.code, t.name, t.type, t.parentCode?.let { byCode[it]?.id }, t.level, t.postable, true)
                if (repo.insertAccount(acc)) { byCode[t.code] = acc; created++ }
            }
            log(a, "GL_CHART_SEEDED", "GL_ACCOUNT", a.tenantId, mapOf("created" to created))
            created
        }
    }

    suspend fun accounts(includeInactive: Boolean = false): List<GlAccount> = repo.accounts(actor(ErpPermission.GL_READ).tenantId, includeInactive)

    suspend fun createAccount(code: String, name: String, type: AccountType, postable: Boolean): GlAccount {
        val a = actor(ErpPermission.GL_WRITE)
        val c = code.trim()
        val n = name.trim()
        if (n.isEmpty() || n.length > 200) throw GlValidationException("nombre inválido (1 a 200 caracteres)")
        GlRules.validateCode(c, type)
        return uow.inTransaction {
            if (repo.accountByCode(a.tenantId, c) != null) throw GlConflictException("La cuenta $c ya existe")
            val parent = GlRules.parentCode(c)?.let {
                repo.accountByCode(a.tenantId, it) ?: throw GlValidationException("La cuenta padre $it no existe")
            }
            if (parent != null) {
                if (parent.postable) throw GlValidationException("La cuenta padre ${parent.code} es imputable: no puede tener subcuentas")
                if (parent.type != type) throw GlValidationException("El tipo debe coincidir con el de la cuenta padre (${parent.type})")
            }
            val acc = GlAccount(UUID.randomUUID(), a.tenantId, c, n, type, parent?.id, c.count { it == '.' } + 1, postable, true)
            if (!repo.insertAccount(acc)) throw GlConflictException("La cuenta $c ya existe")
            log(a, "GL_ACCOUNT_CREATED", "GL_ACCOUNT", acc.id, mapOf("code" to c, "type" to type.name))
            acc
        }
    }

    // ---------------- Asientos ----------------

    suspend fun post(cmd: PostEntryCommand): JournalEntry {
        val a = actor(ErpPermission.GL_WRITE)
        val desc = cmd.description.trim()
        if (desc.isEmpty() || desc.length > 500) throw GlValidationException("descripción inválida (1 a 500 caracteres)")
        val source = cmd.source.trim().uppercase()
        if (source == YEAR_CLOSE) throw GlValidationException("origen reservado para el cierre anual")
        if (!Regex("^[A-Z0-9_]{1,30}$").matches(source)) throw GlValidationException("origen inválido")
        val ref = cmd.sourceRef?.trim()?.takeIf { it.isNotEmpty() }
        if (ref != null && ref.length > 100) throw GlValidationException("referencia de origen demasiado larga")
        checkDate(cmd.date)
        GlRules.validateLines(cmd.lines)
        return uow.inTransaction { insertEntry(a, cmd.date, desc, source, ref, null, cmd.lines) }
    }

    /**
     * Contabilización automática desde otro módulo (inventario, facturación, nómina), dentro de la transacción del llamador.
     * No requiere GL_WRITE (el operador de bodega no es contador) pero sí un usuario autenticado del tenant; idempotente por source/sourceRef.
     * No está expuesta por REST. Devuelve null si el plan de cuentas aún no existe o falta alguna cuenta (contabilidad no habilitada).
     */
    suspend fun postAutomatic(date: LocalDate, description: String, source: String, sourceRef: String, lines: List<Pair<String, Pair<BigDecimal, BigDecimal>>>): JournalEntry? {
        val a = access.currentActor().let { Actor(it.userId, it.tenantId) }
        val accounts = lines.map { repo.accountByCode(a.tenantId, it.first) ?: return null }
        val jl = lines.mapIndexed { i, l -> JournalLine(accounts[i].id, l.second.first, l.second.second) }
        GlRules.validateLines(jl)
        return insertEntry(a, date, description.take(500), source, sourceRef, null, jl)
    }

    /** ¿La organización tiene esta cuenta? (contabilidad habilitada). Uso interno de otros módulos. */
    suspend fun hasAccount(code: String): Boolean = repo.accountByCode(access.currentActor().tenantId, code) != null

    /** Reverso: asiento simétrico que referencia al original; solo una vez por original. */
    suspend fun reverse(id: UUID, date: LocalDate, reason: String): JournalEntry {
        val a = actor(ErpPermission.GL_WRITE)
        val why = reason.trim()
        if (why.isEmpty() || why.length > 300) throw GlValidationException("el motivo del reverso es obligatorio (máx. 300 caracteres)")
        checkDate(date)
        return uow.inTransaction {
            val orig = repo.entry(a.tenantId, id) ?: throw GlNotFoundException("Asiento $id no existe")
            if (orig.source == YEAR_CLOSE) actor(ErpPermission.GL_CLOSE) // reabrir el ejercicio
            if (orig.reversalOf != null) throw GlConflictException("Un asiento de reverso no puede revertirse")
            if (date.isBefore(orig.date)) throw GlValidationException("la fecha del reverso no puede ser anterior al asiento original")
            insertEntry(a, date, "REVERSO #${orig.number}: $why", "REVERSAL", "rev:$id", id, GlRules.reverse(orig.lines))
        }
    }

    private suspend fun insertEntry(a: Actor, date: LocalDate, desc: String, source: String, ref: String?, reversalOf: UUID?, lines: List<JournalLine>): JournalEntry {
        if (ref != null) repo.entryBySource(a.tenantId, source, ref)?.let { return it } // idempotente
        if (repo.periodStatus(a.tenantId, date.year, date.monthValue) == PeriodStatus.CLOSED)
            throw GlConflictException("El período ${date.year}-%02d está cerrado".format(date.monthValue))
        val accounts = repo.accountsByIds(a.tenantId, lines.map { it.accountId }.toSet()).associateBy { it.id }
        lines.forEachIndexed { i, l ->
            val acc = accounts[l.accountId] ?: throw GlValidationException("línea ${i + 1}: cuenta inexistente")
            if (!acc.active) throw GlValidationException("línea ${i + 1}: la cuenta ${acc.code} está inactiva")
            if (!acc.postable) throw GlValidationException("línea ${i + 1}: la cuenta ${acc.code} no es imputable")
        }
        val e = JournalEntry(UUID.randomUUID(), a.tenantId, repo.nextEntryNumber(a.tenantId), date, desc, source, ref, reversalOf, a.userId, Instant.now(clock), lines)
        repo.insertEntry(e)
        log(a, if (reversalOf == null) "GL_ENTRY_POSTED" else "GL_ENTRY_REVERSED", "GL_ENTRY", e.id,
            mapOf("number" to e.number, "date" to date.toString(), "source" to source, "total" to lines.fold(BigDecimal.ZERO) { s, l -> s + l.debit }.toPlainString()))
        return e
    }

    suspend fun entry(id: UUID): JournalEntry = repo.entry(actor(ErpPermission.GL_READ).tenantId, id) ?: throw GlNotFoundException("Asiento $id no existe")

    suspend fun entries(from: LocalDate, to: LocalDate, limit: Int, offset: Int): List<JournalEntry> {
        checkRange(from, to)
        return repo.entries(actor(ErpPermission.GL_READ).tenantId, from, to, limit.coerceIn(1, 200), offset.coerceAtLeast(0))
    }

    // ---------------- Períodos ----------------

    suspend fun closePeriod(year: Int, month: Int) = changePeriod(year, month, PeriodStatus.CLOSED)
    suspend fun reopenPeriod(year: Int, month: Int) = changePeriod(year, month, PeriodStatus.OPEN)

    private suspend fun changePeriod(year: Int, month: Int, status: PeriodStatus) {
        val a = actor(ErpPermission.GL_CLOSE)
        if (year !in 2000..2100 || month !in 1..12) throw GlValidationException("período inválido")
        uow.inTransaction {
            repo.setPeriod(a.tenantId, year, month, status, a.userId)
            log(a, if (status == PeriodStatus.CLOSED) "GL_PERIOD_CLOSED" else "GL_PERIOD_REOPENED", "GL_PERIOD", UUID.nameUUIDFromBytes("${a.tenantId}-$year-$month".toByteArray()), mapOf("year" to year, "month" to month))
        }
    }

    /**
     * Cierre anual: traslada a "3.4 Resultado del ejercicio" los saldos de ingresos, costos y gastos pendientes al 31 de diciembre.
     * Lo registrado después en el año cerrado entra al volver a ejecutarlo; se deshace revirtiendo el asiento.
     */
    suspend fun closeYear(year: Int): JournalEntry {
        val a = actor(ErpPermission.GL_CLOSE)
        val end = if (year in 2000..2100) LocalDate.of(year, 12, 31) else throw GlValidationException("año inválido")
        if (!end.isBefore(LocalDate.now(clock))) throw GlValidationException("solo se puede cerrar un ejercicio terminado")
        return uow.inTransaction {
            repo.lockTenant(a.tenantId)
            val result = repo.accountByCode(a.tenantId, RESULT_ACCOUNT) ?: throw GlValidationException("Falta la cuenta $RESULT_ACCOUNT (resultado del ejercicio)")
            val types = repo.accounts(a.tenantId, true).associate { it.id to it.type }
            val lines = repo.totals(a.tenantId, null, end).filter { types[it.accountId] == AccountType.REVENUE || types[it.accountId] == AccountType.EXPENSE }
                .mapNotNull { offset(it.accountId, it.debit - it.credit) }
            if (lines.isEmpty()) throw GlConflictException("No hay saldos de resultados por cerrar en $year")
            val balancing = offset(result.id, lines.fold(BigDecimal.ZERO) { s, l -> s + l.debit - l.credit })
            insertEntry(a, end, "Cierre del ejercicio $year", YEAR_CLOSE, null, null, lines + listOfNotNull(balancing))
        }
    }

    /** Línea que deja en cero un saldo deudor neto [net]; null si ya está en cero. */
    private fun offset(accountId: UUID, net: BigDecimal): JournalLine? =
        if (net.signum() == 0) null else JournalLine(accountId, net.negate().max(BigDecimal.ZERO), net.max(BigDecimal.ZERO))

    private companion object {
        const val YEAR_CLOSE = "YEARCLOSE"
        const val RESULT_ACCOUNT = "3.4"
    }

    // ---------------- Reportes ----------------

    suspend fun trialBalance(from: LocalDate?, to: LocalDate): TrialBalance {
        val a = actor(ErpPermission.GL_READ)
        if (from != null) checkRange(from, to)
        return GlRules.trialBalance(from, to, repo.accounts(a.tenantId, true), repo.totals(a.tenantId, from, to))
    }

    suspend fun balanceSheet(date: LocalDate): BalanceSheet = GlRules.balanceSheet(date, trialBalance(null, date))

    suspend fun incomeStatement(from: LocalDate, to: LocalDate): IncomeStatement = GlRules.incomeStatement(from, to, trialBalance(from, to))

    suspend fun ledger(code: String, from: LocalDate, to: LocalDate): Pair<GlAccount, List<LedgerLine>> {
        val a = actor(ErpPermission.GL_READ)
        checkRange(from, to)
        val acc = repo.accountByCode(a.tenantId, code.trim()) ?: throw GlNotFoundException("Cuenta $code no existe")
        return acc to repo.ledger(a.tenantId, acc.id, from, to, 1000)
    }

    private fun checkDate(d: LocalDate) {
        val today = LocalDate.now(clock)
        if (d.year < 2000 || d.isAfter(today.plusDays(31))) throw GlValidationException("fecha fuera de rango")
    }

    private fun checkRange(from: LocalDate, to: LocalDate) {
        if (to.isBefore(from)) throw GlValidationException("rango de fechas inválido")
        if (java.time.temporal.ChronoUnit.DAYS.between(from, to) > 3700) throw GlValidationException("rango demasiado amplio")
    }
}
