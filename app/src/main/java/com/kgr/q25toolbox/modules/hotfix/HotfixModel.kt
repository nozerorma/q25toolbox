package com.kgr.q25toolbox.modules.hotfix

import androidx.annotation.StringRes

enum class HotfixId {
    BT_AUDIO,
    CAMERA_50MP,
    KEYMINT_TEE,
    VECTOR_DEX2OAT,
    CAMERA_NR_ISO400,
    TOUCH_CALIBRATION,
    PROXIMITY_FIX,
    POWER_PROFILE
}

/** The patches are gzip files, but not named .gz: the Android packager unpacks those and drops the extension. */
enum class CameraTuningProfile(val key: String, val assetPath: String) {
    A15_PURE("a15_pure", "hotfixes/camera_a15_tuning/a15_pure.patchz"),
    A15_VIVID("a15_vivid", "hotfixes/camera_a15_tuning/a15_vivid.patchz");

    companion object {
        fun fromKey(key: String?): CameraTuningProfile =
            entries.firstOrNull { it.key == key } ?: A15_VIVID
    }
}

enum class HotfixStatus {
    ACTIVE,
    AVAILABLE,
    NOT_APPLICABLE,
    PREREQUISITE_MISSING,
    INCOMPATIBLE
}

data class HotfixItem(
    val id: HotfixId,
    @StringRes val titleRes: Int,
    @StringRes val descRes: Int,
    val requiresReboot: Boolean,
    val status: HotfixStatus,
    val statusDetail: String? = null,
    val isEnabled: Boolean = false,
    val isLiveApplied: Boolean = false,
    /** Controlled by something else (a separate root module): the switch only shows the state. */
    val locked: Boolean = false,
    /** Shown with an "Experimental" tag: tested on very little hardware or in very few scenes. */
    val experimental: Boolean = false
)
