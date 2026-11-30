package io.github.susshruthpothula.pulsevigil.common;

/** The request can't be done in the current state, e.g. acknowledging an incident that's already resolved. */
public class ConflictException extends RuntimeException {

    public ConflictException(String message) {
        super(message);
    }
}
