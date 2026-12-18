package io.github.ibralyam.sbhider

import android.content.Intent
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout

/** About sheet: what it does, how it grew, how it is built, and where it stops. */
internal class AboutPage(private val s: Session) {

    private val ui = s.ui
    private val pal = s.pal
    private val activity = s.activity
    private val match = ViewGroup.LayoutParams.MATCH_PARENT
    private val wrap = ViewGroup.LayoutParams.WRAP_CONTENT

    fun show(source: View?, radiusDp: Int) {
        val content = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        content.addView(header(), ui.params(match, wrap, bottom = 10))
        section(content, Glyph.Kind.INFO, R.string.about_what_title, "ab_what", true, textBody(R.string.about_what))
        section(content, Glyph.Kind.FULLSCREEN, R.string.about_features_title, "ab_features", true, rows(FEATURES))
        section(content, Glyph.Kind.CHECK, R.string.about_start_title, "ab_start", false, rows(STEPS))
        section(content, Glyph.Kind.NOTCH, R.string.about_layers_title, "ab_layers", false, rows(LAYERS))
        section(content, Glyph.Kind.APPS, R.string.about_arch_title, "ab_arch", false, rows(ARCH))
        section(content, Glyph.Kind.HOME, R.string.about_compat_title, "ab_compat", false, textBody(R.string.about_compat))
        section(content, Glyph.Kind.RESTART, R.string.about_limits_title, "ab_limits", false, textBody(R.string.about_limits))
        section(content, Glyph.Kind.TIMER, R.string.about_history_title, "ab_history", false, rows(HISTORY))
        section(content, Glyph.Kind.STYLE, R.string.about_credits_title, "ab_credits", false, textBody(R.string.about_credits))
        section(content, Glyph.Kind.LOGO, R.string.about_project_title, "ab_project", true, links())
        s.dialog().title(R.string.action_about).view(content).tall().negative(R.string.close)
            .from(source, radiusDp).show()
    }

    private fun section(parent: LinearLayout, kind: Glyph.Kind, titleRes: Int, key: String, open: Boolean, body: View) {
        parent.addView(
            ui.collapsibleCard(kind, activity.getString(titleRes), body, key, open),
            ui.params(match, wrap, bottom = 10),
        )
    }

    /** Repository and the contributor's profile, last in the sheet. Tapping opens the browser. */
    private fun links(): View {
        val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        body.addView(linkRow(R.string.about_repo, R.string.about_repo_sub, REPO_URL), ui.params(match, wrap, top = 12))
        body.addView(linkRow(R.string.about_profile, R.string.about_profile_sub, PROFILE_URL), ui.params(match, wrap, top = 8))
        return body
    }

    private fun linkRow(titleRes: Int, subRes: Int, url: String): View {
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = ui.box(pal.surfaceHigh, pal.stroke, 14)
            setPadding(ui.dp(14), ui.dp(10), ui.dp(14), ui.dp(10))
            setOnClickListener {
                ui.haptic(it)
                try {
                    activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                } catch (_: Throwable) {
                    ui.toast(R.string.err_no_browser)
                }
            }
        }
        row.addView(ui.label(activity.getString(titleRes), 14f, pal.text, true))
        row.addView(ui.label(activity.getString(subRes), 12f, pal.textDim), ui.params(match, wrap, top = 2))
        row.addView(ui.label(url.removePrefix("https://"), 11f, pal.accent), ui.params(match, wrap, top = 2))
        return row
    }

    private fun header(): View {
        val card = ui.card()
        val row = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
        val logo = ImageView(activity).apply {
            setImageDrawable(Glyph(Glyph.Kind.LOGO, pal.text))
            setPadding(ui.dp(10), ui.dp(10), ui.dp(10), ui.dp(10))
            background = ui.circle(pal.surfaceHigh, pal.strokeStrong)
        }
        row.addView(logo, ui.params(ui.dp(56), ui.dp(56)))
        val names = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        names.addView(ui.label(activity.getString(R.string.app_name), 20f, pal.text, true))
        names.addView(ui.label(version(), 12f, pal.textDim))
        row.addView(names, ui.params(0, wrap, 1f, left = 14))
        card.addView(row)
        card.addView(ui.label(activity.getString(R.string.about_tagline), 13f, pal.text), ui.params(match, wrap, top = 14))
        card.addView(ui.label(Prefs.MODULE_PKG, 11f, pal.textDim), ui.params(wrap, wrap, top = 6))
        return card
    }

    @Suppress("DEPRECATION")
    private fun version(): String = try {
        "v" + activity.packageManager.getPackageInfo(activity.packageName, 0).versionName
    } catch (_: Throwable) {
        "?"
    }

    private fun textBody(res: Int): View = ui.label(activity.getString(res), 13f, pal.text).apply {
        setLineSpacing(0f, 1.15f)
        setPadding(0, ui.dp(12), 0, 0)
    }

    /** Pairs of label and text, one row each. */
    private fun rows(items: List<Pair<Int, Int>>): View {
        val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        for ((labelRes, textRes) in items) {
            val row = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
            row.addView(ui.label(activity.getString(labelRes), 13f, pal.accent, true))
            row.addView(
                ui.label(activity.getString(textRes), 12.5f, pal.textDim).apply { setLineSpacing(0f, 1.1f) },
                ui.params(match, wrap, top = 2),
            )
            body.addView(row, ui.params(match, wrap, top = 12))
        }
        return body
    }

    private companion object {
        val FEAT_L = intArrayOf(R.string.feat1, R.string.feat2, R.string.feat3, R.string.feat4, R.string.feat5, R.string.feat6, R.string.feat7)
        val FEAT_T = intArrayOf(R.string.feat1_text, R.string.feat2_text, R.string.feat3_text, R.string.feat4_text, R.string.feat5_text, R.string.feat6_text, R.string.feat7_text)
        val STEP_L = intArrayOf(R.string.step1, R.string.step2, R.string.step3, R.string.step4, R.string.step5)
        val STEP_T = intArrayOf(R.string.step1_text, R.string.step2_text, R.string.step3_text, R.string.step4_text, R.string.step5_text)

        const val REPO_URL = "https://github.com/ibralyam/statusbar-hider"
        const val PROFILE_URL = "https://github.com/ibralyam"

        val FEATURES = (1..7).map { FEAT_L[it - 1] to FEAT_T[it - 1] }
        val STEPS = (1..5).map { STEP_L[it - 1] to STEP_T[it - 1] }

        val LAYERS = listOf(
            R.string.layer1 to R.string.layer1_text,
            R.string.layer2 to R.string.layer2_text,
            R.string.layer3 to R.string.layer3_text,
            R.string.layer4 to R.string.layer4_text,
            R.string.layer5 to R.string.layer5_text,
            R.string.layer6 to R.string.layer6_text,
            R.string.layer7 to R.string.layer7_text,
            R.string.layer8 to R.string.layer8_text,
        )
        val HISTORY = listOf(
            R.string.hist1 to R.string.hist1_text,
            R.string.hist2 to R.string.hist2_text,
            R.string.hist3 to R.string.hist3_text,
            R.string.hist4 to R.string.hist4_text,
            R.string.hist5 to R.string.hist5_text,
            R.string.hist6 to R.string.hist6_text,
            R.string.hist7 to R.string.hist7_text,
            R.string.hist8 to R.string.hist8_text,
        )
        val ARCH = listOf(
            R.string.arch1 to R.string.arch1_text,
            R.string.arch2 to R.string.arch2_text,
            R.string.arch3 to R.string.arch3_text,
            R.string.arch4 to R.string.arch4_text,
            R.string.arch5 to R.string.arch5_text,
        )
    }
}
