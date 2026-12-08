package org.stuvvion.stuverp.shared.exception

import java.util.UUID

class InvoiceNotFoundException(id: UUID) :
    BusinessException("The invoice with ID $id does not exist.")