package org.stuvvion.stuverp.core.model.receivables

import org.stuvvion.stuverp.core.model.gl.GlValidationException
import java.math.BigDecimal
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.UUID

enum class InvoiceStatus { OPEN, PARTIAL, PAID }

/** Tipos de identificación de la tabla del SRI: 04 RUC, 05 cédula, 06 pasaporte, 07 consumidor final. */
data class Customer(val id: UUID, val tenantId: UUID, val idType: String, val identification: String, val name: String, val email: String?, val creditDays: Int, val creditLimit: BigDecimal, val active: Boolean)
data class SalesInvoice(
    val id: UUID, val tenantId: UUID, val customerId: UUID, val number: String, val issueDate: LocalDate, val dueDate: LocalDate,
    val subtotal: BigDecimal, val tax: BigDecimal, val paid: BigDecimal, val source: String, val sourceRef: String?, val createdBy: UUID,
) {
    val total: BigDecimal get() = subtotal + tax
    val outstanding: BigDecimal get() = total - paid
    val status: InvoiceStatus get() = when { paid.signum() == 0 -> InvoiceStatus.OPEN; outstanding.signum() == 0 -> InvoiceStatus.PAID; else -> InvoiceStatus.PARTIAL }
}
data class Receipt(val id: UUID, val tenantId: UUID, val invoiceId: UUID, val amount: BigDecimal, val date: LocalDate, val reference: String?, val createdBy: UUID)
data class ArAgingRow(val customerId: UUID, val customer: String, val current: BigDecimal, val d1to30: BigDecimal, val d31to60: BigDecimal, val d61to90: BigDecimal, val over90: BigDecimal) {
    val total: BigDecimal get() = current + d1to30 + d31to60 + d61to90 + over90
}

object ArRules {
    const val CONSUMER_FINAL_ID = "9999999999999"
    private val EMAIL = Regex("^[^\\s@<>\"]{1,64}@[^\\s@<>\"]{1,190}$")

    fun money(v: BigDecimal, what: String): BigDecimal {
        if (v.signum() < 0 || v.scale() > 2 || v >= BigDecimal("1000000000")) throw GlValidationException("$what inválido (≥ 0, máx. 2 decimales)")
        return v.setScale(2)
    }

    /** Cédula ecuatoriana: 10 dígitos, provincia 01-24/30, tercer dígito < 6 y dígito verificador módulo 10. */
    fun validCedula(c: String): Boolean {
        if (!Regex("^[0-9]{10}$").matches(c)) return false
        val prov = c.substring(0, 2).toInt(); if (prov !in 1..24 && prov != 30) return false
        if (c[2].digitToInt() >= 6) return false
        val sum = (0 until 9).sumOf { i -> val m = c[i].digitToInt() * (if (i % 2 == 0) 2 else 1); if (m > 9) m - 9 else m }
        return (10 - sum % 10) % 10 == c[9].digitToInt()
    }

    /** Validación estructural (no consulta al SRI): RUC = 13 dígitos con provincia válida y establecimiento ≠ 000; el RUC de persona natural debe iniciar con una cédula válida. */
    fun validate(idType: String, id: String, name: String, email: String?, creditDays: Int, creditLimit: BigDecimal) {
        val ok = when (idType) {
            "04" -> Regex("^[0-9]{13}$").matches(id) && id.substring(10) != "000" && id.substring(0, 2).toInt().let { it in 1..24 || it == 30 } &&
                    (id[2].digitToInt() >= 6 || validCedula(id.substring(0, 10)))        // persona natural: inicia con cédula válida; sociedades (6, 9): solo estructura
            "05" -> validCedula(id)
            "06" -> Regex("^[A-Za-z0-9]{3,20}$").matches(id)
            "07" -> id == CONSUMER_FINAL_ID
            else -> false
        }
        if (!ok) throw GlValidationException("identificación inválida para el tipo $idType")
        if (name.isBlank() || name.length > 200) throw GlValidationException("nombre inválido")
        if (email != null && !EMAIL.matches(email)) throw GlValidationException("correo inválido")
        if (creditDays !in 0..365) throw GlValidationException("días de crédito fuera de rango")
        if (creditLimit.signum() < 0 || creditLimit.scale() > 2) throw GlValidationException("límite de crédito inválido")
    }

    fun aging(asOf: LocalDate, invoices: List<SalesInvoice>, names: Map<UUID, String>): List<ArAgingRow> =
        invoices.filter { it.outstanding.signum() > 0 }.groupBy { it.customerId }.map { (cid, l) ->
            fun sum(f: (Long) -> Boolean) = l.filter { f(ChronoUnit.DAYS.between(it.dueDate, asOf)) }.fold(BigDecimal.ZERO) { s, i -> s + i.outstanding }
            ArAgingRow(cid, names[cid] ?: cid.toString(), sum { it <= 0 }, sum { it in 1..30 }, sum { it in 31..60 }, sum { it in 61..90 }, sum { it > 90 })
        }.sortedBy { it.customer }
}
