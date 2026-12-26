package io.github.touhougo.chogumi.feature.messages.dollars

import android.Manifest
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.media.MediaDataSource
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import java.io.ByteArrayOutputStream
import java.io.File
import io.github.touhougo.chogumi.core.data.util.outcomeOf
import io.github.touhougo.chogumi.core.foundation.Outcome
import io.github.touhougo.chogumi.core.res.R
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun rememberRoomMedia(event: (ChatEvent) -> Unit): RoomMedia {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val media = remember(context) { RoomMedia(context) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) scope.launch { media.record() } else media.error = R.string.dollars_mic_denied
    }
    val images = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch { media.select(uri) }
    }
    media.choosePhoto = { images.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
    media.startVoice = { permission.launch(Manifest.permission.RECORD_AUDIO) }
    LaunchedEffect(media.error) {
        media.error?.let { resource ->
            event(ChatEvent.MediaFailure(resource))
            media.error = null
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { scope.launch(start = CoroutineStart.UNDISPATCHED) { media.stop() } }
    DisposableEffect(media) { onDispose { media.clear() } }
    return media
}

internal class RoomMedia(private val context: Context) {
    var bytes by mutableStateOf<ByteArray?>(null)
        private set
    var audio by mutableStateOf(false)
        private set
    var recording by mutableStateOf(false)
        private set
    var error by mutableStateOf<Int?>(null)
    lateinit var choosePhoto: () -> Unit
    lateinit var startVoice: () -> Unit
    private var photo by mutableStateOf<Bitmap?>(null)
    private var recorder: MediaRecorder? = null
    private var player: MediaPlayer? = null
    private var playing by mutableStateOf<String?>(null)
    private var playback: Job? = null
    private var file: File? = null
    private var elapsed by mutableIntStateOf(0)

    suspend fun select(uri: Uri) {
        val result = outcomeOf {
            val pair = withContext(Dispatchers.IO) {
                val resolver = context.contentResolver
                val bitmap = if (Build.VERSION.SDK_INT >= 28) {
                    ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
                        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                        val length = maxOf(info.size.width, info.size.height)
                        if (length > 2048) decoder.setTargetSampleSize((length + 2047) / 2048)
                    }
                } else {
                    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
                    options.inJustDecodeBounds = false
                    options.inSampleSize = 1
                    while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize > 2048) options.inSampleSize *= 2
                    requireNotNull(resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) })
                }
                val output = ByteArrayOutputStream()
                check(bitmap.compress(Bitmap.CompressFormat.JPEG, 88, output))
                bitmap to output.toByteArray()
            }
            attachPhoto(pair.first, pair.second)
        }
        if (result is Outcome.Failed) error = R.string.dollars_image_failed
    }

    fun attachPhoto(bitmap: Bitmap, data: ByteArray) {
        clear()
        photo = bitmap
        bytes = data
    }

    @Suppress("DEPRECATION")
    suspend fun record() {
        clear()
        val result = outcomeOf {
            val tmp = File.createTempFile("voice-", ".m4a", context.cacheDir)
            file = tmp
            val mic = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(context) else MediaRecorder()
            recorder = mic
            mic.setAudioSource(MediaRecorder.AudioSource.MIC)
            mic.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            mic.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            mic.setAudioSamplingRate(44100)
            mic.setOutputFile(tmp.absolutePath)
            mic.prepare()
            mic.start()
            elapsed = 0
            audio = true
            recording = true
        }
        if (result is Outcome.Failed) {
            clear()
            error = R.string.dollars_record_failed
        }
    }

    suspend fun stop() {
        stopPlayback()
        val mic = recorder ?: return
        recorder = null
        recording = false
        val result = outcomeOf {
            try {
                mic.stop()
                bytes = requireNotNull(file).readBytes()
            } finally {
                mic.release()
            }
        }
        if (result is Outcome.Failed) {
            clear()
            error = R.string.dollars_voice_short
        }
    }

    fun clear() {
        recorder?.release()
        recorder = null
        stopPlayback()
        file?.delete()
        file = null
        audio = false
        recording = false
        photo = null
        bytes = null
    }

    @Composable
    fun Preview() {
        val scope = rememberCoroutineScope()
        LaunchedEffect(recording) {
            while (recording) {
                delay(1_000)
                elapsed++
                if (elapsed >= 60) stop()
            }
        }
        if (bytes == null && !recording) return
        if (bytes != null) {
            Text(
                stringResource(R.string.dollars_upload_notice),
                modifier = Modifier.padding(horizontal = 16.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            photo?.let { Image(it.asImageBitmap(), stringResource(R.string.dollars_photo), Modifier.size(64.dp)) }
            if (recording) TextButton(onClick = { scope.launch { stop() } }) { Text(stringResource(R.string.dollars_stop_recording, elapsed)) }
            else if (audio) TextButton(onClick = {
                scope.launch {
                    val result = outcomeOf {
                        stopPlayback()
                        player = file?.let { MediaPlayer.create(context, Uri.fromFile(it)) }
                        requireNotNull(player).start()
                    }
                    if (result is Outcome.Failed) error = R.string.dollars_preview_failed
                }
            }) { Text(stringResource(R.string.dollars_preview, elapsed)) }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = ::clear) { Text(stringResource(R.string.dollars_remove_attachment)) }
        }
    }

    private fun stopPlayback() {
        playback?.cancel()
        playback = null
        player?.release()
        player = null
        playing = null
    }

    @Composable
    fun Voice(url: String, load: suspend (String) -> ByteArray?) {
        val scope = rememberCoroutineScope()
        val browser = LocalUriHandler.current
        var fallback by remember(url) { mutableStateOf(false) }
        var loading by remember(url) { mutableStateOf(false) }
        DisposableEffect(url) {
            onDispose { if (playing == url) stopPlayback() }
        }
        TextButton(enabled = !recording, onClick = {
            val pause = playing == url
            stopPlayback()
            if (!pause) {
                if (fallback) {
                    scope.launch {
                        if (outcomeOf { browser.openUri(url) } is Outcome.Failed) error = R.string.dollars_voice_link_failed
                    }
                } else {
                    playing = url
                    loading = true
                    playback = scope.launch {
                        val result = outcomeOf {
                            val source = VoiceSource(requireNotNull(load(url)))
                            val audio = MediaPlayer()
                            player = audio
                            audio.setDataSource(source)
                            audio.setOnPreparedListener { if (player == it) { loading = false; it.start() } }
                            audio.setOnCompletionListener { if (player == it) stopPlayback() }
                            audio.setOnErrorListener { failed, _, _ ->
                                if (player == failed) { fallback = true; stopPlayback() }
                                true
                            }
                            audio.prepareAsync()
                        }
                        if (result is Outcome.Failed && playing == url) {
                            fallback = true
                            stopPlayback()
                        }
                    }
                }
            }
        }) {
            Text(when {
                fallback -> stringResource(R.string.dollars_open_audio)
                playing != url -> stringResource(R.string.dollars_play)
                loading -> stringResource(R.string.dollars_cancel_load)
                else -> stringResource(R.string.dollars_stop)
            })
        }
    }
}

private class VoiceSource(private val content: ByteArray) : MediaDataSource() {
    override fun getSize() = content.size.toLong()
    override fun close() = Unit
    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (position < 0 || position >= content.size) return -1
        val start = position.toInt()
        val length = minOf(size, content.size - start)
        content.copyInto(buffer, offset, start, start + length)
        return length
    }
}
