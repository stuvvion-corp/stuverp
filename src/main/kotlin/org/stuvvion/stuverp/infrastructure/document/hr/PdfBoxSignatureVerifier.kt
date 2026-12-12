package org.stuvvion.stuverp.infrastructure.document.hr

import org.apache.pdfbox.Loader
import org.bouncycastle.asn1.cms.Attribute
import org.bouncycastle.asn1.cms.CMSAttributes
import org.bouncycastle.asn1.cms.Time
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.X509CertificateHolder
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cms.CMSProcessableByteArray
import org.bouncycastle.cms.CMSSignedData
import org.bouncycastle.cms.jcajce.JcaSimpleSignerInfoVerifierBuilder
import org.bouncycastle.operator.DefaultAlgorithmNameFinder
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import org.stuvvion.stuverp.core.model.hr.HrUnavailableException
import org.stuvvion.stuverp.core.model.hr.HrValidationException
import org.stuvvion.stuverp.core.model.hr.contract.PdfVerification
import org.stuvvion.stuverp.core.model.hr.contract.SignatureCheck
import org.stuvvion.stuverp.core.port.output.hr.PdfSignatureVerifierPort
import java.io.ByteArrayInputStream
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.security.cert.CertPathBuilder
import java.security.cert.CertStore
import java.security.cert.CertificateFactory
import java.security.cert.CollectionCertStoreParameters
import java.security.cert.PKIXBuilderParameters
import java.security.cert.TrustAnchor
import java.security.cert.X509CertSelector
import java.security.cert.X509Certificate
import java.util.Date
import java.util.HexFormat

/**
 * Verifica cada firma del PDF: integridad CMS sobre los bytes firmados (ByteRange), cobertura del archivo completo,
 * vigencia del certificado a la hora de firma y cadena hasta las CA de confianza configuradas
 * (`app.hr.signatures.trust-anchors`: archivo PEM). Sin CA configuradas, falla cerrado.
 * La consulta de revocación (OCSP/CRL) no se realiza aquí.
 */
@Component
class PdfBoxSignatureVerifier(private val anchors: List<X509Certificate>) : PdfSignatureVerifierPort {

    @org.springframework.beans.factory.annotation.Autowired
    constructor(@Value("\${app.hr.signatures.trust-anchors:}") path: String) : this(loadAnchors(path))

    override fun verify(pdf: ByteArray): PdfVerification {
        if (anchors.isEmpty()) throw HrUnavailableException("Verificación de firmas no configurada (app.hr.signatures.trust-anchors)")
        val checks = try {
            Loader.loadPDF(pdf).use { doc -> doc.signatureDictionaries.map { sig -> check(pdf, sig.byteRange, sig.getContents(pdf), sig.getSignedContent(pdf), sig.signDate?.toInstant()) } }
        } catch (e: HrValidationException) { throw e } catch (e: Exception) {
            throw HrValidationException("El archivo no es un PDF firmado válido: ${e.javaClass.simpleName}")
        }
        return PdfVerification(checks, HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(pdf)))
    }

    private fun check(pdf: ByteArray, byteRange: IntArray, contents: ByteArray, signed: ByteArray, dictTime: java.time.Instant?): SignatureCheck {
        val problems = mutableListOf<String>()
        val cms = CMSSignedData(CMSProcessableByteArray(signed), contents)
        val signer = cms.signerInfos.signers.singleOrNull() ?: throw HrValidationException("Cada firma debe tener un único firmante CMS")
        @Suppress("UNCHECKED_CAST")
        val holder = (cms.certificates.getMatches(signer.sid as org.bouncycastle.util.Selector<X509CertificateHolder>) as Collection<X509CertificateHolder>).firstOrNull()
            ?: throw HrValidationException("La firma no incluye el certificado del firmante")
        val converter = JcaX509CertificateConverter()
        val cert = converter.getCertificate(holder)
        val integrity = runCatching { signer.verify(JcaSimpleSignerInfoVerifierBuilder().build(cert)) }.getOrDefault(false)
        if (!integrity) problems += "Integridad CMS inválida"
        val signingTime = signer.signedAttributes?.get(CMSAttributes.signingTime)?.let { a: Attribute ->
            Time.getInstance(a.attrValues.getObjectAt(0)).date.toInstant()
        } ?: dictTime
        val at = signingTime ?: java.time.Instant.now()
        val validAt = !at.isBefore(cert.notBefore.toInstant()) && !at.isAfter(cert.notAfter.toInstant())
        if (!validAt) problems += "Certificado fuera de vigencia a la hora de firma"
        val covers = byteRange.size == 4 && byteRange[0] == 0 && byteRange[2].toLong() + byteRange[3] == pdf.size.toLong()
        @Suppress("UNCHECKED_CAST")
        val extra = (cms.certificates.getMatches(null) as Collection<X509CertificateHolder>).map { converter.getCertificate(it) }
        val trusted = chainTrusted(cert, extra, Date.from(at))
        if (!trusted) problems += "Cadena de certificación no confiable"
        val identity = identityValues(holder, cert)
        return SignatureCheck(holder.subject.toString(), holder.issuer.toString(), cert.serialNumber.toString(16),
            cert.notBefore.toInstant(), cert.notAfter.toInstant(), signingTime, DefaultAlgorithmNameFinder().getAlgorithmName(signer.digestAlgorithmID),
            covers, integrity, validAt, trusted, identity, problems)
    }

    private fun chainTrusted(cert: X509Certificate, intermediates: List<X509Certificate>, at: Date): Boolean = runCatching {
        val selector = X509CertSelector().apply { certificate = cert }
        val params = PKIXBuilderParameters(anchors.map { TrustAnchor(it, null) }.toSet(), selector).apply {
            isRevocationEnabled = false
            date = at
            addCertStore(CertStore.getInstance("Collection", CollectionCertStoreParameters(intermediates + cert)))
        }
        CertPathBuilder.getInstance("PKIX").build(params)
        true
    }.getOrDefault(false)

    /** Valores del sujeto (CN, SERIALNUMBER, UID, OID propios de las CA) y nombres alternativos, para validar la identidad del firmante. */
    private fun identityValues(holder: X509CertificateHolder, cert: X509Certificate): Set<String> {
        val subject = X500Name.getInstance(holder.subject.toASN1Primitive())
        val rdn = subject.rdNs.flatMap { it.typesAndValues.toList() }.map { it.value.toString() }
        val san = runCatching { cert.subjectAlternativeNames?.mapNotNull { it.getOrNull(1)?.toString() } }.getOrNull().orEmpty()
        return (rdn + san).toSet()
    }

    companion object {
        fun loadAnchors(path: String): List<X509Certificate> {
            if (path.isBlank()) return emptyList()
            val bytes = Files.readAllBytes(Path.of(path))
            @Suppress("UNCHECKED_CAST")
            return CertificateFactory.getInstance("X.509").generateCertificates(ByteArrayInputStream(bytes)).toList() as List<X509Certificate>
        }
    }
}
