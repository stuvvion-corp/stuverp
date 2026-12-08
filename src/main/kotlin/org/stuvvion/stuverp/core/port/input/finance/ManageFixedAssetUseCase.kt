package org.stuvvion.stuverp.core.port.input.finance

import org.stuvvion.stuverp.core.model.finance.FixedAsset
import java.util.UUID

interface ManageFixedAssetUseCase {
    suspend fun registerAsset(asset: FixedAsset): FixedAsset
    suspend fun performMonthlyDepreciation(tenantId: UUID): Boolean
    suspend fun listAssets(tenantId: UUID): List<FixedAsset>
}