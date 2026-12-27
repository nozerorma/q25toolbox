package com.kgr.q25toolbox.modules

import android.content.Context
import android.media.AudioManager

/**
 * Toggles MediaTek's BesLoudness speaker loudness-enhancement DSP stage.
 *
 * The vendor persist prop `persist.vendor.audiohal.besloudness_state`
 * (referenced by /vendor/etc/audio_param/SoundEnhancement_AudioParam.xml)
 * looked like the control this app should write, but setprop-ing it did
 * nothing audible - confirmed live on device via logcat while watching the
 * stock Settings "Sound Enhancement" toggle: it calls
 * `AudioManager.setParameters("SetBesLoudnessStatus=0/1")`, which the HAL
 * (AudioALSAStreamManager) applies immediately to the mtk_bessound DSP lib -
 * no restart needed - and separately persists into that same XML file via
 * `setBesLoudnessStateToXML()`. A freshly-opened stream (different PID in the
 * log) then reads it straight back out of the XML on its own. So the actual
 * control surface is that AudioManager call, not the persist prop, which
 * this app never needed to touch at all.
 *
 * Its daily schedule is [DailySchedule.BES_LOUDNESS].
 */
object BesLoudnessController {

    private const val KEY_SET = "SetBesLoudnessStatus"
    private const val KEY_GET = "GetBesLoudnessStatus"

    fun isEnabled(context: Context): Boolean {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val raw = am.getParameters(KEY_GET) ?: return false
        return raw.substringAfter('=', raw).trim() == "1"
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        am.setParameters("$KEY_SET=${if (enabled) 1 else 0}")
    }
}
