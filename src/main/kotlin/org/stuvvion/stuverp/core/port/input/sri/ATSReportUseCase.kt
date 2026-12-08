package org.stuvvion.stuverp.core.port.input.sri

import org.stuvvion.stuverp.core.model.sri.*
import java.util.UUID

interface ATSReportUseCase {
    suspend fun generateAts(period: String): AtsReport
    suspend fun getAts(period: String): AtsReport?
}