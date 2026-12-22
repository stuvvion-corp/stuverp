package org.stuvvion.stuverp.core.service.analytics

import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.model.gl.*
import org.stuvvion.stuverp.core.service.gl.GlService
import org.stuvvion.stuverp.core.service.inventory.InventoryService
import java.math.BigDecimal
import java.time.LocalDate

data class InventoryKpis(
    val totalValue: BigDecimal, val skusWithStock: Int, val belowMinimum: Int, val lowStock: List<String>,
    val valueByWarehouse: Map<String, BigDecimal>, val topItemsByValue: List<Pair<String, BigDecimal>>,
)

/** KPIs y dashboards. Reutiliza los servicios de dominio, por lo que hereda su RBAC (GL_READ / INV_READ) y el aislamiento por tenant. */
@Service
class AnalyticsService(private val gl: GlService, private val inventory: InventoryService) {
    suspend fun financial(from: LocalDate, to: LocalDate): FinancialKpis {
        if (to.isBefore(from) || java.time.temporal.ChronoUnit.DAYS.between(from, to) > 3700) throw GlValidationException("rango de fechas inválido")
        return KpiRules.financial(from, to, gl.trialBalance(from, to), gl.trialBalance(null, to))
    }

    suspend fun inventory(): InventoryKpis {
        val v = inventory.valuation()
        val live = v.lines.filter { it.quantity.signum() > 0 }
        return InventoryKpis(
            v.totalValue, live.size, v.lines.count { it.belowMinimum }, v.lines.filter { it.belowMinimum }.map { "${it.item.sku}@${it.warehouse.code}" }.sorted(),
            live.groupBy { it.warehouse.code }.mapValues { e -> e.value.fold(BigDecimal.ZERO) { s, x -> s + x.value } }.toSortedMap(),
            live.groupBy { it.item.sku }.map { e -> e.key to e.value.fold(BigDecimal.ZERO) { s, x -> s + x.value } }.sortedByDescending { it.second }.take(5),
        )
    }
}
