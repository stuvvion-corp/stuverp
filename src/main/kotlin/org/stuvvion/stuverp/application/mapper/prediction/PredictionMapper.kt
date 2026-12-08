package org.stuvvion.stuverp.application.mapper.prediction

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ObjectNode
import org.stuvvion.stuverp.application.dto.request.predictions.PredictionRequest
import org.stuvvion.stuverp.application.dto.response.invoice.InvoiceData
import org.stuvvion.stuverp.core.enums.type.ModelType
import java.time.ZoneId

object PredictionMapper {
    private val mapper = ObjectMapper()

    fun toSalesPredictionRequest(invoice: InvoiceData): PredictionRequest {
        val inputData: ObjectNode = mapper.createObjectNode()

        inputData.put("amount", invoice.total.toDoubleOrNull() ?: 0.0)
        inputData.put("currency", invoice.currency)
        inputData.put("dayOfWeek", invoice.date.atZone(ZoneId.systemDefault()).dayOfWeek.value)
        inputData.put("providerId", invoice.providerInfo.id)
        inputData.put("itemCount", invoice.items.size)

        return PredictionRequest(
            modelType = ModelType.SALES_FORECAST,
            inputData = mapOf("invoice_features" to inputData),
            horizon = "30d",
            confidenceThreshold = 0.85
        )
    }
}
