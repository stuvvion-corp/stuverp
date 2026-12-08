package org.stuvvion.stuverp.core.service

import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.model.company.Company
import org.stuvvion.stuverp.core.port.input.company.ManageCompanyUseCase
import org.stuvvion.stuverp.infrastructure.persistence.entity.company.CompanyEntity
import org.stuvvion.stuverp.infrastructure.persistence.repository.company.R2DBCCompanyWriteRepository
import org.stuvvion.stuverp.infrastructure.persistence.repository.company.R2DBCCompanyReadRepository
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.flow.map
import java.util.UUID

@Service
class CompanyService(
    private val writeRepository: R2DBCCompanyWriteRepository,
    private val readRepository: R2DBCCompanyReadRepository
) : ManageCompanyUseCase {

    private fun toDomain(entity: CompanyEntity): Company = Company(
        id = entity.id,
        legalName = entity.legalName,
        taxId = entity.taxId,
        address = entity.address,
        isActive = entity.isActive
    )

    private fun fromDomain(company: Company): CompanyEntity = CompanyEntity(
        id = company.id,
        legalName = company.legalName,
        taxId = company.taxId,
        address = company.address,
        isActive = company.isActive
    )

    override suspend fun createCompany(company: Company): Company {
        val saved = writeRepository.save(fromDomain(company))
        return toDomain(saved)
    }

    override suspend fun listCompanies(): List<Company> {
        return readRepository.findAll().map { toDomain(it) }.toList()
    }

    override suspend fun getCompany(id: UUID): Company? {
        return readRepository.findById(id)?.let { toDomain(it) }
    }
}