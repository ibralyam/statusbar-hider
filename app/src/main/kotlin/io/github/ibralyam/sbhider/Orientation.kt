package io.github.ibralyam.sbhider

import android.content.Context
import android.provider.Settings

/**
 * Screen rotation as the system stores it: `accelerometer_rotation` (auto-rotate on or off) and
 * `user_rotation` (the fixed angle, 0 to 3 quarter turns). [SENSOR] follows the sensor.
 * Reading needs no permission. Writing needs a root backend or "Modify system settings".
 */
internal enum class Orient(val rotation: Int, val angle: Int, val labelRes: Int, val fullRes: Int) {
    SENSOR(-1, 0, R.string.orient_sensor, R.string.orient_sensor_full),
    R0(0, 0, R.string.orient_0, R.string.orient_0_full),
    R90(1, 90, R.string.orient_90, R.string.orient_90),
    R180(2, 180, R.string.orient_180, R.string.orient_180),
    R270(3, 270, R.string.orient_270, R.string.orient_270);

    /** The next mode when the pill is tapped. */
    fun next(): Orient = values()[(ordinal + 1) % values().size]

    /** Shell command that applies this mode. */
    fun command(): String =
        if (this == SENSOR) {
            "settings put system accelerometer_rotation 1"
        } else {
            "settings put system accelerometer_rotation 0; settings put system user_rotation $rotation"
        }

    companion object {
        fun read(context: Context): Orient = try {
            val cr = context.contentResolver
            if (Settings.System.getInt(cr, Settings.System.ACCELEROMETER_ROTATION, 1) == 1) {
                SENSOR
            } else {
                val r = Settings.System.getInt(cr, Settings.System.USER_ROTATION, 0)
                values().firstOrNull { it.rotation == r } ?: R0
            }
        } catch (_: Throwable) {
            SENSOR
        }

        /** Direct write, for devices without a backend where the user allowed system settings. */
        fun write(context: Context, mode: Orient): Boolean = try {
            val cr = context.contentResolver
            if (mode == SENSOR) {
                Settings.System.putInt(cr, Settings.System.ACCELEROMETER_ROTATION, 1)
            } else {
                Settings.System.putInt(cr, Settings.System.ACCELEROMETER_ROTATION, 0) &&
                    Settings.System.putInt(cr, Settings.System.USER_ROTATION, mode.rotation)
            }
        } catch (_: Throwable) {
            false
        }
    }
}
