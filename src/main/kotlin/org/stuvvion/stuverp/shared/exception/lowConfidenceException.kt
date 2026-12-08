package org.stuvvion.stuverp.shared.exception

class lowConfidenceException(confidence: Double) :
    AiModelException("The prediction was rejected due to low confidence ($confidence). Manual intervention is required.")
