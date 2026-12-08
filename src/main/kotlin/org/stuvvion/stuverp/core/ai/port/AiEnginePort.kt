package org.stuvvion.stuverp.core.ai.port

interface AiEnginePort {

    fun <T : Any> generateStructured(
        prompt: String,
        responseType: Class<T>
    ): T

    fun <T : Any> analyzeImage(
        prompt: String,
        imageBytes: ByteArray,
        mimeType: String,
        responseType: Class<T>
    ): T
}

// Extension functions reified para uso cómodo
inline fun <reified T : Any> AiEnginePort.generateStructured(prompt: String): T =
    generateStructured(prompt, T::class.java)

inline fun <reified T : Any> AiEnginePort.analyzeImage(
    prompt: String,
    imageBytes: ByteArray,
    mimeType: String
): T = analyzeImage(prompt, imageBytes, mimeType, T::class.java)