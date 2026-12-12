package org.stuvvion.stuverp.hr

import org.apache.pdfbox.Loader
import org.apache.pdfbox.pdmodel.interactive.digitalsignature.PDSignature
import org.apache.pdfbox.pdmodel.interactive.digitalsignature.SignatureInterface
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.KeyUsage
import org.bouncycastle.cert.jcajce.JcaCertStore
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.cms.CMSProcessableByteArray
import org.bouncycastle.cms.CMSSignedDataGenerator
import org.bouncycastle.cms.jcajce.JcaSignerInfoGeneratorBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.bouncycastle.operator.jcajce.JcaDigestCalculatorProviderBuilder
import org.stuvvion.stuverp.core.model.hr.contract.*
import org.stuvvion.stuverp.core.port.output.hr.HrContractRepositoryPort
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.Calendar
import java.util.Date
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

/** PKI de prueba: CA raíz y certificados de firmante con la cédula en SERIALNUMBER (como las CA acreditadas en Ecuador). */
class TestPki(caName: String = "CN=CA Prueba, O=Stuvvion Test, C=EC") {
    private val serial = AtomicLong(System.nanoTime())
    private val caKeys = keys()
    val ca: X509Certificate = cert(X500Name(caName), X500Name(caName), caKeys.public, caKeys.private, ca = true,
        from = Instant.now().minus(10, ChronoUnit.DAYS), to = Instant.now().plus(3650, ChronoUnit.DAYS))

    data class Identity(val cert: X509Certificate, val key: PrivateKey, val chain: List<X509Certificate>)

    fun issue(name: String, idNumber: String, from: Instant = Instant.now().minus(1, ChronoUnit.DAYS),
              to: Instant = Instant.now().plus(365, ChronoUnit.DAYS)): Identity {
        val k = keys()
        val c = cert(X500Name("CN=$name, SERIALNUMBER=$idNumber, C=EC"), org.bouncycastle.cert.jcajce.JcaX509CertificateHolder(ca).subject, k.public, caKeys.private, false, from, to)
        return Identity(c, k.private, listOf(c, ca))
    }

    private fun keys(): KeyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()

    private fun cert(subject: X500Name, issuer: X500Name, pub: java.security.PublicKey, signKey: PrivateKey, ca: Boolean, from: Instant, to: Instant): X509Certificate {
        val b = JcaX509v3CertificateBuilder(issuer, BigInteger.valueOf(serial.incrementAndGet()), Date.from(from), Date.from(to), subject, pub)
            .addExtension(Extension.basicConstraints, true, BasicConstraints(ca))
            .addExtension(Extension.keyUsage, true, KeyUsage(if (ca) KeyUsage.keyCertSign or KeyUsage.cRLSign else KeyUsage.digitalSignature or KeyUsage.nonRepudiation))
        return JcaX509CertificateConverter().getCertificate(b.build(JcaContentSignerBuilder("SHA256withRSA").build(signKey)))
    }

    companion object {
        /** Firma PAdES básica (adbe.pkcs7.detached) como revisión incremental: conserva los bytes previos del PDF. */
        fun sign(pdf: ByteArray, id: Identity, name: String = "Firmante"): ByteArray = Loader.loadPDF(pdf).use { doc ->
            val sig = PDSignature().apply {
                setFilter(PDSignature.FILTER_ADOBE_PPKLITE); setSubFilter(PDSignature.SUBFILTER_ADBE_PKCS7_DETACHED)
                setName(name); signDate = Calendar.getInstance()
            }
            doc.addSignature(sig, SignatureInterface { content ->
                val gen = CMSSignedDataGenerator()
                gen.addSignerInfoGenerator(JcaSignerInfoGeneratorBuilder(JcaDigestCalculatorProviderBuilder().build())
                    .build(JcaContentSignerBuilder("SHA256withRSA").build(id.key), id.cert))
                gen.addCertificates(JcaCertStore(id.chain))
                gen.generate(CMSProcessableByteArray(content.readAllBytes()), false).encoded
            })
            ByteArrayOutputStream().also { doc.saveIncremental(it) }.toByteArray()
        }
    }
}

class InMemoryContracts : HrContractRepositoryPort {
    val templates = mutableListOf<DocumentTemplate>()
    val contracts = linkedMapOf<UUID, Contract>()
    val requests = linkedMapOf<UUID, SignatureRequest>()
    val signers = linkedMapOf<UUID, Signer>()

    override suspend fun findTemplate(tenantId: UUID, id: UUID) = templates.firstOrNull { it.id == id && it.tenantId == tenantId }
    override suspend fun latestTemplate(tenantId: UUID, code: String) = templates.filter { it.tenantId == tenantId && it.code == code }.maxByOrNull { it.version }
    override suspend fun listTemplates(tenantId: UUID, includeInactive: Boolean) =
        templates.filter { it.tenantId == tenantId }.groupBy { it.code }.values.map { l -> l.maxBy { it.version } }.filter { includeInactive || it.active }
    override suspend fun insertTemplate(t: DocumentTemplate) { templates += t }
    override suspend fun setTemplateActive(tenantId: UUID, code: String, active: Boolean): Int {
        var n = 0
        templates.replaceAll { if (it.tenantId == tenantId && it.code == code) { n++; it.copy(active = active) } else it }
        return n
    }

    override suspend fun findContract(tenantId: UUID, id: UUID) = contracts[id]?.takeIf { it.tenantId == tenantId }
    override suspend fun contractsByEmployee(tenantId: UUID, employeeId: UUID) = contracts.values.filter { it.tenantId == tenantId && it.employeeId == employeeId }
    override suspend fun contractsEndingBetween(tenantId: UUID, from: LocalDate, to: LocalDate) =
        contracts.values.filter { it.tenantId == tenantId && it.status == ContractStatus.SIGNED && it.endDate != null && it.endDate!! in from..to }
    override suspend fun insertContract(c: Contract) { contracts[c.id] = c }
    override suspend fun updateContract(c: Contract, expectedVersion: Long): Contract? {
        if (contracts[c.id]?.version != expectedVersion) return null
        return c.copy(version = expectedVersion + 1).also { contracts[c.id] = it }
    }

    override suspend fun findRequest(tenantId: UUID, id: UUID) = requests[id]?.takeIf { it.tenantId == tenantId }
    override suspend fun openRequestForDocument(tenantId: UUID, documentId: UUID) =
        requests.values.firstOrNull { it.tenantId == tenantId && it.documentId == documentId && it.status == SignatureStatus.PENDING }
    override suspend fun requestsByEmployee(tenantId: UUID, employeeId: UUID) = requests.values.filter { it.tenantId == tenantId && it.employeeId == employeeId }
    override suspend fun insertRequest(r: SignatureRequest) { requests[r.id] = r }
    override suspend fun updateRequest(r: SignatureRequest, expectedVersion: Long): SignatureRequest? {
        if (requests[r.id]?.version != expectedVersion) return null
        return r.copy(version = expectedVersion + 1).also { requests[r.id] = it }
    }
    override suspend fun signers(tenantId: UUID, requestId: UUID) =
        signers.values.filter { it.tenantId == tenantId && it.requestId == requestId }.sortedBy { it.order }
    override suspend fun insertSigner(s: Signer) { signers[s.id] = s }
    override suspend fun updateSigner(s: Signer) { signers[s.id] = s }
}

const val SAMPLE_CONTRACT = """<html><head><style>body{font-family:serif}</style></head><body>
<h1>Contrato de trabajo</h1>
<p>Entre {{company.name}} y {{employee.fullName}}, con identificación {{employee.idNumber}}, se celebra el contrato
{{contract.type}} desde {{contract.startDate}} para el cargo {{position.title}}. Remuneración: {{employee.baseSalary}} USD.</p>
<p>Cláusula especial: {{extra.clausula}}</p>
</body></html>"""
