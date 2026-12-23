package org.stuvvion.stuverp.core.model.org

import org.stuvvion.stuverp.core.model.gl.GlValidationException
import java.util.UUID

/** Empresa legal dentro de un cliente (tenant). `parentId` modela el holding/grupo; la jerarquía se fija al crear (sin ciclos posibles). */
data class LegalEntity(val id: UUID, val tenantId: UUID, val code: String, val legalName: String, val taxId: String, val countryCode: String,
                       val currency: String, val parentId: UUID?, val active: Boolean)

data class Branch(val id: UUID, val tenantId: UUID, val legalEntityId: UUID, val code: String, val name: String, val active: Boolean)

object OrgRules {
    private val CODE = Regex("^[A-Z0-9_-]{2,20}$")
    private val COUNTRY = Regex("^[A-Z]{2}$")
    private val CURRENCY = Regex("^[A-Z]{3}$")

    fun code(c: String): String = c.trim().uppercase().also { if (!CODE.matches(it)) throw GlValidationException("código inválido (2-20: letras, números, _ o -)") }
    fun name(n: String, what: String): String = n.trim().also { if (it.isEmpty() || it.length > 200) throw GlValidationException("$what inválido") }
    fun country(c: String): String = c.trim().uppercase().also { if (!COUNTRY.matches(it)) throw GlValidationException("país debe ser ISO-3166 alfa-2") }
    fun currency(c: String): String = c.trim().uppercase().also { if (!CURRENCY.matches(it)) throw GlValidationException("moneda debe ser ISO-4217") }

    /** Ecuador: RUC de 13 dígitos, provincia 01-24 o 30, tercer dígito 0-9 y establecimiento ≠ 000. No verifica el dígito de control. */
    fun taxId(country: String, t: String): String {
        val v = t.trim()
        if (v.isEmpty() || v.length > 20 || !v.all { it.isLetterOrDigit() || it == '-' }) throw GlValidationException("identificación tributaria inválida")
        if (country == "EC") {
            if (!Regex("^[0-9]{13}$").matches(v)) throw GlValidationException("RUC debe tener 13 dígitos")
            val prov = v.substring(0, 2).toInt()
            if ((prov !in 1..24 && prov != 30) || v.substring(10) == "000") throw GlValidationException("RUC inválido")
        }
        return v
    }
}
