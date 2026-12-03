package io.github.susshruthpothula.pulsevigil.common;

/** The request is well-formed but asks for something that isn't allowed, e.g. a time range that ends before it starts. */
public class BadRequestException extends RuntimeException {

    public BadRequestException(String message) {
        super(message);
    }
}
