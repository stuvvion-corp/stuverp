package org.stuvvion.stuverp.core.service.importing

import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.enums.type.CustomerType
import org.stuvvion.stuverp.core.enums.type.IdentificationType
import org.stuvvion.stuverp.core.model.customer.Customer
import org.stuvvion.stuverp.core.model.product.Product
import org.stuvvion.stuverp.core.port.input.customer.ManageCustomerUseCase
import org.stuvvion.stuverp.core.port.input.management.ProcessBulkImportUseCase
import org.stuvvion.stuverp.core.port.input.product.ManageProductUseCase
import java.util.UUID

@Service
class BulkImportService(
    private val customerUseCase: ManageCustomerUseCase,
    private val productUseCase: ManageProductUseCase
) : ProcessBulkImportUseCase {

    private val logger = LoggerFactory.getLogger(BulkImportService::class.java)

    override suspend fun importCsv(type: String, csv: String, tenantId: UUID): Map<String, Any> {
        return when (type.lowercase()) {
            "customers" -> importCustomers(csv, tenantId)
            "products" -> importProducts(csv, tenantId)
            else -> throw IllegalArgumentException("Unsupported import type: $type")
        }
    }

    private suspend fun importCustomers(csv: String, tenantId: UUID): Map<String, Any> {
        val lines = csv.trim().lines().filter { it.isNotBlank() }
        require(lines.isNotEmpty()) { "The CSV file is empty" }

        val headers = lines.first().split(",").map { it.trim() }
        val rows = lines.drop(1)

        val errors = mutableListOf<Map<String, Any>>()
        var successCount = 0

        rows.forEachIndexed { index, line ->
            val rowNumber = index + 2 // +1 for header, +1 for 1-based index
            val cols = line.split(",").map { it.trim() }

            if (cols.size != headers.size) {
                errors.add(mapOf("row" to rowNumber, "error" to "Column count does not match header"))
                return@forEachIndexed
            }
            val values = headers.zip(cols).toMap()

            try {
                val customer = Customer(
                    tenantId = tenantId,
                    identificationType = IdentificationType.valueOf(
                        (values["identificationType"] ?: throw IllegalArgumentException("Missing column 'identificationType'")).uppercase()
                    ),
                    taxId = values["taxId"]?.takeIf { it.isNotBlank() },
                    name = values["name"]?.takeIf { it.isNotBlank() }
                        ?: throw IllegalArgumentException("Missing column 'name'"),
                    tradeName = values["tradeName"]?.takeIf { it.isNotBlank() },
                    email = values["email"]?.takeIf { it.isNotBlank() }
                        ?: throw IllegalArgumentException("Missing column 'email'"),
                    phone = values["phone"]?.takeIf { it.isNotBlank() },
                    street = values["street"]?.takeIf { it.isNotBlank() },
                    city = values["city"]?.takeIf { it.isNotBlank() },
                    state = values["state"]?.takeIf { it.isNotBlank() },
                    country = values["country"]?.takeIf { it.isNotBlank() } ?: "EC",
                    postalCode = values["postalCode"]?.takeIf { it.isNotBlank() },
                    customerType = values["customerType"]?.takeIf { it.isNotBlank() }
                        ?.let { CustomerType.valueOf(it.uppercase()) } ?: CustomerType.NATIONAL
                )
                customerUseCase.createCustomer(customer)
                successCount++
            } catch (ex: Exception) {
                logger.warn("[BULK-IMPORT] Invalid row $rowNumber (tenant $tenantId): ${ex.message}")
                errors.add(mapOf("row" to rowNumber, "error" to (ex.message ?: "Unknown error")))
            }
        }

        return mapOf(
            "type" to "customers",
            "totalRows" to rows.size,
            "processedCount" to successCount,
            "errorCount" to errors.size,
            "errors" to errors,
            "status" to if (errors.isEmpty()) "SUCCESS" else "PARTIAL_SUCCESS"
        )
    }

    private suspend fun importProducts(csv: String, tenantId: UUID): Map<String, Any> {
        val lines = csv.trim().lines().filter { it.isNotBlank() }
        require(lines.isNotEmpty()) { "The CSV file is empty" }

        val headers = lines.first().split(",").map { it.trim() }
        val rows = lines.drop(1)

        val errors = mutableListOf<Map<String, Any>>()
        var successCount = 0

        rows.forEachIndexed { index, line ->
            val rowNumber = index + 2
            val cols = line.split(",").map { it.trim() }

            if (cols.size != headers.size) {
                errors.add(mapOf("row" to rowNumber, "error" to "Column count does not match header"))
                return@forEachIndexed
            }
            val values = headers.zip(cols).toMap()

            try {
                val product = Product(
                    tenantId = tenantId,
                    code = values["code"]?.takeIf { it.isNotBlank() }
                        ?: throw IllegalArgumentException("Missing column 'code'"),
                    name = values["name"]?.takeIf { it.isNotBlank() }
                        ?: throw IllegalArgumentException("Missing column 'name'"),
                    price = values["price"]?.toDoubleOrNull()
                        ?: throw IllegalArgumentException("Invalid or missing column 'price'"),
                    category = values["category"]?.takeIf { it.isNotBlank() }
                        ?: throw IllegalArgumentException("Missing column 'category'"),
                    taxRate = values["taxRate"]?.toDoubleOrNull()
                        ?: throw IllegalArgumentException("Invalid or missing column 'taxRate'")
                )
                productUseCase.createProduct(product)
                successCount++
            } catch (ex: Exception) {
                logger.warn("[BULK-IMPORT] Invalid row $rowNumber (tenant $tenantId): ${ex.message}")
                errors.add(mapOf("row" to rowNumber, "error" to (ex.message ?: "Unknown error")))
            }
        }

        return mapOf(
            "type" to "products",
            "totalRows" to rows.size,
            "processedCount" to successCount,
            "errorCount" to errors.size,
            "errors" to errors,
            "status" to if (errors.isEmpty()) "SUCCESS" else "PARTIAL_SUCCESS"
        )
    }
}