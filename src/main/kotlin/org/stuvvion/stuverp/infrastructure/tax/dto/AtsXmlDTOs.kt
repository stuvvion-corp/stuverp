package org.stuvvion.stuverp.infrastructure.tax.dto

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.dataformat.xml.annotation.JacksonXmlElementWrapper
import com.fasterxml.jackson.dataformat.xml.annotation.JacksonXmlProperty
import com.fasterxml.jackson.dataformat.xml.annotation.JacksonXmlRootElement
import java.math.BigDecimal

/** 
 * ATS XML Structure (Simplified version of SRI SRI-XSD-ATS-V1.2.2)
 */
@JacksonXmlRootElement(localName = "iva")
data class SriAtsXml(
    @JacksonXmlProperty(localName = "TipoIDInformante") val tipoIdInformante: String = "R",
    @JacksonXmlProperty(localName = "IdInformante") val idInformante: String,
    @JacksonXmlProperty(localName = "razonSocial") val razonSocial: String,
    @JacksonXmlProperty(localName = "Anio") val anio: String,
    @JacksonXmlProperty(localName = "Mes") val mes: String,
    
    @JacksonXmlElementWrapper(localName = "compras")
    @JacksonXmlProperty(localName = "detalleCompras")
    val compras: List<SriAtsCompra> = emptyList(),
    
    @JacksonXmlElementWrapper(localName = "ventas")
    @JacksonXmlProperty(localName = "detalleVentas")
    val ventas: List<SriAtsVenta> = emptyList()
)

@JsonIgnoreProperties(ignoreUnknown = true)
data class SriAtsCompra(
    @JacksonXmlProperty(localName = "codPrivRetencion") val codPrivRetencion: String?,
    @JacksonXmlProperty(localName = "codSustento") val codSustento: String,
    @JacksonXmlProperty(localName = "tpIdProv") val tpIdProv: String,
    @JacksonXmlProperty(localName = "idProv") val idProv: String,
    @JacksonXmlProperty(localName = "tipoComprobante") val tipoComprobante: String,
    @JacksonXmlProperty(localName = "fechaRegistro") val fechaRegistro: String,
    @JacksonXmlProperty(localName = "establecimiento") val establecimiento: String,
    @JacksonXmlProperty(localName = "puntoEmision") val puntoEmision: String,
    @JacksonXmlProperty(localName = "secuencial") val secuencial: String,
    @JacksonXmlProperty(localName = "numeroAutorizacion") val numeroAutorizacion: String,
    @JacksonXmlProperty(localName = "baseNoGraIva") val baseNoGraIva: BigDecimal = BigDecimal.ZERO,
    @JacksonXmlProperty(localName = "baseImponible") val baseImponible: BigDecimal,
    @JacksonXmlProperty(localName = "montoIce") val montoIce: BigDecimal = BigDecimal.ZERO,
    @JacksonXmlProperty(localName = "montoIva") val montoIva: BigDecimal
)

@JsonIgnoreProperties(ignoreUnknown = true)
data class SriAtsVenta(
    @JacksonXmlProperty(localName = "tpIdCliente") val tpIdCliente: String,
    @JacksonXmlProperty(localName = "idCliente") val idCliente: String,
    @JacksonXmlProperty(localName = "tipoComprobante") val tipoComprobante: String,
    @JacksonXmlProperty(localName = "numeroComprobantes") val numeroComprobantes: Int,
    @JacksonXmlProperty(localName = "baseImponible") val baseImponible: BigDecimal,
    @JacksonXmlProperty(localName = "montoIva") val montoIva: BigDecimal,
    @JacksonXmlProperty(localName = "montoIce") val montoIce: BigDecimal = BigDecimal.ZERO
)
