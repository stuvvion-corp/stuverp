package org.stuvvion.stuverp.core.port.input.hr

import java.util.UUID

interface ManageAttendanceUseCase {
    suspend fun punchIn(employeeId: UUID, lat: Double?, lon: Double?, ip: String): UUID
    suspend fun punchOut(recordId: UUID): Boolean
}