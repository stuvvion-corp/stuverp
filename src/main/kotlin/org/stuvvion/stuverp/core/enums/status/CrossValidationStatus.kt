package org.stuvvion.stuverp.core.enums.status

enum class CrossValidationStatus {
    FULL_MATCH,
    PARTIAL_MATCH,
    NO_MATCH,
    SOURCE_MISSING,
    PROCESSING_ERROR,
    INCOMPATIBLE_SOURCES,
    NO_DATA_FOUND,
    PASSED,
    REVIEW_REQUIRED,
}