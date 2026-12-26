package org.stuvvion.stuverp.core.port.output.companysetup

import org.stuvvion.stuverp.core.model.companysetup.Taxpayer

sealed interface RegistryResult {
    data class Found(val taxpayer: Taxpayer) : RegistryResult
    /** La fuente respondió que el RUC no existe. */
    data object NotFound : RegistryResult
    /** La fuente no respondió o está apagada: se registra a mano. */
    data object Unavailable : RegistryResult
}

interface TaxpayerRegistryPort {
    suspend fun find(ruc: String): RegistryResult
}
