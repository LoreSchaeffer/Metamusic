package it.lycoris.metamusic.deezer.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * Represents a track entity returned by the Deezer Search, Track Lookup, or ISRC Lookup APIs.
 *
 * @param id             The unique Deezer track identifier.
 * @param readable       Whether the track is playable/readable on Deezer.
 * @param title          The full track title.
 * @param titleShort     Short version of the track title without version suffixes.
 * @param titleVersion   Optional version suffix (e.g., {@code "(Radio Edit)"}).
 * @param isrc           International Standard Recording Code (present on direct track/ISRC lookups).
 * @param link           URL to the track on Deezer.
 * @param duration       Track duration in <strong>seconds</strong>.
 * @param trackPosition  1-based track number within the album/disc (present on direct lookups).
 * @param diskNumber     1-based disc number (present on direct lookups).
 * @param rank           Deezer popularity rank score (higher means more popular).
 * @param releaseDate    Release date in {@code YYYY-MM-DD} format (present on direct lookups).
 * @param explicitLyrics Whether the track contains explicit lyrics.
 * @param preview        URL to a 30-second MP3 audio preview.
 * @param bpm            Beats per minute, if available.
 * @param gain           ReplayGain loudness value in dB, if available.
 * @param artist         The primary {@link DeezerArtist}.
 * @param contributors   Unmodifiable list of contributing {@link DeezerArtist}s (present on direct lookups).
 * @param album          The {@link DeezerAlbum} containing this track.
 * @param error          Optional Deezer error payload if a direct lookup failed within HTTP 200.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record DeezerTrack(
        Long id,
        Boolean readable,
        String title,
        @JsonProperty("title_short")
        String titleShort,
        @JsonProperty("title_version")
        String titleVersion,
        String isrc,
        String link,
        Integer duration,
        @JsonProperty("track_position")
        Integer trackPosition,
        @JsonProperty("disk_number")
        Integer diskNumber,
        Integer rank,
        @JsonProperty("release_date")
        String releaseDate,
        @JsonProperty("explicit_lyrics")
        Boolean explicitLyrics,
        String preview,
        Double bpm,
        Double gain,
        DeezerArtist artist,
        List<DeezerArtist> contributors,
        DeezerAlbum album,
        DeezerError error
) {
    /**
     * Compact constructor ensuring {@code contributors} is never {@code null} and is unmodifiable.
     */
    public DeezerTrack {
        contributors = contributors == null ? List.of() : List.copyOf(contributors);
    }
}
