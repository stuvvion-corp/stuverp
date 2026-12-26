package org.stuvvion.stuverp.core.service.companysetup

import com.github.benmanes.caffeine.cache.Caffeine
import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.model.erp.ErpPermission
import org.stuvvion.stuverp.core.model.gl.GlConflictException
import org.stuvvion.stuverp.core.model.gl.GlValidationException
import org.stuvvion.stuverp.core.model.companysetup.CompanySetupRules
import org.stuvvion.stuverp.core.model.companysetup.SetupProposal
import org.stuvvion.stuverp.core.model.companysetup.Taxpayer
import org.stuvvion.stuverp.core.model.org.OrgRules
import org.stuvvion.stuverp.core.port.output.companysetup.RegistryResult
import org.stuvvion.stuverp.core.port.output.companysetup.TaxpayerRegistryPort
import org.stuvvion.stuverp.core.port.output.org.OrgRepositoryPort
import org.stuvvion.stuverp.core.service.erp.ErpAccessService
import java.time.Duration
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

data class RucPreview(val ruc: String, val taxpayer: Taxpayer?, val proposal: SetupProposal?, val alreadyRegistered: Boolean, val message: String?)

/** Consulta el RUC y propone el alta. No crea nada: la empresa y el plan de cuentas se crean cuando la persona confirma. */
@Service
class CompanySetupService(private val access: ErpAccessService, private val registry: TaxpayerRegistryPort, private val orgs: OrgRepositoryPort) {
    private val perTenant = Caffeine.newBuilder().maximumSize(10_000).expireAfterWrite(Duration.ofMinutes(1)).build<UUID, AtomicInteger>()

    suspend fun preview(raw: String): RucPreview {
        val actor = access.require(ErpPermission.ORG_WRITE)
        val id = raw.trim()
        // Cédula de persona natural: su RUC es la cédula más 001.
        val ruc = OrgRules.taxId("EC", if (id.length == 10) id + "001" else id)
        if (perTenant.get(actor.tenantId) { AtomicInteger() }.incrementAndGet() > PER_MINUTE) throw GlConflictException("Demasiadas consultas; espere un minuto")
        val registered = orgs.entities(actor.tenantId).any { it.taxId == ruc }
        return when (val r = registry.find(ruc)) {
            is RegistryResult.Found -> RucPreview(ruc, r.taxpayer, CompanySetupRules.propose(r.taxpayer), registered, null)
            RegistryResult.NotFound -> throw GlValidationException("El RUC no consta en el registro de contribuyentes del SRI")
            RegistryResult.Unavailable -> RucPreview(ruc, null, null, registered, "No se pudo consultar el SRI. Ingrese los datos manualmente.")
        }
    }

    private companion object { const val PER_MINUTE = 20 }
}
