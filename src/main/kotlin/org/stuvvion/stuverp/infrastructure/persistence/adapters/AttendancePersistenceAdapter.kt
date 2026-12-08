package org.stuvvion.stuverp.infrastructure.persistence.adapters

import org.springframework.stereotype.Component
import org.stuvvion.stuverp.application.mapper.hr.HRMapper
import org.stuvvion.stuverp.core.model.hr.AttendanceRecord
import org.stuvvion.stuverp.core.port.output.hr.AttendanceRepositoryPort
import org.stuvvion.stuverp.infrastructure.persistence.repository.hr.R2DBCAttendanceRepository
import java.util.UUID

@Component
class AttendancePersistenceAdapter(
    private val repo: R2DBCAttendanceRepository
) : AttendanceRepositoryPort {
    override suspend fun save(record: AttendanceRecord): AttendanceRecord =
        HRMapper.toDomain(repo.save(HRMapper.toEntity(record)))

    override suspend fun findById(recordId: UUID): AttendanceRecord? =
        repo.findById(recordId)?.let { HRMapper.toDomain(it) }
}