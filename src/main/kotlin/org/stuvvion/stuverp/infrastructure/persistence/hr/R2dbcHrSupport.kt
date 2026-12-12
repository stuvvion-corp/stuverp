package org.stuvvion.stuverp.infrastructure.persistence.hr

import io.r2dbc.spi.Readable
import org.springframework.r2dbc.core.DatabaseClient
import java.math.BigDecimal
import java.time.Instant
import java.time.OffsetDateTime
import java.util.UUID

internal fun DatabaseClient.GenericExecuteSpec.bindOrNull(name: String, value: Any?, type: Class<*>): DatabaseClient.GenericExecuteSpec =
    if (value == null) bindNull(name, type) else bind(name, value)

internal fun Readable.uuid(name: String): UUID = get(name, UUID::class.java)!!
internal fun Readable.uuidOrNull(name: String): UUID? = get(name, UUID::class.java)
internal fun Readable.string(name: String): String = get(name, String::class.java)!!
internal fun Readable.stringOrNull(name: String): String? = get(name, String::class.java)
internal fun Readable.long(name: String): Long = get(name, java.lang.Long::class.java)!!.toLong()
internal fun Readable.int(name: String): Int = get(name, Integer::class.java)!!.toInt()
internal fun Readable.bool(name: String): Boolean = get(name, java.lang.Boolean::class.java)!!.booleanValue()
internal fun Readable.decimalOrNull(name: String): BigDecimal? = get(name, BigDecimal::class.java)
internal fun Readable.instant(name: String): Instant = get(name, OffsetDateTime::class.java)!!.toInstant()

internal fun Instant.toOffset(): OffsetDateTime = OffsetDateTime.ofInstant(this, java.time.ZoneOffset.UTC)
