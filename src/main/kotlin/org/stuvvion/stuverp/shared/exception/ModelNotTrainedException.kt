package org.stuvvion.stuverp.shared.exception

class ModelNotTrainedException(model: String) :
    AiModelException("The IA model '$model' has not completed its training and cannot make predictions.")