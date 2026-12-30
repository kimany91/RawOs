package com.rawos.launcher

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack

/** Two square wave notes, synthesized. Silent when the phone is on silent or vibrate. */
class Chime {
    private var track: AudioTrack? = null

    fun play() {
        val t = track ?: build().also { track = it } ?: return
        runCatching { t.stop(); t.reloadStaticData(); t.play() }
    }

    fun release() { track?.release(); track = null }

    private fun build(): AudioTrack? = runCatching {
        val rate = 22050
        val pcm = ShortArray(rate * 45 / 100) { i ->
            val s = i / rate.toFloat()
            val second = s >= 0.07f
            val hz = if (second) 1976f else 988f
            val env = if (second) Math.exp(-(s - 0.07) * 9).toFloat() else 0.8f
            val wave = if ((s * hz) % 1f < 0.5f) 1f else -1f
            (wave * env * 0.14f * Short.MAX_VALUE).toInt().toShort()
        }
        AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build(),
            )
            .setAudioFormat(
                AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build(),
            )
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(pcm.size * 2)
            .build().apply { write(pcm, 0, pcm.size) }
    }.getOrNull()
}
