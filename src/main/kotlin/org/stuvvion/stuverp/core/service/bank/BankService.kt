package org.stuvvion.stuverp.core.service.bank

import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.enums.type.AccountType
import org.stuvvion.stuverp.core.model.bank.*
import org.stuvvion.stuverp.core.model.erp.ErpPermission
import org.stuvvion.stuverp.core.service.erp.ErpAccessService
import org.stuvvion.stuverp.core.model.gl.*
import org.stuvvion.stuverp.core.model.hr.access.HrAuditEvent
import org.stuvvion.stuverp.core.port.output.bank.BankRepositoryPort
import org.stuvvion.stuverp.core.port.output.gl.GlRepositoryPort
import org.stuvvion.stuverp.core.port.output.hr.HrAuditPort
import org.stuvvion.stuverp.core.port.output.hr.HrUnitOfWork
import org.stuvvion.stuverp.core.service.gl.GlService
import org.stuvvion.stuverp.core.service.gl.PostEntryCommand
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

data class ImportResult(val imported: Int, val duplicates: Int)

/**
 * Bancos y conciliación sobre el libro mayor. RBAC por permiso BANK_READ / BANK_WRITE (fail-closed). Nunca se guarda el número de cuenta completo.
 * La conciliación automática es conservadora (1 a 1, mismo importe, fecha cercana, sin ambigüedad); lo dudoso lo decide una persona.
 */
@Service
class BankService(
    private val access: ErpAccessService,
    private val repo: BankRepositoryPort,
    private val glRepo: GlRepositoryPort,
    private val gl: GlService,
    private val audit: HrAuditPort,
    private val uow: HrUnitOfWork,
) {
    private data class Actor(val userId: UUID, val tenantId: UUID)

    private suspend fun actor(p: ErpPermission): Actor = access.require(p).let { Actor(it.userId, it.tenantId) }
    private suspend fun log(a: Actor, action: String, id: UUID, after: Map<String, Any?>) =
        audit.record(HrAuditEvent(UUID.randomUUID(), a.tenantId, a.userId, action, "BANK", id, null, after, Instant.now()))

    suspend fun createAccount(name: String, bankName: String, accountNumber: String, currency: String, glAccountCode: String, openingBalance: BigDecimal, openingDate: LocalDate): BankAccount {
        val a = actor(ErpPermission.BANK_WRITE)
        val n = name.trim(); val b = bankName.trim()
        if (n.isEmpty() || n.length > 150 || b.isEmpty() || b.length > 100) throw GlValidationException("nombre o banco inválido")
        val digits = accountNumber.filter { it.isDigit() }
        if (digits.length < 4) throw GlValidationException("número de cuenta inválido")
        if (!Regex("^[A-Z]{3}$").matches(currency)) throw GlValidationException("moneda inválida (ISO 4217)")
        if (openingBalance.scale() > 2) throw GlValidationException("saldo inicial: máximo 2 decimales")
        if (openingDate.year < 2000 || openingDate.isAfter(LocalDate.now().plusDays(31))) throw GlValidationException("fecha de apertura fuera de rango")
        return uow.inTransaction {
            val g = glRepo.accountByCode(a.tenantId, glAccountCode.trim()) ?: throw GlNotFoundException("Cuenta contable $glAccountCode no existe")
            if (g.type != AccountType.ASSET || !g.postable || !g.active) throw GlValidationException("la cuenta contable debe ser un activo imputable y activo")
            if (repo.accountByGl(a.tenantId, g.id) != null) throw GlConflictException("Esa cuenta contable ya está asignada a otra cuenta bancaria")
            val acc = BankAccount(UUID.randomUUID(), a.tenantId, n, b, digits.takeLast(4), currency, g.id, openingBalance.setScale(2), openingDate, true)
            repo.insertAccount(acc)
            log(a, "BANK_ACCOUNT_CREATED", acc.id, mapOf("bank" to b, "last4" to acc.numberLast4))
            acc
        }
    }

    suspend fun accounts() = repo.accounts(actor(ErpPermission.BANK_READ).tenantId)

    private suspend fun owned(a: Actor, id: UUID) = repo.account(a.tenantId, id) ?: throw GlNotFoundException("Cuenta bancaria $id no existe")

    suspend fun importCsv(bankAccountId: UUID, csv: String): ImportResult {
        val a = actor(ErpPermission.BANK_WRITE); val acc = owned(a, bankAccountId)
        val parsed = BankRules.parseCsv(csv)
        val lines = parsed.map { StatementLine(UUID.randomUUID(), a.tenantId, acc.id, it.date, it.description, it.reference, it.amount, it.externalId, StatementStatus.UNMATCHED, null) }
        return uow.inTransaction {
            val n = repo.insertLines(lines)
            log(a, "BANK_STATEMENT_IMPORTED", acc.id, mapOf("lines" to lines.size, "imported" to n))
            ImportResult(n, lines.size - n)
        }
    }

    suspend fun lines(bankAccountId: UUID, status: StatementStatus?, limit: Int, offset: Int): List<StatementLine> {
        val a = actor(ErpPermission.BANK_READ); owned(a, bankAccountId)
        return repo.lines(a.tenantId, bankAccountId, status, limit.coerceIn(1, 500), offset.coerceAtLeast(0))
    }

    suspend fun autoMatch(bankAccountId: UUID, toleranceDays: Long = 5): Int {
        val upTo = LocalDate.of(9999, 12, 31) // todas las pendientes: el filtro por fecha solo aplica a reportes
        val a = actor(ErpPermission.BANK_WRITE); val acc = owned(a, bankAccountId)
        if (toleranceDays !in 0..30) throw GlValidationException("tolerancia de días fuera de rango (0 a 30)")
        return uow.inTransaction {
            val pairs = BankRules.autoMatch(repo.unmatchedLines(a.tenantId, acc.id, upTo), repo.unmatchedBook(a.tenantId, acc.glAccountId, acc.openingDate, upTo), toleranceDays)
            val done = pairs.count { (s, b) -> repo.match(a.tenantId, s.id, b.glLineId, a.userId) }
            log(a, "BANK_AUTO_MATCH", acc.id, mapOf("matched" to done, "toleranceDays" to toleranceDays))
            done
        }
    }

    suspend fun match(lineId: UUID, glLineId: UUID) {
        val a = actor(ErpPermission.BANK_WRITE)
        uow.inTransaction {
            val s = repo.line(a.tenantId, lineId) ?: throw GlNotFoundException("Línea de extracto no existe")
            val acc = owned(a, s.bankAccountId)
            if (s.status != StatementStatus.UNMATCHED) throw GlConflictException("La línea ya está ${s.status}")
            val (glAccountId, b) = repo.bookLine(a.tenantId, glLineId) ?: throw GlNotFoundException("Partida del libro no existe")
            if (glAccountId != acc.glAccountId) throw GlValidationException("la partida no pertenece a la cuenta contable de este banco")
            if (b.amount.compareTo(s.amount) != 0) throw GlValidationException("los importes no coinciden (banco ${s.amount} vs libro ${b.amount})")
            if (!repo.match(a.tenantId, lineId, glLineId, a.userId)) throw GlConflictException("La partida del libro ya está conciliada")
            log(a, "BANK_MATCHED", lineId, mapOf("glLineId" to glLineId.toString()))
        }
    }

    suspend fun unmatch(lineId: UUID) {
        val a = actor(ErpPermission.BANK_WRITE)
        uow.inTransaction {
            val s = repo.line(a.tenantId, lineId) ?: throw GlNotFoundException("Línea de extracto no existe")
            if (!repo.unmatch(a.tenantId, s.id)) throw GlConflictException("La línea no está conciliada")
            log(a, "BANK_UNMATCHED", lineId, emptyMap())
        }
    }

    suspend fun ignore(lineId: UUID, note: String) {
        val a = actor(ErpPermission.BANK_WRITE); val why = note.trim()
        if (why.isEmpty() || why.length > 300) throw GlValidationException("el motivo es obligatorio (máx. 300 caracteres)")
        uow.inTransaction {
            if (!repo.ignore(a.tenantId, lineId, why, a.userId)) throw GlConflictException("La línea no existe o ya no está pendiente")
            log(a, "BANK_IGNORED", lineId, mapOf("note" to why))
        }
    }

    /** Asienta un movimiento que solo existe en el banco (comisión, interés) contra [counterCode] y lo concilia, de forma atómica e idempotente. */
    suspend fun postAndMatch(lineId: UUID, counterCode: String, description: String? = null): UUID {
        val a = actor(ErpPermission.BANK_WRITE)
        return uow.inTransaction {
            val s = repo.line(a.tenantId, lineId) ?: throw GlNotFoundException("Línea de extracto no existe")
            val acc = owned(a, s.bankAccountId)
            if (s.status != StatementStatus.UNMATCHED) throw GlConflictException("La línea ya está ${s.status}")
            val counter = glRepo.accountByCode(a.tenantId, counterCode.trim()) ?: throw GlNotFoundException("Cuenta contable $counterCode no existe")
            if (counter.id == acc.glAccountId) throw GlValidationException("la contrapartida no puede ser la propia cuenta del banco")
            val amt = s.amount.abs()
            val bankLine = if (s.amount.signum() > 0) JournalLine(acc.glAccountId, amt, BigDecimal.ZERO) else JournalLine(acc.glAccountId, BigDecimal.ZERO, amt)
            val other = if (s.amount.signum() > 0) JournalLine(counter.id, BigDecimal.ZERO, amt) else JournalLine(counter.id, amt, BigDecimal.ZERO)
            val entry = gl.post(PostEntryCommand(s.date, (description ?: s.description).take(500), listOf(bankLine, other), "BANK", lineId.toString()))
            val book = repo.bookLineOfEntry(a.tenantId, entry.id, acc.glAccountId) ?: throw GlConflictException("No se encontró la partida del banco en el asiento")
            if (!repo.match(a.tenantId, lineId, book.glLineId, a.userId)) throw GlConflictException("La partida ya está conciliada")
            log(a, "BANK_POSTED_AND_MATCHED", lineId, mapOf("entry" to entry.number))
            entry.id
        }
    }

    suspend fun reconciliation(bankAccountId: UUID, asOf: LocalDate): Reconciliation {
        val a = actor(ErpPermission.BANK_READ); val acc = owned(a, bankAccountId)
        return Reconciliation(asOf, acc.openingBalance + repo.statementBalance(a.tenantId, acc.id, asOf), repo.bookBalance(a.tenantId, acc.glAccountId, asOf),
            repo.unmatchedLines(a.tenantId, acc.id, asOf), repo.unmatchedBook(a.tenantId, acc.glAccountId, acc.openingDate, asOf))
    }
}
