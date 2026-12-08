package org.stuvvion.stuverp.infrastructure.persistence.entity.sri

import org.springframework.data.annotation.Id
import org.springframework.data.relational.core.mapping.Table
import java.time.Instant
import java.util.UUID

@Table("ats_reports")
data class AtsReportEntity(
    @Id val id: UUID = UUID.randomUUID(),
    val period: String,
    val xmlContent: String,
    val createdAt: Instant = Instant.now()
)