package org.stuvvion.stuverp.core.ai.service

import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.ai.model.*
import org.stuvvion.stuverp.core.ai.port.AiEnginePort
import org.stuvvion.stuverp.core.port.input.ai.*
import org.stuvvion.stuverp.core.port.output.cache.CachePort
import org.stuvvion.stuverp.shared.util.CacheKeyGenerator
import java.time.Duration

@Service
class FiscalIntelligenceService(
    private val aiEnginePort: AiEnginePort,
    private val cache: CachePort,
    @Value("\${ai.fiscal.cache.ttl:600}") private val ttl: Long
) : ExtractInvoiceUseCase,
    ClassifyProductUseCase,
    EvaluateComplianceUseCase {

    private val logger = LoggerFactory.getLogger(FiscalIntelligenceService::class.java)

    companion object {
        private const val CLASSIFY_PREFIX = "ai:classify"
        private const val COMPLIANCE_PREFIX = "ai:compliance"
    }

    override suspend fun extract(
        imageBytes: ByteArray,
        country: String
    ): InvoiceExtractionResult {

        val prompt = """
            Extract structured fiscal invoice data for country: $country.
            Return strict JSON.
        """.trimIndent()

        return aiEnginePort.analyzeImage(
            prompt,
            imageBytes,
            "image/png",
            InvoiceExtractionResult::class.java
        )
    }

    override suspend fun classify(
        description: String
    ): ProductClassificationResult {

        val key = CacheKeyGenerator.generate(CLASSIFY_PREFIX, description)

        cache.get(key, ProductClassificationResult::class.java)?.let {
            return it
        }

        val result = aiEnginePort.generateStructured(
            """
            Classify ERP product:
            $description
            Return strict JSON.
            """.trimIndent(),
            ProductClassificationResult::class.java
        )

        cache.put(key, result, Duration.ofSeconds(ttl))

        return result
    }

    override suspend fun evaluate(
        financialData: String
    ): ComplianceRiskResult {

        val key = CacheKeyGenerator.generate(COMPLIANCE_PREFIX, financialData)

        cache.get(key, ComplianceRiskResult::class.java)?.let {
            return it
        }

        val result = aiEnginePort.generateStructured(
            """
            Analyze fiscal compliance risk.
            Data: $financialData
            Return strict JSON.
            """.trimIndent(),
            ComplianceRiskResult::class.java
        )

        cache.put(key, result, Duration.ofSeconds(ttl))

        return result
    }
}