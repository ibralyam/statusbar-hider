package io.github.ibralyam.sbhider

/**
 * Which build this is. The same sources compile into three apps. Only [BuildConfig.VARIANT] differs.
 * Vector keeps hooks only, Lite runs commands through superuser, Shizuku runs them through Shizuku or ADB.
 */
internal object Variant {
    val id: String = BuildConfig.VARIANT
    val isVector: Boolean get() = id == "vector"
    val isCommand: Boolean get() = !isVector

    val modes: List<ExecMode>
        get() = when (id) {
            "shizuku" -> listOf(ExecMode.SHIZUKU, ExecMode.ADB)
            else -> listOf(ExecMode.SU)
        }

    val defaultMode: ExecMode get() = modes.first()
}
