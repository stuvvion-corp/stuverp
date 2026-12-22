package org.stuvvion.stuverp.core.model.assets

import org.stuvvion.stuverp.core.model.gl.GlValidationException
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID

enum class AssetStatus { ACTIVE, DISPOSED }

data class Asset(
    val id: UUID, val tenantId: UUID, val code: String, val name: String, val assetAccount: String, val inServiceDate: LocalDate,
    val cost: BigDecimal, val residualValue: BigDecimal, val lifeMonths: Int, val accumulated: BigDecimal, val status: AssetStatus, val createdBy: UUID,
) {
    val depreciableBase: BigDecimal get() = cost - residualValue
    val bookValue: BigDecimal get() = cost - accumulated
}

object AssetRules {
    /** Depreciación en línea recta: (costo − residual) / vida. La última cuota absorbe el redondeo para no pasarse de la base depreciable. */
    fun monthlyCharge(a: Asset): BigDecimal {
        val remaining = a.depreciableBase - a.accumulated
        if (remaining.signum() <= 0) return BigDecimal.ZERO.setScale(2)
        return a.depreciableBase.divide(BigDecimal(a.lifeMonths), 2, RoundingMode.HALF_UP).min(remaining).let { std ->
            val monthsLeft = a.lifeMonths - monthsDepreciated(a)
            if (monthsLeft <= 1) remaining else std
        }
    }
    /** Cuotas ya aplicadas, deducidas del acumulado (no se guarda el contador: no puede desfasarse). */
    private fun monthsDepreciated(a: Asset): Int {
        val std = a.depreciableBase.divide(BigDecimal(a.lifeMonths), 2, RoundingMode.HALF_UP)
        return if (std.signum() == 0) 0 else a.accumulated.divide(std, 0, RoundingMode.DOWN).toInt()
    }
    /** La primera cuota es el mes siguiente al de puesta en servicio. */
    fun eligible(a: Asset, period: YearMonth) = a.status == AssetStatus.ACTIVE && period.isAfter(YearMonth.from(a.inServiceDate)) && a.depreciableBase > a.accumulated

    fun validate(code: String, name: String, account: String, cost: BigDecimal, residual: BigDecimal, life: Int) {
        if (!Regex("^[A-Z0-9._-]{1,30}$").matches(code)) throw GlValidationException("código inválido (A-Z, 0-9, ._-, máx. 30)")
        if (name.isBlank() || name.length > 200) throw GlValidationException("nombre inválido")
        if (!Regex("^[0-9.]{1,20}$").matches(account)) throw GlValidationException("cuenta del activo inválida")
        if (cost.signum() <= 0 || cost.scale() > 2 || cost >= BigDecimal("1000000000")) throw GlValidationException("costo inválido")
        if (residual.signum() < 0 || residual.scale() > 2 || residual >= cost) throw GlValidationException("valor residual inválido (≥ 0 y menor al costo)")
        if (life !in 1..1200) throw GlValidationException("vida útil fuera de rango (1 a 1200 meses)")
    }
}
