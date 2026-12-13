package org.stuvvion.stuverp.infrastructure.ai.hr

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.springframework.ai.chat.client.ChatClient
import org.springframework.ai.chat.prompt.ChatOptions
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import org.stuvvion.stuverp.core.port.output.hr.LlmPort
import org.stuvvion.stuverp.core.port.output.hr.LlmRequest
import org.stuvvion.stuverp.core.port.output.hr.LlmResult

/**
 * Adaptador del motor de IA de RR. HH. sobre Spring AI: usa el `ChatClient` ya configurado (proveedor, credenciales y modelo
 * predeterminado vienen de la configuración, nunca del código). No envía parámetros de muestreo (varios modelos actuales los
 * rechazan); solo modelo (si la política del tenant lo fija) y tope de salida. No registra prompts ni respuestas.
 */
@Component
class SpringAiLlmAdapter(
    private val chatClient: ChatClient,
    @Value("\${app.hr.ai.provider-name:spring-ai}") override val provider: String,
) : LlmPort {

    override suspend fun complete(request: LlmRequest): LlmResult = withContext(Dispatchers.IO) {
        val options = ChatOptions.builder().maxTokens(request.maxOutputTokens)
        request.model?.let { options.model(it) }
        val response = chatClient.prompt().system(request.system).user(request.user).options(options).call().chatResponse()
            ?: throw IllegalStateException("Respuesta vacía del proveedor")
        val text = response.result?.output?.text ?: throw IllegalStateException("Respuesta sin contenido")
        val usage = response.metadata.usage
        LlmResult(text, response.metadata.model?.ifBlank { null } ?: request.model, usage.promptTokens?.toLong() ?: 0, usage.completionTokens?.toLong() ?: 0)
    }
}
