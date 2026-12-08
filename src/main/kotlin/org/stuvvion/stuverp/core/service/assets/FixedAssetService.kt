package org.stuvvion.stuverp.core.service.assets

import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.model.finance.FixedAsset
import org.stuvvion.stuverp.core.port.input.finance.ManageFixedAssetUseCase
import org.stuvvion.stuverp.core.port.output.finance.FixedAssetRepositoryPort
import java.util.*

@Service
class FixedAssetService(
    private val assetRepo: FixedAssetRepositoryPort
) : ManageFixedAssetUseCase {

    override suspend fun registerAsset(asset: FixedAsset): FixedAsset {
        return assetRepo.save(asset)
    }

    override suspend fun performMonthlyDepreciation(tenantId: UUID): Boolean {
        val assets = assetRepo.findAll(tenantId)
        assets.forEach { asset ->
            val monthlyDepreciation = asset.purchasePrice.divide(java.math.BigDecimal(asset.usefulLifeMonths), 2, java.math.RoundingMode.HALF_UP)
            val updated = asset.copy(accumulatedDepreciation = asset.accumulatedDepreciation.add(monthlyDepreciation))
            assetRepo.save(updated)
        }
        return true
    }

    override suspend fun listAssets(tenantId: UUID): List<FixedAsset> {
        return assetRepo.findAll(tenantId)
    }
}
