package org.stuvvion.stuverp.infrastructure.storage.hr

import kotlinx.coroutines.future.await
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import org.stuvvion.stuverp.core.model.hr.HrUnavailableException
import org.stuvvion.stuverp.core.port.output.hr.DocumentStoragePort
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider
import software.amazon.awssdk.core.async.AsyncRequestBody
import software.amazon.awssdk.core.async.AsyncResponseTransformer
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.s3.S3AsyncClient
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest
import software.amazon.awssdk.services.s3.model.GetObjectRequest
import software.amazon.awssdk.services.s3.model.PutObjectRequest
import software.amazon.awssdk.services.s3.model.ServerSideEncryption
import java.net.URI

/**
 * Documentos de RR. HH. en S3 (o compatible, p. ej. MinIO en local). Bucket privado, cifrado en reposo SSE-S3.
 * Credenciales: cadena por defecto de AWS (rol IAM de la instancia); claves estáticas solo para entornos locales.
 * Sin `APP_HR_DOCUMENTS_BUCKET` el submódulo falla cerrado (503).
 */
@Component
class S3DocumentStorageAdapter(
    @Value("\${app.hr.documents.bucket:}") private val bucket: String,
    @Value("\${app.hr.documents.region:us-east-1}") private val region: String,
    @Value("\${app.hr.documents.endpoint:}") private val endpoint: String,
    @Value("\${app.hr.documents.access-key:}") private val accessKey: String,
    @Value("\${app.hr.documents.secret-key:}") private val secretKey: String,
    @Value("\${app.hr.documents.sse:true}") private val serverSideEncryption: Boolean,
) : DocumentStoragePort {

    private val client: S3AsyncClient? by lazy {
        if (bucket.isBlank()) null else S3AsyncClient.builder().region(Region.of(region)).apply {
            if (endpoint.isNotBlank()) endpointOverride(URI.create(endpoint)).forcePathStyle(true)
            credentialsProvider(
                if (accessKey.isNotBlank()) StaticCredentialsProvider.create(AwsBasicCredentials.create(accessKey, secretKey))
                else DefaultCredentialsProvider.builder().build()
            )
        }.build()
    }

    override suspend fun put(key: String, contentType: String, bytes: ByteArray, sha256Hex: String) {
        val req = PutObjectRequest.builder().bucket(bucket).key(key).contentType(contentType).contentLength(bytes.size.toLong())
            .metadata(mapOf("sha256" to sha256Hex))
            .apply { if (serverSideEncryption) serverSideEncryption(ServerSideEncryption.AES256) }
            .build()
        s3().putObject(req, AsyncRequestBody.fromBytes(bytes)).await()
    }

    override suspend fun get(key: String): ByteArray =
        s3().getObject(GetObjectRequest.builder().bucket(bucket).key(key).build(), AsyncResponseTransformer.toBytes()).await().asByteArray()

    override suspend fun delete(key: String) {
        s3().deleteObject(DeleteObjectRequest.builder().bucket(bucket).key(key).build()).await()
    }

    private fun s3() = client ?: throw HrUnavailableException("Almacenamiento de documentos no configurado (APP_HR_DOCUMENTS_BUCKET)")
}
