package org.stuvvion.stuverp.core.model.gl

import org.stuvvion.stuverp.core.enums.type.AccountType
import java.math.BigDecimal
import java.time.LocalDate

/** Reglas puras de contabilidad de partida doble (sin I/O, probables sin base de datos). */
object GlRules {
    const val MAX_LINES = 500
    private val CODE = Regex("^[1-5](\\.[0-9]{1,4}){0,7}$")

    fun validateLines(lines: List<JournalLine>) {
        if (lines.size < 2) throw GlValidationException("el asiento requiere al menos 2 líneas")
        if (lines.size > MAX_LINES) throw GlValidationException("máximo $MAX_LINES líneas por asiento")
        lines.forEachIndexed { i, l ->
            val n = i + 1
            if (l.debit.signum() < 0 || l.credit.signum() < 0) throw GlValidationException("línea $n: importes negativos no permitidos")
            if (l.debit.scale() > 2 || l.credit.scale() > 2) throw GlValidationException("línea $n: máximo 2 decimales")
            if ((l.debit.signum() > 0) == (l.credit.signum() > 0)) throw GlValidationException("línea $n: debe tener solo débito o solo crédito (mayor a cero)")
        }
        val d = lines.fold(BigDecimal.ZERO) { a, l -> a + l.debit }
        val c = lines.fold(BigDecimal.ZERO) { a, l -> a + l.credit }
        if (d.compareTo(c) != 0) throw GlValidationException("asiento descuadrado: debe $d ≠ haber $c")
    }

    fun validateCode(code: String, type: AccountType) {
        if (!CODE.matches(code)) throw GlValidationException("código de cuenta inválido (ej. 1.1.1.01)")
        if (code.first() != typeDigit(type)) throw GlValidationException("el código debe iniciar con ${typeDigit(type)} para cuentas $type")
    }

    fun typeDigit(t: AccountType) = when (t) {
        AccountType.ASSET -> '1'; AccountType.LIABILITY -> '2'; AccountType.EQUITY -> '3'; AccountType.REVENUE -> '4'; AccountType.EXPENSE -> '5'
    }

    fun parentCode(code: String): String? = code.substringBeforeLast('.', "").ifEmpty { null }

    /** Saldo en su naturaleza: activos y gastos aumentan por el débito; pasivo, patrimonio e ingresos por el crédito. */
    fun balance(type: AccountType, debit: BigDecimal, credit: BigDecimal): BigDecimal =
        if (type == AccountType.ASSET || type == AccountType.EXPENSE) debit - credit else credit - debit

    fun trialBalance(from: LocalDate?, to: LocalDate, accounts: List<GlAccount>, totals: List<AccountTotals>): TrialBalance {
        val byId = accounts.associateBy { it.id }
        val rows = totals.mapNotNull { t -> byId[t.accountId]?.let { a ->
            TrialBalanceRow(a.code, a.name, a.type, t.debit, t.credit, balance(a.type, t.debit, t.credit))
        } }.filter { it.debit.signum() != 0 || it.credit.signum() != 0 }.sortedBy { it.code }
        return TrialBalance(from, to, rows, rows.fold(BigDecimal.ZERO) { a, r -> a + r.debit }, rows.fold(BigDecimal.ZERO) { a, r -> a + r.credit })
    }

    fun balanceSheet(date: LocalDate, tb: TrialBalance): BalanceSheet {
        fun sum(t: AccountType) = tb.rows.filter { it.type == t }.fold(BigDecimal.ZERO) { a, r -> a + r.balance }
        return BalanceSheet(date, sum(AccountType.ASSET), sum(AccountType.LIABILITY), sum(AccountType.EQUITY), sum(AccountType.REVENUE) - sum(AccountType.EXPENSE))
    }

    fun incomeStatement(from: LocalDate, to: LocalDate, tb: TrialBalance): IncomeStatement {
        fun sum(t: AccountType) = tb.rows.filter { it.type == t }.fold(BigDecimal.ZERO) { a, r -> a + r.balance }
        return IncomeStatement(from, to, sum(AccountType.REVENUE), sum(AccountType.EXPENSE))
    }

    /** Asiento de reverso: mismas cuentas con débito y crédito intercambiados. */
    fun reverse(lines: List<JournalLine>) = lines.map { it.copy(debit = it.credit, credit = it.debit) }
}

/** Plan de cuentas base para PYMES de Ecuador (simplificado, alineado a las NIIF para PYMES). Las hojas son imputables. */
object ChartTemplate {
    private data class T(val code: String, val name: String, val type: AccountType)
    private val items = listOf(
        T("1", "ACTIVO", AccountType.ASSET), T("1.1", "ACTIVO CORRIENTE", AccountType.ASSET),
        T("1.1.1", "EFECTIVO Y EQUIVALENTES", AccountType.ASSET), T("1.1.1.01", "Caja", AccountType.ASSET), T("1.1.1.02", "Bancos", AccountType.ASSET),
        T("1.1.2", "CUENTAS POR COBRAR", AccountType.ASSET), T("1.1.2.01", "Clientes", AccountType.ASSET),
        T("1.1.3", "CRÉDITO TRIBUTARIO", AccountType.ASSET), T("1.1.3.01", "IVA en compras", AccountType.ASSET),
        T("1.1.3.02", "Retenciones en la fuente recibidas", AccountType.ASSET), T("1.1.3.03", "Retenciones de IVA recibidas", AccountType.ASSET),
        T("1.1.4", "INVENTARIOS", AccountType.ASSET), T("1.1.4.01", "Inventario de mercaderías", AccountType.ASSET),
        T("1.2", "ACTIVO NO CORRIENTE", AccountType.ASSET), T("1.2.1", "PROPIEDAD, PLANTA Y EQUIPO", AccountType.ASSET),
        T("1.2.1.01", "Muebles y enseres", AccountType.ASSET), T("1.2.1.02", "Equipos de computación", AccountType.ASSET),
        T("1.2.1.99", "(-) Depreciación acumulada", AccountType.ASSET),
        T("2", "PASIVO", AccountType.LIABILITY), T("2.1", "PASIVO CORRIENTE", AccountType.LIABILITY),
        T("2.1.1", "CUENTAS POR PAGAR", AccountType.LIABILITY), T("2.1.1.01", "Proveedores", AccountType.LIABILITY),
        T("2.1.2", "OBLIGACIONES TRIBUTARIAS", AccountType.LIABILITY), T("2.1.2.01", "IVA en ventas", AccountType.LIABILITY),
        T("2.1.2.02", "Retenciones en la fuente por pagar", AccountType.LIABILITY), T("2.1.2.03", "Retenciones de IVA por pagar", AccountType.LIABILITY),
        T("2.1.2.04", "Impuesto a la renta por pagar", AccountType.LIABILITY),
        T("2.1.3", "OBLIGACIONES LABORALES", AccountType.LIABILITY), T("2.1.3.01", "Sueldos por pagar", AccountType.LIABILITY),
        T("2.1.3.02", "Aportes IESS por pagar", AccountType.LIABILITY), T("2.1.3.03", "Décimo tercer sueldo", AccountType.LIABILITY),
        T("2.1.3.04", "Décimo cuarto sueldo", AccountType.LIABILITY), T("2.1.3.05", "Vacaciones por pagar", AccountType.LIABILITY),
        T("2.1.3.06", "Participación de trabajadores", AccountType.LIABILITY),
        T("2.1.3.07", "Otros descuentos a empleados por liquidar", AccountType.LIABILITY), T("2.1.3.08", "Fondos de reserva por pagar", AccountType.LIABILITY),
        T("3", "PATRIMONIO", AccountType.EQUITY), T("3.1", "Capital social", AccountType.EQUITY), T("3.2", "Reservas", AccountType.EQUITY),
        T("3.3", "Resultados acumulados", AccountType.EQUITY), T("3.4", "Resultado del ejercicio", AccountType.EQUITY),
        T("4", "INGRESOS", AccountType.REVENUE), T("4.1", "Ventas de bienes", AccountType.REVENUE),
        T("4.2", "Prestación de servicios", AccountType.REVENUE), T("4.3", "Otros ingresos", AccountType.REVENUE),
        T("5", "COSTOS Y GASTOS", AccountType.EXPENSE), T("5.1", "Costo de ventas", AccountType.EXPENSE),
        T("5.2", "GASTOS OPERACIONALES", AccountType.EXPENSE), T("5.2.1", "Sueldos y beneficios sociales", AccountType.EXPENSE),
        T("5.2.2", "Aportes patronales IESS", AccountType.EXPENSE), T("5.2.3", "Servicios básicos", AccountType.EXPENSE),
        T("5.2.4", "Depreciaciones", AccountType.EXPENSE), T("5.2.5", "Honorarios profesionales", AccountType.EXPENSE),
        T("5.2.6", "Otros gastos", AccountType.EXPENSE),
    )
    data class Entry(val code: String, val name: String, val type: AccountType, val parentCode: String?, val level: Int, val postable: Boolean)
    val entries: List<Entry> = items.map { t ->
        Entry(t.code, t.name, t.type, GlRules.parentCode(t.code), t.code.count { it == '.' } + 1, items.none { it.code.startsWith(t.code + ".") })
    }
}
