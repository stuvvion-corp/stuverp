package org.stuvvion.stuverp.core.model.companysetup

/** Establecimiento registrado en el catastro público del SRI. */
data class TaxpayerEstablishment(val code: String, val name: String?, val address: String?, val active: Boolean)

/** Datos públicos del RUC. Los campos que la fuente no entrega quedan en null: no se deducen. */
data class Taxpayer(
    val ruc: String, val legalName: String, val status: String?, val taxpayerType: String?, val regime: String?, val category: String?,
    val activity: String?, val accountingRequired: Boolean?, val withholdingAgent: Boolean?, val specialTaxpayer: Boolean?,
    val establishments: List<TaxpayerEstablishment>,
)

enum class TaxRegime { GENERAL, RIMPE_EMPRENDEDOR, RIMPE_NEGOCIO_POPULAR, RIMPE_SIN_CATEGORIA, DESCONOCIDO }

data class Obligation(val name: String, val frequency: String, val detail: String)

data class SetupProposal(
    val regime: TaxRegime, val accountingRequired: Boolean?, val suggestedCode: String, val obligations: List<Obligation>,
    /** Puntos que una persona debe confirmar antes de crear la empresa. */
    val warnings: List<String>,
)

/**
 * Reglas fijas (sin IA) sobre lo que publica el SRI. Fuentes: sri.gob.ec/rimpe y ficha técnica del ATS.
 * Es una orientación de alta: el régimen lo asigna el SRI y el contador confirma las obligaciones.
 */
object CompanySetupRules {
    fun regime(t: Taxpayer): TaxRegime {
        val r = t.regime?.uppercase().orEmpty()
        val c = "$r ${t.category?.uppercase().orEmpty()}"
        return when {
            "RIMPE" in r && "POPULAR" in c -> TaxRegime.RIMPE_NEGOCIO_POPULAR
            "RIMPE" in r && "EMPRENDEDOR" in c -> TaxRegime.RIMPE_EMPRENDEDOR
            "RIMPE" in r -> TaxRegime.RIMPE_SIN_CATEGORIA
            "GENERAL" in r -> TaxRegime.GENERAL
            else -> TaxRegime.DESCONOCIDO
        }
    }

    private fun isCompany(t: Taxpayer) = t.taxpayerType?.uppercase()?.contains("SOCIEDAD") == true

    fun propose(t: Taxpayer): SetupProposal {
        val regime = regime(t)
        val company = isCompany(t)
        val books = if (company) true else t.accountingRequired
        val obligations = mutableListOf<Obligation>()
        val warnings = mutableListOf<String>()

        if (t.status != null && !t.status.uppercase().startsWith("ACTIVO")) warnings += "El RUC figura como ${t.status} en el SRI."
        when (regime) {
            TaxRegime.RIMPE_NEGOCIO_POPULAR -> {
                obligations += Obligation("Comprobantes", "Cada venta", "Notas de venta o factura electrónica con la leyenda «Negocio Popular – Régimen RIMPE».")
                obligations += Obligation("Impuesto a la renta", "Anual", "Cuota fija que incluye el IVA. Se declara aunque no haya ingresos.")
                warnings += "No declara IVA, salvo por actividades excluidas del régimen (declaración semestral)."
            }
            TaxRegime.RIMPE_EMPRENDEDOR -> {
                obligations += Obligation("Comprobantes", "Cada venta", "Factura electrónica con la leyenda «Contribuyente Régimen RIMPE».")
                obligations += Obligation("IVA", "Semestral", "Julio y enero; puede optar por declarar cada mes.")
                obligations += Obligation("Impuesto a la renta", "Anual", "Tarifa del régimen RIMPE sobre ingresos brutos.")
            }
            TaxRegime.RIMPE_SIN_CATEGORIA -> warnings += "Es RIMPE, pero la consulta no indica si es emprendedor o negocio popular. Revíselo en el certificado del RUC: cambia la facturación y la declaración de IVA."
            TaxRegime.GENERAL -> {
                obligations += Obligation("Comprobantes", "Cada venta", "Factura electrónica.")
                obligations += Obligation("IVA (formulario 104)", "Mensual", "Puede ser semestral si solo vende con tarifa 0 %: confírmelo.")
                obligations += Obligation(if (company) "Impuesto a la renta (formulario 101)" else "Impuesto a la renta (formulario 102)", "Anual", "Sobre la utilidad del ejercicio.")
            }
            TaxRegime.DESCONOCIDO -> warnings += "La consulta no devolvió el régimen. Confírmelo en el certificado del RUC."
        }
        if (t.withholdingAgent == true || t.specialTaxpayer == true) obligations += Obligation(
            "Retenciones (formulario 103)", if (regime == TaxRegime.RIMPE_EMPRENDEDOR) "Semestral" else "Mensual", "El SRI lo registra como agente de retención o contribuyente especial.",
        )
        if (books == true || t.specialTaxpayer == true) obligations += Obligation("Anexo transaccional (ATS)", "Mensual", "Sociedades, obligados a llevar contabilidad y contribuyentes especiales.")
        else warnings += "Confirme con su contador si debe presentar el ATS."
        when (books) {
            true -> obligations += Obligation("Contabilidad", "Permanente", "Obligado a llevar contabilidad: el plan de cuentas es necesario.")
            false -> warnings += "No está obligado a llevar contabilidad; el plan de cuentas sirve para que el ERP genere los asientos y reportes."
            null -> warnings += "La consulta no indica si está obligado a llevar contabilidad."
        }
        return SetupProposal(regime, books, "E" + t.ruc.takeLast(3) + t.ruc.substring(4, 10), obligations, warnings)
    }
}
