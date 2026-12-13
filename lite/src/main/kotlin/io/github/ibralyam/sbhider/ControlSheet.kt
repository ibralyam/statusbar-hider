package io.github.ibralyam.sbhider

import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Switch

/**
 * Notch and auto-hide in one sheet. Changes are staged: nothing is saved until Apply. Cancel
 * discards them. Tapping outside, dragging down or pressing Back with unapplied changes does
 * not close the sheet. It nudges instead, so a change is never lost by accident.
 */
internal class ControlSheet(private val s: Session, private val onClosed: () -> Unit) {

    private val ui = s.ui
    private val pal = s.pal
    private val activity = s.activity
    private val match = ViewGroup.LayoutParams.MATCH_PARENT
    private val wrap = ViewGroup.LayoutParams.WRAP_CONTENT

    fun show(source: View?) {
        val saved = Staged(
            force = s.prefs.getBoolean(Prefs.KEY_FORCE_CUTOUT, true),
            keep = s.prefs.getBoolean(Prefs.KEY_KEEP_CUTOUT_PADDING, true),
            watchdog = s.prefs.getBoolean(Prefs.KEY_SYSTEM_WATCHDOG, true),
            delayMs = s.prefs.getLong(Prefs.KEY_AUTOHIDE_MS, Prefs.DEFAULT_AUTOHIDE_MS)
                .coerceIn(Prefs.MIN_AUTOHIDE_MS, Prefs.MAX_AUTOHIDE_MS),
            tap = s.prefs.getBoolean(Prefs.KEY_TAP_REVEAL, true),
            notif = s.prefs.getBoolean(Prefs.KEY_NOTIF_REVEAL, false),
            ongoing = s.prefs.getBoolean(Prefs.KEY_NOTIF_IGNORE_ONGOING, true),
            cooldown = s.prefs.getInt(Prefs.KEY_NOTIF_COOLDOWN_S, Prefs.DEFAULT_NOTIF_COOLDOWN_S)
                .coerceIn(0, Prefs.MAX_NOTIF_COOLDOWN_S),
        )
        val draft = saved.copy()

        val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val caps = s.caps
        val notchStart = body.childCount
        body.addView(ui.sectionLabel(activity.getString(R.string.na_notch)), ui.params(wrap, wrap, bottom = 6))
        body.addView(toggle(R.string.setting_force_cutout, draft.force) { draft.force = it }, ui.params(match, wrap, bottom = 8))
        body.addView(toggle(R.string.setting_keep_padding, draft.keep) { draft.keep = it })
        if (!caps.notchPadding) body.removeViews(notchStart, body.childCount - notchStart)

        body.addView(ui.sectionLabel(activity.getString(R.string.na_autohide)), ui.params(wrap, wrap, top = 20, bottom = 6))
        val delayLabel = ui.label("", 14f, pal.text)
        val seek = SeekBar(activity)
        ui.tint(seek)
        seek.max = ((Prefs.MAX_AUTOHIDE_MS - Prefs.MIN_AUTOHIDE_MS) / Prefs.AUTOHIDE_STEP_MS).toInt()
        seek.progress = ((draft.delayMs - Prefs.MIN_AUTOHIDE_MS) / Prefs.AUTOHIDE_STEP_MS).toInt()
        fun delayFor(progress: Int): Long = Prefs.MIN_AUTOHIDE_MS + progress * Prefs.AUTOHIDE_STEP_MS
        fun showDelay(progress: Int) {
            delayLabel.text = activity.getString(R.string.setting_delay_label, delayFor(progress) / 1000.0)
        }
        showDelay(seek.progress)
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                showDelay(progress)
                if (fromUser) {
                    if (draft.delayMs != delayFor(progress)) ui.haptic(bar)
                    draft.delayMs = delayFor(progress)
                }
            }

            override fun onStartTrackingTouch(bar: SeekBar) = Unit

            override fun onStopTrackingTouch(bar: SeekBar) {
                draft.delayMs = delayFor(bar.progress)
            }
        })
        // The delay only matters while the timer is on, so it dims with it.
        val delayBox = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        delayBox.addView(delayLabel, ui.params(wrap, wrap, top = 12))
        delayBox.addView(seek)
        delayBox.addView(ui.label(activity.getString(R.string.setting_delay_note), 12f, pal.textDim), ui.params(wrap, wrap, top = 8))
        fun dim(on: Boolean) {
            seek.isEnabled = on
            delayBox.alpha = if (on) 1f else 0.4f
        }
        body.addView(toggle(R.string.setting_watchdog, draft.watchdog) { draft.watchdog = it; dim(it) })
        dim(draft.watchdog)
        body.addView(delayBox)

        val tapStart = body.childCount
        body.addView(toggle(R.string.na_tap, draft.tap) { draft.tap = it }, ui.params(match, wrap, top = 16))
        body.addView(ui.label(activity.getString(R.string.setting_tap_note), 12f, pal.textDim), ui.params(wrap, wrap, top = 4))
        if (!caps.tapReveal) body.removeViews(tapStart, body.childCount - tapStart)

        val notifStart = body.childCount
        body.addView(ui.sectionLabel(activity.getString(R.string.na_notif)), ui.params(wrap, wrap, top = 20, bottom = 6))
        val notifBox = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        notifBox.addView(toggle(R.string.setting_notif_ongoing, draft.ongoing) { draft.ongoing = it }, ui.params(match, wrap, top = 8))
        val coolLabel = ui.label("", 14f, pal.text)
        val coolSeek = SeekBar(activity)
        ui.tint(coolSeek)
        coolSeek.max = Prefs.MAX_NOTIF_COOLDOWN_S
        coolSeek.progress = draft.cooldown
        fun showCool(v: Int) {
            coolLabel.text = activity.getString(R.string.setting_notif_cooldown, v)
        }
        showCool(draft.cooldown)
        coolSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                showCool(progress)
                if (fromUser) {
                    if (draft.cooldown != progress) ui.haptic(bar)
                    draft.cooldown = progress
                }
            }

            override fun onStartTrackingTouch(bar: SeekBar) = Unit

            override fun onStopTrackingTouch(bar: SeekBar) {
                draft.cooldown = bar.progress
            }
        })
        notifBox.addView(coolLabel, ui.params(wrap, wrap, top = 12))
        notifBox.addView(coolSeek)
        fun dimNotif(on: Boolean) {
            notifBox.alpha = if (on) 1f else 0.4f
            coolSeek.isEnabled = on
            for (i in 0 until notifBox.childCount) notifBox.getChildAt(i).isEnabled = on
        }
        body.addView(toggle(R.string.setting_notif_reveal, draft.notif) { draft.notif = it; dimNotif(it) })
        dimNotif(draft.notif)
        body.addView(notifBox)
        body.addView(ui.label(activity.getString(R.string.setting_notif_note), 12f, pal.textDim), ui.params(wrap, wrap, top = 8))
        if (!caps.notifReveal) body.removeViews(notifStart, body.childCount - notifStart)
        if (!caps.notchPadding || !caps.tapReveal || !caps.notifReveal) {
            body.addView(ui.label(activity.getString(R.string.cap_limited), 11.5f, pal.textDim), ui.params(match, wrap, top = 16))
        }

        body.addView(ui.label(activity.getString(R.string.na_apply_note), 11.5f, pal.textDim), ui.params(match, wrap, top = 16))

        s.dialog().title(R.string.na_title).view(body)
            .positive(R.string.apply) {
                s.prefs.edit()
                    .putBoolean(Prefs.KEY_FORCE_CUTOUT, draft.force)
                    .putBoolean(Prefs.KEY_KEEP_CUTOUT_PADDING, draft.keep)
                    .putBoolean(Prefs.KEY_SYSTEM_WATCHDOG, draft.watchdog)
                    .putLong(Prefs.KEY_AUTOHIDE_MS, draft.delayMs)
                    .putBoolean(Prefs.KEY_TAP_REVEAL, draft.tap)
                    .putBoolean(Prefs.KEY_NOTIF_REVEAL, draft.notif)
                    .putBoolean(Prefs.KEY_NOTIF_IGNORE_ONGOING, draft.ongoing)
                    .putInt(Prefs.KEY_NOTIF_COOLDOWN_S, draft.cooldown)
                    .apply()
            }
            .negative(R.string.cancel)
            .dirty { draft != saved }
            .from(source, 20)
            .onDismiss(onClosed)
            .show()
    }

    private fun toggle(labelRes: Int, initial: Boolean, onChange: (Boolean) -> Unit): Switch {
        val view = Switch(activity)
        view.text = activity.getString(labelRes)
        view.setTextColor(pal.text)
        view.isChecked = initial
        ui.tint(view)
        view.setOnCheckedChangeListener { v, on ->
            ui.haptic(v, strong = true)
            onChange(on)
        }
        return view
    }

    private data class Staged(
        var force: Boolean,
        var keep: Boolean,
        var watchdog: Boolean,
        var delayMs: Long,
        var tap: Boolean,
        var notif: Boolean,
        var ongoing: Boolean,
        var cooldown: Int,
    )
}
