package org.stuvvion.stuverp.shared.exception

sealed class BusinessException(message: String) : RuntimeException(message)