package com.pollwatch

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Log

/** The alarm: the phone's alarm sound on the alarm volume, looping, and a repeating buzz. */
class Alarm(private val ctx: Context) {
    private var player: MediaPlayer? = null
    private val vibrator = ctx.getSystemService(Vibrator::class.java)
    private val attrs = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ALARM)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()

    val ringing get() = player != null

    fun start(sound: Boolean, vibrate: Boolean) {
        stop()
        if (sound) {
            val uri = RingtoneManager.getActualDefaultRingtoneUri(ctx, RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            try {
                player = MediaPlayer().apply {
                    setAudioAttributes(attrs)
                    setDataSource(ctx, uri)
                    isLooping = true
                    prepare()
                    start()
                }
            } catch (e: Exception) {
                Log.w("PollWatch", "alarm sound failed", e)
                player?.release(); player = null
            }
        }
        if (vibrate) vibrator?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 700, 400), 0), attrs)
    }

    fun stop() {
        player?.let { try { it.stop() } catch (_: Exception) {}; it.release() }
        player = null
        vibrator?.cancel()
    }
}
