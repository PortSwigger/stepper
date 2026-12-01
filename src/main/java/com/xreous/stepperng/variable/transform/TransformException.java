package com.xreous.stepperng.variable.transform;

/** Raised by a {@link ValueTransform} when its input cannot be transformed. */
public class TransformException extends Exception {
    public TransformException(String message) {
        super(message);
    }
}
