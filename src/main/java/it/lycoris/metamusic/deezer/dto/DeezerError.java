package it.lycoris.metamusic.deezer.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * Represents an application-level error payload returned by the Deezer API
 * (which Deezer often delivers inside an HTTP 200 JSON response).
 *
 * @param type    The error type (e.g., {@code "DataException"}, {@code "Exception"}).
 * @param message Human-readable error message from Deezer.
 * @param code    Deezer numeric error code (e.g., {@code 4} for quota limit exceeded, {@code 800} for no data).
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record DeezerError(
        String type,
        String message,
        Integer code
) {
}
