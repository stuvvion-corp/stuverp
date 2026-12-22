package org.stuvvion.stuverp.core.service.fixedassets

import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.model.assets.*
import org.stuvvion.stuverp.core.model.erp.ErpPermission
import org.stuvvion.stuverp.core.model.gl.*
import org.stuvvion.stuverp.core.model.hr.access.HrAuditEvent
import org.stuvvion.stuverp.core.port.output.assetsfa.FixedAssetsRepositoryPort
import org.stuvvion.stuverp.core.port.output.hr.HrAuditPort
import org.stuvvion.stuverp.core.port.output.hr.HrUnitOfWork
import org.stuvvion.stuverp.core.service.erp.ErpAccessService
import org.stuvvion.stuverp.core.service.gl.GlService
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID

private const val DEPRECIATION_EXPENSE = "5.2.4"; private const val ACCUMULATED = "1.2.1.99"; private const val LOSS = "5.2.6"

data class DepreciationRun(val period: YearMonth, val assetsDepreciated: Int, val total: BigDecimal, val alreadyDone: Int)

/**
 * Activos fijos. Alta: Dr cuenta del activo / Cr contrapartida explícita (banco o proveedores; se exige para no duplicar compras ya registradas).
 * Depreciación mensual en línea recta, idempotente por activo y mes (PK en BD), con asiento Dr 5.2.4 / Cr 1.2.1.99. Baja: retira costo y acumulado y lleva el valor en libros a pérdida.
 * Permisos FA_WRITE (alta/baja) y FA_DEPRECIATE (corrida mensual). Un mes cerrado en el mayor rechaza la corrida completa (transacción única).
 */
@Service
class FixedAssetsService(
    private val access: ErpAccessService,
    private val repo: FixedAssetsRepositoryPort,
    private val gl: GlService,
    private val audit: HrAuditPort,
    private val uow: HrUnitOfWork,
) {
    private data class Actor(val userId: UUID, val tenantId: UUID)
    private suspend fun actor(p: ErpPermission): Actor = access.require(p).let { Actor(it.userId, it.tenantId) }
    private suspend fun log(a: Actor, action: String, id: UUID, after: Map<String, Any?>) =
        audit.record(HrAuditEvent(UUID.randomUUID(), a.tenantId, a.userId, action, "FIXED_ASSET", id, null, after, Instant.now()))

    suspend fun register(code: String, name: String, assetAccount: String, inServiceDate: LocalDate, cost: BigDecimal, residual: BigDecimal, lifeMonths: Int, offsetAccountCode: String): Asset {
        val a = actor(ErpPermission.FA_WRITE); val c = code.trim().uppercase(); val n = name.trim()
        AssetRules.validate(c, n, assetAccount, cost, residual, lifeMonths)
        if (!Regex("^[0-9.]{1,20}$").matches(offsetAccountCode)) throw GlValidationException("contrapartida inválida")
        if (inServiceDate.year < 2000 || inServiceDate.isAfter(LocalDate.now().plusDays(31))) throw GlValidationException("fecha fuera de rango")
        return uow.inTransaction {
            val asset = Asset(UUID.randomUUID(), a.tenantId, c, n, assetAccount, inServiceDate, cost.setScale(2), residual.setScale(2), lifeMonths, BigDecimal.ZERO.setScale(2), AssetStatus.ACTIVE, a.userId)
            if (!repo.insert(asset)) throw GlConflictException("Ya existe el activo $c")
            gl.postAutomatic(inServiceDate, "Alta activo $c $n", "FAACQ", asset.id.toString(), listOf(assetAccount to (asset.cost to BigDecimal.ZERO), offsetAccountCode to (BigDecimal.ZERO to asset.cost)))
            log(a, "FA_REGISTERED", asset.id, mapOf("code" to c, "cost" to asset.cost.toPlainString())); asset
        }
    }

    suspend fun assets(activeOnly: Boolean = false) = repo.assets(actor(ErpPermission.FA_READ).tenantId, activeOnly)

    /** Corrida mensual. Reejecutarla para el mismo mes no duplica nada (devuelve cuántos ya estaban hechos). */
    suspend fun depreciate(year: Int, month: Int): DepreciationRun {
        val a = actor(ErpPermission.FA_DEPRECIATE)
        if (year !in 2000..2100 || month !in 1..12) throw GlValidationException("período inválido")
        val ym = YearMonth.of(year, month)
        if (ym.isAfter(YearMonth.now().plusMonths(1))) throw GlValidationException("no se deprecia un período futuro")
        return uow.inTransaction {
            var done = 0; var skipped = 0; var total = BigDecimal.ZERO.setScale(2)
            repo.activeLocked(a.tenantId).filter { AssetRules.eligible(it, ym) }.forEach { asset ->
                val amount = AssetRules.monthlyCharge(asset)
                if (amount.signum() > 0) {
                    if (repo.registerDepreciation(a.tenantId, asset.id, ym.atDay(1), amount)) {
                        repo.setAccumulated(a.tenantId, asset.id, asset.accumulated + amount)
                        gl.postAutomatic(ym.atEndOfMonth(), "Depreciación ${asset.code} $ym", "FADEP", "${asset.id}:$ym",
                            listOf(DEPRECIATION_EXPENSE to (amount to BigDecimal.ZERO), ACCUMULATED to (BigDecimal.ZERO to amount)))
                        done++; total += amount
                    } else skipped++
                }
            }
            log(a, "FA_DEPRECIATION_RUN", UUID.nameUUIDFromBytes("$ym".toByteArray()), mapOf("period" to ym.toString(), "assets" to done, "total" to total.toPlainString()))
            DepreciationRun(ym, done, total, skipped)
        }
    }

    /** Baja por retiro/pérdida: Dr acumulada + Dr pérdida (valor en libros) / Cr costo del activo. */
    suspend fun dispose(id: UUID, date: LocalDate): Asset {
        val a = actor(ErpPermission.FA_WRITE)
        if (date.year < 2000 || date.isAfter(LocalDate.now().plusDays(31))) throw GlValidationException("fecha fuera de rango")
        return uow.inTransaction {
            val asset = repo.asset(a.tenantId, id, true) ?: throw GlNotFoundException("Activo no existe")
            if (asset.status == AssetStatus.DISPOSED) throw GlConflictException("el activo ya fue dado de baja")
            if (date.isBefore(asset.inServiceDate)) throw GlValidationException("la baja no puede ser anterior a la puesta en servicio")
            repo.markDisposed(a.tenantId, id)
            val z = BigDecimal.ZERO; val lines = mutableListOf<Pair<String, Pair<BigDecimal, BigDecimal>>>()
            if (asset.accumulated.signum() > 0) lines += ACCUMULATED to (asset.accumulated to z)
            if (asset.bookValue.signum() > 0) lines += LOSS to (asset.bookValue to z)
            lines += asset.assetAccount to (z to asset.cost)
            gl.postAutomatic(date, "Baja activo ${asset.code}", "FADISP", asset.id.toString(), lines)
            log(a, "FA_DISPOSED", id, mapOf("code" to asset.code, "bookValue" to asset.bookValue.toPlainString())); asset.copy(status = AssetStatus.DISPOSED)
        }
    }
}
