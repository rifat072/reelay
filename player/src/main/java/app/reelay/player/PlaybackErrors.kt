package app.reelay.player

import androidx.media3.common.PlaybackException
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlaybackException

/** Maps player errors to messages that make sense to someone sitting on a couch. */
internal object PlaybackErrors {

    fun isRecoverableNetworkError(e: PlaybackException) = e.errorCode in setOf(
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
        PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
    )

    fun describe(e: PlaybackException): String {
        val codec = (e as? ExoPlaybackException)
            ?.takeIf { it.type == ExoPlaybackException.TYPE_RENDERER }
            ?.rendererFormat
            ?.let(TrackMapper::codecName)
        val codecSuffix = codec?.let { " ($it)" } ?: ""
        return when (e.errorCode) {
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ->
                "Couldn't connect to the server. Check the link and the TV's network connection."
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ->
                "The connection timed out. The server may be slow or unreachable."
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> {
                when (val code = findCause<HttpDataSource.InvalidResponseCodeException>(e)?.responseCode) {
                    401, 403 -> "Access denied (HTTP $code). The link may have expired or need extra headers."
                    404, 410 -> "Not found (HTTP $code). The link may be broken or expired."
                    null -> "The server returned an error."
                    else -> "The server returned an error (HTTP $code)."
                }
            }
            PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE ->
                "The link doesn't point to a playable media file."
            PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND ->
                "The file could not be found. It may have been moved or deleted."
            PlaybackException.ERROR_CODE_IO_NO_PERMISSION ->
                "Permission denied while reading the file."
            PlaybackException.ERROR_CODE_IO_CLEARTEXT_NOT_PERMITTED ->
                "Insecure HTTP connections are blocked on this device."
            PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE ->
                "The file ended unexpectedly. It may be incomplete or corrupted."
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED ->
                "This format isn't supported. If it's a live stream, try choosing HLS or DASH as the format."
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED ->
                "The media file appears to be corrupted or incomplete."
            PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED ->
                "The streaming playlist is invalid or corrupted."
            PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED ->
                "This streaming playlist format isn't supported."
            PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
            PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED ->
                "This TV couldn't start a decoder for this media$codecSuffix."
            PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED ->
                "This TV can't decode this format$codecSuffix."
            PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES ->
                "This video is too demanding for this TV$codecSuffix (resolution, bitrate or profile)."
            PlaybackException.ERROR_CODE_DECODING_FAILED ->
                "Decoding failed$codecSuffix. The file may be corrupted."
            PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED,
            PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED ->
                "Audio output failed. Try selecting another audio track."
            PlaybackException.ERROR_CODE_TIMEOUT -> "Playback timed out."
            in 6000..6999 -> "This content is DRM protected and can't be played."
            else -> "Playback failed (${e.errorCodeName})."
        }
    }

    private inline fun <reified T : Throwable> findCause(e: Throwable): T? {
        var t: Throwable? = e
        while (t != null) {
            if (t is T) return t
            t = t.cause
        }
        return null
    }
}
