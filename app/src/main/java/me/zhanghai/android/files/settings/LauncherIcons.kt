/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.settings

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager

/**
 * Settings > Appearance > Launcher icon (3.5.8): the default icon or the Duotone pack's. Each is an
 * activity-alias of FileListActivity with the launcher category; exactly one is enabled.
 */
object LauncherIcons {

    const val DEFAULT = "0"
    const val DUOTONE = "3"

    /** Alias class names by value; anything else (old values 1 and 2 drew nothing) is the default. */
    val ALIASES: Map<String, String> = linkedMapOf(
        DEFAULT to "me.zhanghai.android.files.LauncherDefault",
        DUOTONE to "me.zhanghai.android.files.LauncherDuotone",
    )

    fun aliasFor(value: String?): String = ALIASES[value] ?: ALIASES.getValue(DEFAULT)

    /** Enables the chosen alias first, so the app never has no launcher entry, then the others off. */
    fun apply(context: Context, value: String?) {
        val pm = context.packageManager
        val chosen = aliasFor(value)
        val flags = PackageManager.DONT_KILL_APP
        pm.setComponentEnabledSetting(
            ComponentName(context.packageName, chosen), PackageManager.COMPONENT_ENABLED_STATE_ENABLED, flags
        )
        for (alias in ALIASES.values.toSet() - chosen) {
            pm.setComponentEnabledSetting(
                ComponentName(context.packageName, alias), PackageManager.COMPONENT_ENABLED_STATE_DISABLED, flags
            )
        }
    }
}
