package org.stuvvion.stuverp.application.dto.response.email

import com.fasterxml.jackson.annotation.JsonProperty
import com.fasterxml.jackson.databind.JsonNode

data class ResendEmailResponse(
    val id: String,
)

data class ResendBatchEmailResponse(
    val data: List<ResendEmailResponse>,
)

data class ResendEmailDetail(
    val `object`: String,
    val id: String,
    val to: List<String>,
    val from: String,
    @JsonProperty("created_at")
    val createdAt: String,
    val subject: String,
    val html: String? = null,
    val text: String? = null,
    val bcc: List<String>? = null,
    val cc: List<String>? = null,
    @JsonProperty("reply_to")
    val replyTo: List<String>? = null,
    @JsonProperty("last_event")
    val lastEvent: String,
)