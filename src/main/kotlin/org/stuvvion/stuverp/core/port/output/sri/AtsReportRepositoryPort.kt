package org.stuvvion.stuverp.core.port.output.sri

import org.stuvvion.stuverp.core.model.sri.AtsReport

interface AtsReportRepositoryPort {
    suspend fun save(report: AtsReport): AtsReport
    suspend fun findByPeriod(period: String): AtsReport?
}