package org.stuvvion.stuverp.core.service.print

import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.util.*

/**
 * Service to generate Esc/Pos native byte streams for thermal printers.
 * Supports Epson, Star, and generic 80mm/58mm printers.
 */
@Service
class ThermalPrintService {
    private val logger = LoggerFactory.getLogger(ThermalPrintService::class.java)

    private val ESC: Byte = 0x1B
    private val GS: Byte = 0x1D

    /**
     * Generates a "Open Cash Drawer" command.
     */
    fun openCashDrawer(): ByteArray {
        logger.info("[PRINT] Generating Open Cash Drawer command")
        return byteArrayOf(ESC, 0x70, 0x00, 0x19, 0xFA.toByte())
    }

    /**
     * Generates a ticket header with basic formatting.
     */
    fun generateTicketHeader(businessName: String, ruc: String): ByteArray {
        val out = mutableListOf<Byte>()
        
        // Initialize printer
        out.addAll(listOf(ESC, 0x40).map { it.toByte() })
        
        // Center alignment
        out.addAll(listOf(ESC, 0x61, 0x01).map { it.toByte() })
        
        // Large text for name
        out.addAll(listOf(GS, 0x21, 0x11).map { it.toByte() })
        out.addAll(businessName.toByteArray().toList())
        out.add(0x0A.toByte()) // New line
        
        // Normal text for RUC
        out.addAll(listOf(GS, 0x21, 0x00).map { it.toByte() })
        out.addAll("RUC: $ruc".toByteArray().toList())
        out.add(0x0A.toByte())
        
        return out.toByteArray()
    }

    /**
     * Generates a "Paper Cut" command.
     */
    fun cutPaper(): ByteArray {
        return byteArrayOf(GS, 0x56, 0x41, 0x03)
    }
}
