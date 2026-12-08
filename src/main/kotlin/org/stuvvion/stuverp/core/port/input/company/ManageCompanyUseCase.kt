package org.stuvvion.stuverp.core.port.input.company

import org.stuvvion.stuverp.core.model.company.Company
import java.util.UUID

interface ManageCompanyUseCase {
    suspend fun createCompany(company: Company): Company
    suspend fun listCompanies(): List<Company>
    suspend fun getCompany(id: UUID): Company?
}
