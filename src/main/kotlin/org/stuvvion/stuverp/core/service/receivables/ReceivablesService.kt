package org.stuvvion.stuverp.core.service.receivables

import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.model.erp.ErpPermission
import org.stuvvion.stuverp.core.model.gl.*
import org.stuvvion.stuverp.core.model.hr.access.HrAuditEvent
import org.stuvvion.stuverp.core.model.receivables.*
import org.stuvvion.stuverp.core.port.output.hr.HrAuditPort
import org.stuvvion.stuverp.core.port.output.hr.HrUnitOfWork
import org.stuvvion.stuverp.core.port.output.receivables.ReceivablesRepositoryPort
import org.stuvvion.stuverp.core.service.erp.ErpAccessService
import org.stuvvion.stuverp.core.service.gl.GlService
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

private const val AR = "1.1.2.01"; private const val VAT_OUT = "2.1.2.01"; private const val SALES = "4.1"; private const val DEFAULT_BANK = "1.1.1.02"
private val CODE = Regex("^[0-9.]{1,20}$")

/**
 * Ventas y cartera. La factura de venta (p. ej. un comprobante AUTORIZADO por el producto de facturación, idempotente por `source`+`sourceRef`)
 * asienta Dr Clientes / Cr Ventas / Cr IVA en ventas y valida el cupo de crédito del cliente (bloqueado FOR UPDATE: dos facturas simultáneas no lo exceden).
 * El cobro asienta Dr Banco / Cr Clientes. Permisos: AR_WRITE factura, AR_COLLECT cobra (quien factura no cobra).
 * Sin plan de cuentas los documentos se registran pero no se asienta.
 */
@Service
class ReceivablesService(
    private val access: ErpAccessService,
    private val repo: ReceivablesRepositoryPort,
    private val gl: GlService,
    private val audit: HrAuditPort,
    private val uow: HrUnitOfWork,
) {
    private data class Actor(val userId: UUID, val tenantId: UUID)
    private suspend fun actor(p: ErpPermission): Actor = access.require(p).let { Actor(it.userId, it.tenantId) }
    private suspend fun log(a: Actor, action: String, type: String, id: UUID, after: Map<String, Any?>) =
        audit.record(HrAuditEvent(UUID.randomUUID(), a.tenantId, a.userId, action, type, id, null, after, Instant.now()))

    suspend fun createCustomer(idType: String, identification: String, name: String, email: String?, creditDays: Int = 0, creditLimit: BigDecimal = BigDecimal.ZERO): Customer {
        val a = actor(ErpPermission.AR_WRITE); val id = identification.trim(); val n = name.trim(); val e = email?.trim()?.takeIf { it.isNotEmpty() }
        ArRules.validate(idType, id, n, e, creditDays, creditLimit)
        return uow.inTransaction {
            val c = Customer(UUID.randomUUID(), a.tenantId, idType, id, n, e, creditDays, creditLimit.setScale(2), true)
            if (!repo.insertCustomer(c)) throw GlConflictException("Ya existe un cliente con identificación $id")
            log(a, "AR_CUSTOMER_CREATED", "AR_CUSTOMER", c.id, mapOf("idType" to idType)); c
        }
    }
    suspend fun customers() = repo.customers(actor(ErpPermission.AR_READ).tenantId)

    /** Registra una venta a crédito. Idempotente: reenviar el mismo `source`+`sourceRef` devuelve la factura ya registrada. */
    suspend fun registerInvoice(customerId: UUID, number: String, issueDate: LocalDate, subtotal: BigDecimal, tax: BigDecimal, source: String = "MANUAL", sourceRef: String? = null, revenueAccountCode: String = SALES): SalesInvoice {
        val a = actor(ErpPermission.AR_WRITE)
        val num = number.trim(); if (num.isEmpty() || num.length > 40) throw GlValidationException("número de factura inválido")
        val sub = ArRules.money(subtotal, "subtotal"); val iva = ArRules.money(tax, "IVA"); if (sub.signum() == 0) throw GlValidationException("el subtotal debe ser mayor a cero")
        val src = source.trim().uppercase(); if (!Regex("^[A-Z0-9_]{1,30}$").matches(src)) throw GlValidationException("origen inválido")
        val sref = sourceRef?.trim()?.takeIf { it.isNotEmpty() }?.also { if (it.length > 100) throw GlValidationException("referencia de origen demasiado larga") }
        if (!CODE.matches(revenueAccountCode)) throw GlValidationException("cuenta de ingreso inválida")
        if (issueDate.year < 2000 || issueDate.isAfter(LocalDate.now().plusDays(31))) throw GlValidationException("fecha fuera de rango")
        return uow.inTransaction {
            val c = repo.customer(a.tenantId, customerId, true) ?: throw GlNotFoundException("Cliente no existe")   // el lock va primero: serializa reintentos concurrentes del mismo comprobante
            if (sref != null) repo.invoiceBySource(a.tenantId, src, sref)?.let { return@inTransaction it }
            if (!c.active) throw GlValidationException("el cliente está inactivo")
            if (c.creditLimit.signum() > 0 && repo.outstandingOf(a.tenantId, customerId) + sub + iva > c.creditLimit)
                throw GlConflictException("la factura excede el cupo de crédito del cliente (${c.creditLimit.toPlainString()})")
            val i = SalesInvoice(UUID.randomUUID(), a.tenantId, customerId, num, issueDate, issueDate.plusDays(c.creditDays.toLong()), sub, iva, BigDecimal.ZERO.setScale(2), src, sref, a.userId)
            if (!repo.insertInvoice(i)) throw GlConflictException("La factura $num de ese cliente ya está registrada")
            val lines = mutableListOf(AR to (i.total to BigDecimal.ZERO), revenueAccountCode to (BigDecimal.ZERO to sub))
            if (iva.signum() > 0) lines += VAT_OUT to (BigDecimal.ZERO to iva)
            gl.postAutomatic(issueDate, "Venta ${c.name} $num", "ARINV", i.id.toString(), lines)
            log(a, "AR_INVOICE_REGISTERED", "AR_INVOICE", i.id, mapOf("number" to num, "total" to i.total.toPlainString())); i
        }
    }

    suspend fun collect(invoiceId: UUID, amount: BigDecimal, date: LocalDate, bankAccountCode: String = DEFAULT_BANK, reference: String? = null): SalesInvoice {
        val a = actor(ErpPermission.AR_COLLECT)
        val amt = ArRules.money(amount, "monto"); if (amt.signum() == 0) throw GlValidationException("el monto debe ser mayor a cero")
        if (!CODE.matches(bankAccountCode)) throw GlValidationException("cuenta de banco inválida")
        val ref = reference?.trim()?.takeIf { it.isNotEmpty() }?.also { if (it.length > 100) throw GlValidationException("referencia demasiado larga") }
        if (date.year < 2000 || date.isAfter(LocalDate.now().plusDays(31))) throw GlValidationException("fecha fuera de rango")
        return uow.inTransaction {
            val i = repo.invoice(a.tenantId, invoiceId, true) ?: throw GlNotFoundException("Factura no existe")
            if (amt > i.outstanding) throw GlConflictException("el cobro ${amt.toPlainString()} excede el saldo ${i.outstanding.toPlainString()}")
            val r = Receipt(UUID.randomUUID(), a.tenantId, invoiceId, amt, date, ref, a.userId)
            repo.insertReceipt(r); repo.setInvoicePaid(a.tenantId, invoiceId, i.paid + amt)
            gl.postAutomatic(date, "Cobro factura ${i.number}", "ARREC", r.id.toString(), listOf(bankAccountCode to (amt to BigDecimal.ZERO), AR to (BigDecimal.ZERO to amt)))
            log(a, "AR_INVOICE_COLLECTED", "AR_INVOICE", invoiceId, mapOf("amount" to amt.toPlainString()))
            i.copy(paid = i.paid + amt)
        }
    }

    suspend fun invoices(customerId: UUID? = null, openOnly: Boolean = false) = repo.invoices(actor(ErpPermission.AR_READ).tenantId, customerId, openOnly)

    suspend fun invoiceByNumber(customerId: UUID, number: String) = repo.invoiceByNumber(actor(ErpPermission.AR_READ).tenantId, customerId, number)
    suspend fun invoiceBySource(source: String, sourceRef: String) = repo.invoiceBySource(actor(ErpPermission.AR_READ).tenantId, source, sourceRef)

    /** Facturas del período (AR_READ), para reportes tributarios. */
    suspend fun invoicesBetween(from: LocalDate, to: LocalDate) = repo.invoicesBetween(actor(ErpPermission.AR_READ).tenantId, from, to)

    /** Antigüedad de cartera por cliente a una fecha. */
    suspend fun aging(asOf: LocalDate): List<ArAgingRow> {
        val t = actor(ErpPermission.AR_READ).tenantId
        return ArRules.aging(asOf, repo.invoices(t, null, true), repo.customers(t).associate { it.id to it.name })
    }
}
