package org.stuvvion.stuverp.gl

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.stuvvion.stuverp.core.model.assets.*
import org.stuvvion.stuverp.core.model.erp.ErpRole
import org.stuvvion.stuverp.core.model.gl.*
import org.stuvvion.stuverp.core.model.hr.access.AuthenticatedPrincipal
import org.stuvvion.stuverp.core.port.output.assetsfa.FixedAssetsRepositoryPort
import org.stuvvion.stuverp.core.service.fixedassets.FixedAssetsService
import org.stuvvion.stuverp.core.service.gl.GlService
import org.stuvvion.stuverp.hr.DirectUnitOfWork
import org.stuvvion.stuverp.hr.FakePrincipal
import org.stuvvion.stuverp.hr.InMemoryAudit
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

class InMemoryAssets : FixedAssetsRepositoryPort {
    val m = mutableMapOf<UUID, Asset>(); val deps = mutableSetOf<Pair<UUID, LocalDate>>()
    override suspend fun insert(a: Asset) = if (m.values.any { it.tenantId == a.tenantId && it.code == a.code }) false else { m[a.id] = a; true }
    override suspend fun asset(tenantId: UUID, id: UUID, lock: Boolean) = m[id]?.takeIf { it.tenantId == tenantId }
    override suspend fun assets(tenantId: UUID, activeOnly: Boolean) = m.values.filter { it.tenantId == tenantId && (!activeOnly || it.status == AssetStatus.ACTIVE) }
    override suspend fun activeLocked(tenantId: UUID) = m.values.filter { it.tenantId == tenantId && it.status == AssetStatus.ACTIVE }
    override suspend fun registerDepreciation(tenantId: UUID, assetId: UUID, period: LocalDate, amount: BigDecimal) = deps.add(assetId to period)
    override suspend fun setAccumulated(tenantId: UUID, id: UUID, accumulated: BigDecimal) { m[id] = m[id]!!.copy(accumulated = accumulated) }
    override suspend fun markDisposed(tenantId: UUID, id: UUID) { m[id] = m[id]!!.copy(status = AssetStatus.DISPOSED) }
}

class FixedAssetsTest {
    private fun bd(s: String) = BigDecimal(s)
    private val tenant = UUID.randomUUID(); private val owner = UUID.randomUUID(); private val ann = UUID.randomUUID()
    private val principal = FakePrincipal(AuthenticatedPrincipal(owner, tenant, "OWNER"))
    private val audit = InMemoryAudit(); private val grants = InMemoryErpGrants(); private val access = erpAccess(principal, grants, audit)
    private val gl = GlService(access, InMemoryGl(), audit, DirectUnitOfWork, Clock.fixed(Instant.parse("2026-12-22T15:00:00Z"), ZoneOffset.UTC))
    private val fa = FixedAssetsService(access, InMemoryAssets(), gl, audit, DirectUnitOfWork)
    private suspend fun bal(code: String): BigDecimal {
        val prev = principal.principal; principal.principal = AuthenticatedPrincipal(owner, tenant, "OWNER")
        try { return gl.trialBalance(null, LocalDate.of(2027, 12, 31)).rows.firstOrNull { it.code == code }?.let { it.debit - it.credit } ?: BigDecimal.ZERO } finally { principal.principal = prev }
    }

    @Test fun `la ultima cuota absorbe el redondeo y nunca se deprecia de mas`() = runBlocking {
        gl.seedChart()
        val a = fa.register("PC-1", "Laptop", "1.2.1.02", LocalDate.of(2026, 8, 15), bd("1000"), BigDecimal.ZERO, 3, "1.1.1.02")
        assertEquals(0, bd("1000").compareTo(bal("1.2.1.02")))
        assertEquals(0, fa.depreciate(2026, 8).assetsDepreciated)                          // mes de puesta en servicio: aún no
        val r11 = fa.depreciate(2026, 9); val r12 = fa.depreciate(2026, 10); val r1 = fa.depreciate(2026, 11)
        assertEquals(0, bd("333.33").compareTo(r11.total)); assertEquals(0, bd("333.33").compareTo(r12.total)); assertEquals(0, bd("333.34").compareTo(r1.total))
        assertEquals(0, fa.depreciate(2026, 12).assetsDepreciated)                         // ya totalmente depreciado
        assertEquals(0, bd("1000").compareTo(fa.assets().single { it.id == a.id }.accumulated))
        assertEquals(0, bd("1000").compareTo(bal("5.2.4"))); assertEquals(0, bd("-1000").compareTo(bal("1.2.1.99")))
        Unit
    }

    @Test fun `la corrida es idempotente por mes y respeta el valor residual`() = runBlocking {
        gl.seedChart(); fa.register("MQ-1", "Máquina", "1.2.1.01", LocalDate.of(2026, 11, 1), bd("1200"), bd("200"), 10, "1.1.1.02")   // base 1000 → 100/mes
        assertEquals(1, fa.depreciate(2026, 12).assetsDepreciated)
        val again = fa.depreciate(2026, 12); assertEquals(0, again.assetsDepreciated); assertEquals(1, again.alreadyDone)
        assertEquals(0, bd("100").compareTo(bal("5.2.4")))
        assertEquals(0, bd("1100").compareTo(fa.assets().single().bookValue))
        Unit
    }

    @Test fun `la baja lleva el valor en libros a perdida y retira el costo`() = runBlocking {
        gl.seedChart(); val a = fa.register("PC-2", "Laptop", "1.2.1.02", LocalDate.of(2026, 10, 1), bd("900"), BigDecimal.ZERO, 9, "1.1.1.02")
        fa.depreciate(2026, 11); fa.depreciate(2026, 12)                                    // 200 acumulado
        val d = fa.dispose(a.id, LocalDate.of(2026, 12, 31)); assertEquals(AssetStatus.DISPOSED, d.status)
        assertEquals(0, BigDecimal.ZERO.compareTo(bal("1.2.1.02"))); assertEquals(0, BigDecimal.ZERO.compareTo(bal("1.2.1.99"))); assertEquals(0, bd("700").compareTo(bal("5.2.6")))
        assertThrows(GlConflictException::class.java) { runBlocking { fa.dispose(a.id, LocalDate.of(2026, 12, 31)) } }
        assertEquals(0, fa.depreciate(2027, 1).assetsDepreciated)
        assertTrue(gl.trialBalance(null, LocalDate.of(2027, 12, 31)).balanced)
        Unit
    }

    @Test fun `el contador da de alta pero no deprecia, un mes cerrado rechaza la corrida y se validan los datos`() = runBlocking {
        gl.seedChart(); access.grant(ann, ErpRole.ACCOUNTANT)
        principal.principal = AuthenticatedPrincipal(ann, tenant, "MEMBER")
        fa.register("PC-3", "Laptop", "1.2.1.02", LocalDate.of(2026, 10, 1), bd("300"), BigDecimal.ZERO, 3, "1.1.1.02")
        assertThrows(GlForbiddenException::class.java) { runBlocking { fa.depreciate(2026, 11) } }
        principal.principal = AuthenticatedPrincipal(owner, tenant, "OWNER"); gl.closePeriod(2026, 11)
        assertThrows(GlConflictException::class.java) { runBlocking { fa.depreciate(2026, 11) } }
        assertThrows(GlValidationException::class.java) { runBlocking { fa.register("X", "x", "1.2.1.02", LocalDate.of(2026, 1, 1), bd("100"), bd("100"), 12, "1.1.1.02") } }   // residual = costo
        assertThrows(GlValidationException::class.java) { runBlocking { fa.register("X", "x", "1.2.1.02", LocalDate.of(2026, 1, 1), bd("100"), BigDecimal.ZERO, 0, "1.1.1.02") } }
        assertThrows(GlConflictException::class.java) { runBlocking { fa.register("PC-3", "dup", "1.2.1.02", LocalDate.of(2026, 1, 1), bd("100"), BigDecimal.ZERO, 12, "1.1.1.02") } }
        Unit
    }
}
