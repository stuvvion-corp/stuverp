package org.stuvvion.stuverp.application.dto.request.management

import jakarta.validation.constraints.NotBlank

data class BulkImportRequest(
    @field:NotBlank(message = "Type is mandatory (products/customers)")
    val type: String,
    @field:NotBlank(message = "CSV content is mandatory")
    val csvContent: String
)