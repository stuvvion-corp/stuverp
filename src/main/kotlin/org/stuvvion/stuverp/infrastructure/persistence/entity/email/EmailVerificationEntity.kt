package org.stuvvion.stuverp.infrastructure.persistence.entity.email

import org.springframework.data.annotation.Id
import org.springframework.data.relational.core.mapping.Column
import org.springframework.data.relational.core.mapping.Table
import java.time.Instant
import java.util.UUID

@Table("email_verification")
data class EmailVerificationEntity(
    @Id val id: UUID = UUID.randomUUID(),
    val token: String,
    @Column("user_id") val userId: UUID,
    val createdAt: Instant = Instant.now(),
    val expiresAt: Instant
)