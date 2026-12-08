package org.stuvvion.stuverp.infrastructure.persistence.repository.hr

import org.springframework.data.repository.kotlin.CoroutineCrudRepository
import org.stuvvion.stuverp.infrastructure.persistence.entity.hr.AttendanceRecordEntity
import java.util.UUID

interface R2DBCAttendanceRepository : CoroutineCrudRepository<AttendanceRecordEntity, UUID>