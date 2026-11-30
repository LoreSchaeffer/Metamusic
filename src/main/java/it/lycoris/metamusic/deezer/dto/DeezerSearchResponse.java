package it.lycoris.metamusic.deezer.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

/**
 * Represents the top-level JSON response returned by the Deezer Track Search API.
 *
 * @param data  An unmodifiable list of {@link DeezerTrack} results (never {@code null}).
 * @param total Total number of matching tracks reported by Deezer.
 * @param next  Optional URL to the next page of results.
 * @param prev  Optional URL to the previous page of results.
 * @param error Optional {@link DeezerError} if Deezer returned an API error inside HTTP 200.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record DeezerSearchResponse(
        List<DeezerTrack> data,
        Integer total,
        String next,
        String prev,
        DeezerError error
) {
    /**
     * Compact constructor ensuring {@code data} is never {@code null} and is unmodifiable.
     */
    public DeezerSearchResponse {
        data = data == null ? List.of() : List.copyOf(data);
    }
}
