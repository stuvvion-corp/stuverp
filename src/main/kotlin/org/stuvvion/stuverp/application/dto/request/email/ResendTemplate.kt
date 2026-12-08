package org.stuvvion.stuverp.application.dto.request.email

import com.fasterxml.jackson.annotation.JsonProperty
import com.fasterxml.jackson.databind.JsonNode

data class ResendCreateTemplateRequest(
    val name: String,
    val html: String,
    val alias: String? = null,
    val from: String? = null,
    val subject: String? = null,
    @JsonProperty("reply_to")
    val replyTo: List<String>? = null,
    val text: String? = null,
    val variables: List<ResendTemplateVariableInput>? = null,
)

data class ResendTemplateVariableInput(
    val key: String,
    val type: String,
    val variables: Map<String, JsonNode>? = null,
)
