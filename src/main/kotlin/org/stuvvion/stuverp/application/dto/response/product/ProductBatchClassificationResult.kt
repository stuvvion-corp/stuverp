package org.stuvvion.stuverp.application.dto.response.product

data class ProductBatchClassificationResult(
    val successful: List<ProductResponse>,
    val failed: List<ProductClassificationError>,
    val summary: ProductClassificationSummary
)