package org.stuvvion.stuverp.application.rest

import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.*
import org.springframework.web.multipart.MultipartFile
import org.stuvvion.stuverp.core.ai.model.ComplianceRiskResult
import org.stuvvion.stuverp.core.ai.model.InvoiceExtractionResult
import org.stuvvion.stuverp.core.ai.model.ProductClassificationResult
import org.stuvvion.stuverp.core.port.input.ai.ClassifyProductUseCase
import org.stuvvion.stuverp.core.port.input.ai.EvaluateComplianceUseCase
import org.stuvvion.stuverp.core.port.input.ai.ExtractInvoiceUseCase

@RestController
@RequestMapping("/api/v1/ai/fiscal")
class AIFiscalController(
    private val extractInvoiceUseCase: ExtractInvoiceUseCase,
    private val classifyProductUseCase: ClassifyProductUseCase,
    private val evaluateComplianceUseCase: EvaluateComplianceUseCase
) {

    @PostMapping("/invoice")
    @ResponseStatus(HttpStatus.OK)
    suspend fun extractInvoice(
        @RequestParam("file") file: MultipartFile,
        @RequestParam("country") country: String
    ): InvoiceExtractionResult =
        extractInvoiceUseCase.extract(file.bytes, country)

    @PostMapping("/classify")
    @ResponseStatus(HttpStatus.OK)
    suspend fun classify(
        @RequestBody body: Map<String, String>
    ): ProductClassificationResult =
        classifyProductUseCase.classify(
            body["description"]
                ?: throw IllegalArgumentException("description is required")
        )

    @PostMapping("/compliance")
    @ResponseStatus(HttpStatus.OK)
    suspend fun evaluateCompliance(
        @RequestBody body: Map<String, String>
    ): ComplianceRiskResult =
        evaluateComplianceUseCase.evaluate(
            body["data"]
                ?: throw IllegalArgumentException("data is required")
        )
}