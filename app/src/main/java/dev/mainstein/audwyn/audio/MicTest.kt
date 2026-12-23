package dev.mainstein.audwyn.audio

import dev.mainstein.audwyn.S
import dev.mainstein.audwyn.R
import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import kotlin.math.abs
import kotlin.math.log10

/**
 * Records a few seconds through the headset's microphone (the Bluetooth call link) and plays them back on the
 * headset, so the user hears what callers hear. The recording stays in memory and is dropped afterwards.
 */
class MicTest(context: Context) {
    sealed interface Step {
        data object Idle : Step
        data object Connecting : Step
        /** [level] 0..1, [left] seconds still to record. */
        data class Recording(val level: Float, val left: Int) : Step
        data object Playing : Step
        data class Done(val peakDb: Int) : Step
        data class Failed(val why: String) : Step
    }

    private val am = context.getSystemService(AudioManager::class.java)
    private val _step = MutableStateFlow<Step>(Step.Idle)
    val step: StateFlow<Step> = _step.asStateFlow()

    /** Runs one test. Cancelling the calling coroutine stops it and gives the audio route back. */
    @SuppressLint("MissingPermission")
    suspend fun run() = withContext(Dispatchers.IO) {
        var routed = false
        try {
            // Somebody is on the phone: the test would take the call off the headset.
            if (am.mode != AudioManager.MODE_NORMAL) { _step.value = Step.Failed(S(R.string.the_microphone_is_busy)); return@withContext }
            _step.value = Step.Connecting
            // Set first: cancelling while the route opens must still give it back.
            routed = true
            if (!route()) { _step.value = Step.Failed(S(R.string.no_headset_microphone_available_connect_the)); return@withContext }
            val pcm = record() ?: return@withContext
            last = pcm
            _step.value = Step.Playing
            play(pcm)
            var peak = 0
            for (v in pcm) peak = maxOf(peak, abs(v.toInt()))
            _step.value = Step.Done(if (peak == 0) -96 else (20 * log10(peak / 32768.0)).toInt())
        } catch (e: SecurityException) {
            _step.value = Step.Failed(S(R.string.microphone_permission_is_needed))
        } catch (e: kotlinx.coroutines.CancellationException) {
            _step.value = Step.Idle
            throw e
        } catch (e: Exception) {
            if (coroutineContext.isActive) _step.value = Step.Failed(S(R.string.the_test_stopped, e.message ?: S(R.string.audio_error)))
            else _step.value = Step.Idle
        } finally {
            if (routed) unroute()
        }
    }

    fun reset() { _step.value = Step.Idle }

    /** The last recording, kept in memory only while this test object lives (the screen stays open). */
    @Volatile private var last: ShortArray? = null
    val canReplay get() = last != null

    /** Plays the last recording again. */
    suspend fun replay() = withContext(Dispatchers.IO) {
        val pcm = last ?: return@withContext
        val before = _step.value
        // The call route is closed by now: play as media so it reaches the headset, not the earpiece.
        try { _step.value = Step.Playing; play(pcm, AudioAttributes.USAGE_MEDIA); _step.value = before }
        catch (e: kotlinx.coroutines.CancellationException) { _step.value = before; throw e }
        catch (e: Exception) { _step.value = Step.Failed(S(R.string.playback_failed, e.message ?: S(R.string.audio_error))) }
    }

    /** Forgets the recording. */
    fun clear() { last = null }

    /** Sends call audio to the Bluetooth headset and waits until the link is up. The caller always calls [unroute]. */
    private suspend fun route(): Boolean {
        am.mode = AudioManager.MODE_IN_COMMUNICATION
        if (Build.VERSION.SDK_INT >= 31) {
            val sco = am.availableCommunicationDevices.firstOrNull {
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
            } ?: return false
            if (!am.setCommunicationDevice(sco)) return false
            // Some headsets take a few seconds to open the call link: wait for it rather than record silence.
            var waited = 0
            while (am.communicationDevice?.id != sco.id && waited < 4000) { delay(100); waited += 100 }
            // Never opened: recording now would use the phone's own microphone.
            if (am.communicationDevice?.id != sco.id) return false
            delay(400)
            return true
        }
        @Suppress("DEPRECATION")
        run {
            if (!am.isBluetoothScoAvailableOffCall) return false
            am.startBluetoothSco()
            am.isBluetoothScoOn = true
        }
        delay(1500)
        return true
    }

    private fun unroute() {
        runCatching {
            if (Build.VERSION.SDK_INT >= 31) am.clearCommunicationDevice()
            else @Suppress("DEPRECATION") run { am.isBluetoothScoOn = false; am.stopBluetoothSco() }
        }
        runCatching { am.mode = AudioManager.MODE_NORMAL }
    }

    @SuppressLint("MissingPermission")
    private suspend fun record(): ShortArray? {
        val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (min <= 0) { _step.value = Step.Failed(S(R.string.this_phone_can_t_record_at, RATE / 1000)); return null }
        val rec = AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, min * 2)
        try {
            if (rec.state != AudioRecord.STATE_INITIALIZED) { _step.value = Step.Failed(S(R.string.the_microphone_is_busy)); return null }
            val out = ShortArray(RATE * SECONDS)
            val chunk = ShortArray(RATE / 20)
            rec.startRecording()
            var n = 0
            while (n < out.size) {
                coroutineContext.ensureActiveCompat()
                val r = rec.read(chunk, 0, minOf(chunk.size, out.size - n))
                if (r <= 0) break
                chunk.copyInto(out, n, 0, r)
                var peak = 0
                for (i in 0 until r) peak = maxOf(peak, abs(chunk[i].toInt()))
                n += r
                _step.value = Step.Recording((peak / 32768f).coerceIn(0f, 1f), SECONDS - n / RATE)
            }
            return out.copyOf(n)
        } finally {
            runCatching { rec.stop() }
            rec.release()
        }
    }

    private suspend fun play(pcm: ShortArray, usage: Int = AudioAttributes.USAGE_VOICE_COMMUNICATION) {
        if (pcm.isEmpty()) return
        val track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(usage).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(pcm.size * 2)
            .build()
        try {
            track.write(pcm, 0, pcm.size)
            track.play()
            delay(pcm.size * 1000L / RATE + 200)
        } finally {
            runCatching { track.stop() }
            track.release()
        }
    }

    private fun kotlin.coroutines.CoroutineContext.ensureActiveCompat() {
        if (!isActive) throw kotlinx.coroutines.CancellationException()
    }

    private companion object {
        const val RATE = 16000
        const val SECONDS = 5
    }
}
