package org.stuvvion.stuverp.core.port.input.management

import java.util.UUID

interface ProcessBulkImportUseCase {
    suspend fun importCsv(type: String, csv: String, tenantId: UUID): Map<String, Any>
}