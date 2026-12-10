package io.github.ibralyam.sbhider

import android.content.Intent
import android.net.Uri
import android.text.format.DateUtils
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView

/**
 * One sheet for "Updates and backup". The top answers one question: is there a newer release on
 * GitHub, checked only when asked. Import and Export sit at the very bottom, as the sheet's own
 * buttons.
 */
internal class UpdateSheet(private val s: Session, private val onChanged: () -> Unit) {

    private enum class State { IDLE, CHECKING, DONE, FAILED }

    private val ui = s.ui
    private val pal = s.pal
    private val activity = s.activity
    private val match = ViewGroup.LayoutParams.MATCH_PARENT
    private val wrap = ViewGroup.LayoutParams.WRAP_CONTENT

    private var info: UpdateInfo? = s.uiPrefs.loadUpdate()
    private var state = State.IDLE
    private var failure: UpdateFailure? = null

    // Views of the open sheet. Null when it is closed, so a late result never touches them.
    private var latestView: TextView? = null
    private var statusView: TextView? = null
    private var checkedView: TextView? = null
    private var checkButton: TextView? = null
    private var viewButton: TextView? = null

    private val installed: String get() = s.version()

    /** True when the saved release is newer than this build. */
    fun updateAvailable(): Boolean = newer(info)

    private fun newer(i: UpdateInfo?): Boolean =
        i?.latestTag != null && Updater.compare(Updater.parseVersion(i.latestTag), Updater.parseVersion(installed)) > 0

    /** Short line for the tile on Home. */
    fun subtitle(): String {
        val i = info
        return when {
            newer(i) -> activity.getString(R.string.ub_sub_new, i?.latestTag ?: "")
            i?.latestTag != null -> activity.getString(R.string.ub_sub_ok, installed)
            else -> activity.getString(R.string.ub_sub_idle, installed)
        }
    }

    fun show(source: View?) {
        val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }

        val card = ui.card()
        val versions = LinearLayout(activity)
        versions.addView(column(R.string.ub_installed, "v$installed").first, ui.params(0, wrap, 1f))
        val latest = column(R.string.ub_latest, "")
        latestView = latest.second
        versions.addView(latest.first, ui.params(0, wrap, 1f))
        card.addView(versions)

        val status = ui.label("", 13.5f, pal.text)
        statusView = status
        card.addView(status, ui.params(match, wrap, top = 14))
        val checked = ui.label("", 11.5f, pal.textDim)
        checkedView = checked
        card.addView(checked, ui.params(match, wrap, top = 2))

        val buttons = LinearLayout(activity)
        val check = ui.outlineButton(activity.getString(R.string.ub_check)) { startCheck() }
        checkButton = check
        buttons.addView(check, ui.params(0, wrap, 1f, right = 6))
        val view = ui.outlineButton(activity.getString(R.string.ub_view)) { openRelease() }
        viewButton = view
        buttons.addView(view, ui.params(0, wrap, 1f, left = 6))
        card.addView(buttons, ui.params(match, wrap, top = 14))
        body.addView(card)
        body.addView(ui.label(activity.getString(R.string.ub_note), 11.5f, pal.textDim), ui.params(match, wrap, top = 10))

        body.addView(ui.sectionLabel(activity.getString(R.string.ub_backup)), ui.params(wrap, wrap, top = 20, bottom = 4))
        body.addView(ui.label(activity.getString(R.string.ub_backup_note), 12.5f, pal.textDim))

        render()
        // Import and Export are the sheet's last row, so they stay at the very bottom.
        s.dialog().title(R.string.tile_ub).view(body)
            .neutral(R.string.menu_import) { activity.confirmImport() }
            .positive(R.string.menu_export) { activity.startExport() }
            .from(source, 20)
            .onDismiss {
                latestView = null
                statusView = null
                checkedView = null
                checkButton = null
                viewButton = null
            }
            .show()
    }

    private fun column(labelRes: Int, value: String): Pair<View, TextView> {
        val box = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        box.addView(ui.sectionLabel(activity.getString(labelRes)))
        val text = ui.tech(ui.label(value, 20f, pal.text, true))
        box.addView(text, ui.params(wrap, wrap, top = 4))
        return Pair(box, text)
    }

    private fun startCheck() {
        if (state == State.CHECKING) return
        state = State.CHECKING
        render()
        val agent = "SBHider/$installed"
        s.background({ Updater.check(agent) }) { outcome ->
            val result = outcome.getOrNull()
            if (result?.info != null) {
                info = result.info
                s.uiPrefs.saveUpdate(result.info)
                state = State.DONE
                failure = null
            } else {
                state = State.FAILED
                failure = result?.failure ?: UpdateFailure.BAD_REPLY
            }
            render()
            onChanged()
        }
    }

    private fun render() {
        val i = info
        latestView?.text = i?.latestTag ?: "—"
        val checking = state == State.CHECKING
        checkButton?.text = activity.getString(if (checking) R.string.ub_checking_short else R.string.ub_check)
        checkButton?.alpha = if (checking) 0.5f else 1f
        val canView = i?.url != null
        viewButton?.visibility = if (canView) View.VISIBLE else View.GONE

        val text: String
        var color = pal.textDim
        when {
            checking -> text = activity.getString(R.string.ub_checking)
            state == State.FAILED -> {
                text = activity.getString(
                    when (failure) {
                        UpdateFailure.OFFLINE -> R.string.ub_offline
                        UpdateFailure.TIMEOUT -> R.string.ub_timeout
                        UpdateFailure.RATE_LIMIT -> R.string.ub_rate
                        UpdateFailure.SERVER -> R.string.ub_server
                        else -> R.string.ub_bad
                    },
                )
                // A failed check says nothing about versions, so the last known result stays visible.
                color = pal.textDim
            }
            i == null -> text = activity.getString(R.string.ub_idle)
            i.latestTag == null -> text = activity.getString(R.string.ub_none)
            newer(i) -> {
                text = activity.getString(R.string.ub_available, i.latestTag)
                color = pal.accent
            }
            Updater.compare(Updater.parseVersion(i.latestTag), Updater.parseVersion(installed)) < 0 ->
                text = activity.getString(R.string.ub_ahead)
            else -> {
                text = activity.getString(R.string.ub_latest_ok)
                color = pal.text
            }
        }
        statusView?.text = text
        statusView?.setTextColor(color)
        checkedView?.text = if (i != null) {
            activity.getString(
                R.string.ub_checked_at,
                DateUtils.getRelativeTimeSpanString(i.checkedAt, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS),
            )
        } else {
            ""
        }
    }

    private fun openRelease() {
        val url = info?.url ?: Updater.RELEASES_PAGE
        try {
            activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: Throwable) {
            ui.toast(R.string.err_no_browser)
        }
    }
}
