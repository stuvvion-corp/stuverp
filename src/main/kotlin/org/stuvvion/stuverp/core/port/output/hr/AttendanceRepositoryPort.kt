package org.stuvvion.stuverp.core.port.output.hr

import org.stuvvion.stuverp.core.model.hr.AttendanceRecord
import java.util.UUID

interface AttendanceRepositoryPort {
    suspend fun save(record: AttendanceRecord): AttendanceRecord
    suspend fun findById(recordId: UUID): AttendanceRecord?
}