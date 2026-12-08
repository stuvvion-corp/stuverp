package org.stuvvion.stuverp.shared.exception

class InvalidCurrencyException(currency: String) :
    RuntimeException("The currency '$currency' is not supported. Please provide a valid currency code.")