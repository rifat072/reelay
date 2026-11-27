package app.reelay.player

import android.content.Context
import android.os.Build
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.extractor.DefaultExtractorsFactory
import app.reelay.domain.model.MediaInfo
import app.reelay.domain.model.StreamType
import app.reelay.domain.util.MediaUris
import java.net.UnknownHostException

internal object PlayerFactory {

    fun create(context: Context, headersProvider: () -> Map<String, String>): ExoPlayer {
        val userAgent = "Reelay/1.0 (Linux; Android ${Build.VERSION.RELEASE}) Media3"
        val httpFactory = DefaultHttpDataSource.Factory()
            .setUserAgent(userAgent)
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15_000)
            .setReadTimeoutMs(20_000)

        // Adds per-media headers (Referer, custom User-Agent, ...) to every request of the current item.
        val withHeaders = ResolvingDataSource.Factory(httpFactory) { dataSpec ->
            val headers = headersProvider()
            if (headers.isEmpty()) dataSpec else dataSpec.withAdditionalHeaders(headers)
        }
        val dataSourceFactory = DefaultDataSource.Factory(context, withHeaders)

        val extractors = DefaultExtractorsFactory().setConstantBitrateSeekingEnabled(true)
        val mediaSourceFactory = DefaultMediaSourceFactory(dataSourceFactory, extractors)
            .setLoadErrorHandlingPolicy(NetworkTolerantErrorPolicy())

        val renderers = DefaultRenderersFactory(context)
            .setEnableDecoderFallback(true)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)

        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()

        return ExoPlayer.Builder(context, renderers)
            .setMediaSourceFactory(mediaSourceFactory)
            .setAudioAttributes(audioAttributes, /* handleAudioFocus = */ true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(10_000)
            .build()
    }

    fun mediaItem(media: MediaInfo, typeOverride: StreamType? = null): MediaItem {
        val type = typeOverride ?: media.streamType.let { if (it == StreamType.AUTO) MediaUris.inferStreamType(media.uri) else it }
        val mime = when (type) {
            StreamType.HLS -> MimeTypes.APPLICATION_M3U8
            StreamType.DASH -> MimeTypes.APPLICATION_MPD
            StreamType.RTSP -> MimeTypes.APPLICATION_RTSP
            StreamType.PROGRESSIVE, StreamType.AUTO -> null
        }
        return MediaItem.Builder()
            .setUri(media.uri)
            .setMediaId(media.id)
            .setMimeType(mime)
            .setMediaMetadata(MediaMetadata.Builder().setTitle(media.title).build())
            .build()
    }

    /**
     * Retries transient network failures for ~30s with backoff so short Wi-Fi drops do not end playback,
     * while failing fast on errors that retrying cannot fix (HTTP 4xx, unknown hosts, parse errors).
     */
    private class NetworkTolerantErrorPolicy : DefaultLoadErrorHandlingPolicy(8) {
        override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
            val error = loadErrorInfo.exception
            if (error is HttpDataSource.InvalidResponseCodeException && error.responseCode in 400..499) return C.TIME_UNSET
            if (error.hasCause<UnknownHostException>() && loadErrorInfo.errorCount > 2) return C.TIME_UNSET
            return super.getRetryDelayMsFor(loadErrorInfo)
        }

        private inline fun <reified T : Throwable> Throwable.hasCause(): Boolean {
            var t: Throwable? = this
            while (t != null) {
                if (t is T) return true
                t = t.cause
            }
            return false
        }
    }
}
