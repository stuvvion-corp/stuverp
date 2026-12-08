package org.stuvvion.stuverp.infrastructure.ai.adapter

import org.springframework.ai.chat.client.ChatClient
import org.springframework.ai.converter.BeanOutputConverter
import org.springframework.ai.content.Media
import org.springframework.core.ParameterizedTypeReference
import org.springframework.core.io.ByteArrayResource
import org.springframework.stereotype.Component
import org.springframework.util.MimeType
import org.stuvvion.stuverp.core.ai.port.AiEnginePort

@Component
class SpringAiEngineAdapter(
    private val chatClient: ChatClient
) : AiEnginePort {

    override fun <T : Any> generateStructured(
        prompt: String,
        responseType: Class<T>
    ): T {
        // Usar entity(Class<T>) directamente — ChatClient lo maneja internamente
        return chatClient.prompt()
            .user(prompt)
            .call()
            .entity(responseType)
            ?: throw IllegalStateException("AI structured conversion failed")
    }

    override fun <T : Any> analyzeImage(
        prompt: String,
        imageBytes: ByteArray,
        mimeType: String,
        responseType: Class<T>
    ): T {
        val media = Media(
            MimeType.valueOf(mimeType),
            ByteArrayResource(imageBytes)
        )

        return chatClient.prompt()
            .user { u ->
                u.text(prompt)
                u.media(media)
            }
            .call()
            .entity(responseType)
            ?: throw IllegalStateException("AI image conversion failed")
    }
}