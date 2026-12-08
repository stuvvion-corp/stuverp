package org.stuvvion.stuverp.core.service.tax

import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.stuvvion.stuverp.infrastructure.tax.dto.SriAtsCompra
import org.stuvvion.stuverp.infrastructure.tax.dto.SriAtsVenta
import org.stuvvion.stuverp.infrastructure.tax.dto.SriAtsXml
import java.math.BigDecimal
import java.util.*

@Service
class AtsGeneratorService {
    private val logger = LoggerFactory.getLogger(AtsGeneratorService::class.java)

    fun generateAts(
        tenantId: UUID, 
        tenantRuc: String, 
        tenantName: String, 
        anio: Int, 
        mes: Int
    ): SriAtsXml {
        logger.info("[ATS] Generating Anexo Transaccional for $tenantRuc - $mes/$anio")

        val sales = listOf(
            SriAtsVenta(
                tpIdCliente = "04",
                idCliente = "1799999999001",
                tipoComprobante = "01",
                numeroComprobantes = 5,
                baseImponible = BigDecimal("5000.00"),
                montoIva = BigDecimal("600.00")
            )
        )

        val purchases = listOf(
            SriAtsCompra(
                codPrivRetencion = "312",
                codSustento = "01",
                tpIdProv = "04",
                idProv = "1712345678001",
                tipoComprobante = "01",
                fechaRegistro = "01/10/2023",
                establecimiento = "001",
                puntoEmision = "001",
                secuencial = "000000123",
                numeroAutorizacion = "0110202301171234567800110010010000001231234567812",
                baseImponible = BigDecimal("100.00"),
                montoIva = BigDecimal("12.00")
            )
        )

        validateIntegrity(sales, purchases)

        return SriAtsXml(
            idInformante = tenantRuc,
            razonSocial = tenantName,
            anio = anio.toString(),
            mes = String.format("%02d", mes),
            ventas = sales,
            compras = purchases
        )
    }

    private fun validateIntegrity(sales: List<SriAtsVenta>, purchases: List<SriAtsCompra>) {
        purchases.forEach { compra ->
            if (compra.codPrivRetencion == null) {
                logger.warn("[ATS-VALIDATION] Purchase from ${compra.idProv} is missing Withholding Code (Retención)!")
            }
        }
    }
}
