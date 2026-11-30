package it.lycoris.metamusic.common.exceptions;

/**
 * Exception thrown when an API response body cannot be deserialized into the expected domain type.
 */
public class MusicApiDeserializationException extends MusicApiException {

    /**
     * Constructs a new {@code MusicApiDeserializationException} with the specified detail message and cause.
     *
     * @param message The detail message.
     * @param cause   The underlying deserialization error.
     */
    public MusicApiDeserializationException(String message, Throwable cause) {
        super(message, cause);
    }
}
