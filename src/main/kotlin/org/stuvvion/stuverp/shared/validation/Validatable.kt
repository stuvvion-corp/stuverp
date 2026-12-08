package org.stuvvion.stuverp.shared.validation

import io.konform.validation.ValidationResult

interface Validatable<T> {

    suspend fun validate(): ValidationResult<T>
}