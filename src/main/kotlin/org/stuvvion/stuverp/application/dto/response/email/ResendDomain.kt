package org.stuvvion.stuverp.application.dto.response.email

data class ResendDomainRecord(
    val record: String,
    val name: String,
    val type: String,
    val ttl: String? = null,
    val status: String,
    val value: String,
    val priority: Int? = null,
)
data class ResendDomainResponse(
    val id: String,
    val name: String,
    val created_at: String,
    val status: String,
    val records: List<ResendDomainRecord>? = null,
    val region: String,
)

data class ResendDomainItem(
    val id: String,
    val name: String,
    val status: String,
    val created_at: String,
    val region: String,
)

data class ResendDomainsListResponse(
    val data: List<ResendDomainItem>,
)
