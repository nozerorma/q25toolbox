package com.kgr.q25toolbox.modules

import com.kgr.q25toolbox.core.SystemSettings
import com.kgr.q25toolbox.core.SystemSettings.Table

/** Android's "Extra dim". Its daily schedule is [DailySchedule.EXTRA_DIM]. */
object ExtraDimController {
    private const val KEY_ON = "reduce_bright_colors_activated"
    private const val KEY_LEVEL = "reduce_bright_colors_level"

    fun isActivated(): Boolean = SystemSettings.getInt(Table.SECURE, KEY_ON) == 1

    fun getDimmingLevel(): Int = SystemSettings.getInt(Table.SECURE, KEY_LEVEL) ?: 50

    fun setActivated(activated: Boolean): Boolean = SystemSettings.put(Table.SECURE, KEY_ON, if (activated) 1 else 0)

    fun setDimmingLevel(level: Int): Boolean = SystemSettings.put(Table.SECURE, KEY_LEVEL, level.coerceIn(0, 100))
}
