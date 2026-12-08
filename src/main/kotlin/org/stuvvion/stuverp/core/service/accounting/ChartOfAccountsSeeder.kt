package org.stuvvion.stuverp.core.service.accounting

import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.enums.type.AccountType
import org.stuvvion.stuverp.core.model.accounting.Account
import java.util.*

/**
 * Service to seed a standard IFRS Chart of Accounts for a new Tenant.
 * Essential for Ecuador-compliant ERPs.
 */
@Service
class ChartOfAccountsSeeder {
    private val logger = LoggerFactory.getLogger(ChartOfAccountsSeeder::class.java)

    fun seedDefaultAccounts(tenantId: UUID): List<Account> {
        logger.info("[ACCOUNTING] Seeding default IFRS Chart of Accounts for Tenant $tenantId")
        
        val accounts = mutableListOf<Account>()
        
        // 1. ACTIVO (1)
        val activo = Account(tenantId = tenantId, code = "1", name = "ACTIVO", type = AccountType.ASSET, level = 1, isDeletable = false)
        accounts.add(activo)
        
        // 1.01 ACTIVO CORRIENTE
        val activoCorriente = Account(tenantId = tenantId, code = "1.01", name = "ACTIVO CORRIENTE", type = AccountType.ASSET, level = 2, parentId = activo.id)
        accounts.add(activoCorriente)
        
        // 1.01.01 CAJA Y BANCOS
        val cajaYBancos = Account(tenantId = tenantId, code = "1.01.01", name = "CAJA Y BANCOS", type = AccountType.ASSET, level = 3, parentId = activoCorriente.id)
        accounts.add(cajaYBancos)

        // 2. PASIVO (2)
        val pasivo = Account(tenantId = tenantId, code = "2", name = "PASIVO", type = AccountType.LIABILITY, level = 1, isDeletable = false)
        accounts.add(pasivo)

        // 3. PATRIMONIO (3)
        val patrimonio = Account(tenantId = tenantId, code = "3", name = "PATRIMONIO", type = AccountType.EQUITY, level = 1, isDeletable = false)
        accounts.add(patrimonio)

        // 4. INGRESOS (4)
        val ingresos = Account(tenantId = tenantId, code = "4", name = "INGRESOS", type = AccountType.REVENUE, level = 1, isDeletable = false)
        accounts.add(ingresos)

        // 5. GASTOS (5)
        val gastos = Account(tenantId = tenantId, code = "5", name = "GASTOS", type = AccountType.EXPENSE, level = 1, isDeletable = false)
        accounts.add(gastos)
        
        // TODO: Persist using R2DBCAccountRepository
        return accounts
    }
}
