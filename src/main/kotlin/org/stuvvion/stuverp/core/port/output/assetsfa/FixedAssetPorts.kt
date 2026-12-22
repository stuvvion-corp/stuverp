package org.stuvvion.stuverp.core.port.output.assetsfa

import org.stuvvion.stuverp.core.model.assets.Asset
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

interface FixedAssetsRepositoryPort {
    suspend fun insert(a: Asset): Boolean
    suspend fun asset(tenantId: UUID, id: UUID, lock: Boolean): Asset?
    suspend fun assets(tenantId: UUID, activeOnly: Boolean): List<Asset>
    /** Activos activos del tenant, bloqueados (FOR UPDATE) hasta el fin de la transacción: dos corridas simultáneas no depreciarían dos veces. */
    suspend fun activeLocked(tenantId: UUID): List<Asset>
    /** false si ese activo ya tiene la cuota de ese mes (idempotencia por PK). */
    suspend fun registerDepreciation(tenantId: UUID, assetId: UUID, period: LocalDate, amount: BigDecimal): Boolean
    suspend fun setAccumulated(tenantId: UUID, id: UUID, accumulated: BigDecimal)
    suspend fun markDisposed(tenantId: UUID, id: UUID)
}
