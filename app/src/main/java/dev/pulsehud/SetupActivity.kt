package dev.pulsehud

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * First-launch setup: asks for each permission once, and says plainly why.
 * Re-checks every time you come back from Settings, so each card ticks itself off.
 */
class SetupActivity : Activity() {
    private val d by lazy { resources.displayMetrics.density }
    private fun dp(v: Float) = (v * d + 0.5f).toInt()
    private val sans by lazy { Typeface.create("sans-serif", Typeface.NORMAL) }
    private val medium by lazy { Typeface.create("sans-serif-medium", Typeface.NORMAL) }
    private val light by lazy { Typeface.create("sans-serif-light", Typeface.NORMAL) }

    private class Step(val required: Boolean, val granted: () -> Boolean, val ask: () -> Unit)
    private val refreshers = ArrayList<() -> Unit>()
    private lateinit var doneBtn: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.decorView.background = android.graphics.drawable.LayerDrawable(arrayOf(
            GradientDrawable().apply { setColor(BG) },
            glow(0.05f, 0f, 520f, Look.a(Look.base, 0x1F)),
            glow(1f, 1f, 560f, 0x173B82F6),
        ))
        val wide = resources.configuration.screenWidthDp >= 600 && resources.configuration.screenWidthDp > resources.configuration.screenHeightDp

        val intro = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(ImageView(this@SetupActivity).apply {
                setImageResource(R.drawable.ic_mark); imageTintList = ColorStateList.valueOf(Look.bright)
            }, LinearLayout.LayoutParams(dp(48f), dp(48f)))
            addView(tv("Welcome to PulseHUD", 30f, TEXT, light), lp(top = 18f))
            addView(tv("A tiny performance pill that sits on top of your games. Before it can do that, Android needs you to allow a few things. Here’s exactly what each one is for.", 15f, MUTED, sans).apply {
                setLineSpacing(0f, 1.3f)
            }, lp(top = 12f))
            addView(tv("PulseHUD has no internet permission. Nothing it sees ever leaves this device.", 13f, Look.bright, medium).apply {
                setLineSpacing(0f, 1.25f)
            }, lp(top = 18f))
        }

        val steps = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(card(R.drawable.ic_mark, "Display over other apps", "REQUIRED",
                "This is how the pill appears on top of your game. PulseHUD only draws its own little pill — it can’t see, record or tap anything on your screen.",
                Step(true, { Settings.canDrawOverlays(this@SetupActivity) }) {
                    go(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                }))
            addView(card(R.drawable.ic_m_time, "Usage access", "RECOMMENDED",
                "Lets PulseHUD tell which app is open, so the pill only shows up in games and never on your home screen, launcher or other apps. It’s checked on the fly and never stored.",
                Step(false, { GameDetector.hasUsageAccess(this@SetupActivity) }) {
                    // Some builds support jumping straight to our entry; fall back to the list.
                    if (!go(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, Uri.parse("package:$packageName"))))
                        go(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
                }), lp(top = 12f))
            if (Build.VERSION.SDK_INT >= 33) {
                addView(card(R.drawable.ic_tile, "Notifications", "RECOMMENDED",
                    "Android shows a small notification while any overlay is running. Yours also has quick Move and Hide buttons.",
                    Step(false, { checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED }) {
                        requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
                    }), lp(top = 12f))
            }
            doneBtn = tv("", 16f, Look.onAccent, medium).apply {
                gravity = Gravity.CENTER
                setOnClickListener {
                    val first = !Prefs.onboarded
                    Prefs.onboarded = true
                    if (first) startActivity(Intent(this@SetupActivity, MainActivity::class.java))
                    finish()
                }
            }
            addView(doneBtn, LinearLayout.LayoutParams(-1, dp(54f)).apply { topMargin = dp(20f) })
        }

        val root = if (wide) LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(48f), dp(36f), dp(48f), dp(24f))
            addView(intro, LinearLayout.LayoutParams(0, -2, 0.42f).apply { marginEnd = dp(40f); topMargin = dp(20f) })
            addView(steps, LinearLayout.LayoutParams(0, -2, 0.58f))
        } else LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22f), dp(32f), dp(22f), dp(24f))
            addView(intro)
            addView(steps, lp(top = 26f))
        }
        setContentView(ScrollView(this).apply { isFillViewport = true; fitsSystemWindows = true; setBackgroundColor(0); addView(root) })
    }

    override fun onResume() { super.onResume(); refresh() }
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) { refresh() }

    private val allSteps = ArrayList<Step>()

    private fun refresh() {
        refreshers.forEach { it() }
        val requiredOk = allSteps.filter { it.required }.all { it.granted() }
        val allOk = allSteps.all { it.granted() }
        doneBtn.text = when { allOk -> "All set — let’s go"; requiredOk -> "Continue"; else -> "Skip for now" }
        doneBtn.setTextColor(if (requiredOk) Look.onAccent else TEXT)
        doneBtn.background = ripple(if (requiredOk) GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(Look.soft, Look.base)).apply { cornerRadius = dp(16f).toFloat() }
            else rounded(GLASS, STROKE, 16f))
    }

    private fun card(icon: Int, title: String, tag: String, why: String, step: Step): View {
        allSteps += step
        val iconView = ImageView(this).apply { setImageResource(icon); setPadding(dp(9f), dp(9f), dp(9f), dp(9f)) }
        val action = tv("", 14f, TEXT, medium).apply { gravity = Gravity.CENTER; setPadding(dp(18f), 0, dp(18f), 0) }
        val tagView = tv(tag, 10f, MUTED, medium).apply { letterSpacing = 0.12f }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16f), dp(14f), dp(16f), dp(14f))
            addView(iconView, LinearLayout.LayoutParams(dp(40f), dp(40f)).apply { marginEnd = dp(14f) })
            addView(LinearLayout(this@SetupActivity).apply {
                orientation = LinearLayout.VERTICAL
                addView(tagView)
                addView(tv(title, 16f, TEXT, medium), lp(top = 4f))
                addView(tv(why, 13f, MUTED, sans).apply { setLineSpacing(0f, 1.25f) }, lp(top = 6f))
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(14f) })
            addView(action, LinearLayout.LayoutParams(-2, dp(40f)))
        }
        action.setOnClickListener { if (!step.granted()) step.ask() }
        refreshers += {
            val ok = step.granted()
            card.background = rounded(if (ok) Look.a(Look.base, 0x14) else GLASS, if (ok) Look.a(Look.base, 0x66) else STROKE, 18f)
            iconView.background = rounded(if (ok) Look.a(Look.base, 0x2A) else 0x14FFFFFF, 0, 12f)
            iconView.imageTintList = ColorStateList.valueOf(if (ok) Look.bright else TEXT)
            tagView.setTextColor(if (step.required && !ok) Palette.AMBER else MUTED)
            action.text = if (ok) "✓  Allowed" else "Allow"
            action.setTextColor(if (ok) Look.bright else Look.onAccent)
            action.background = if (ok) null else ripple(rounded(Look.bright, 0, 12f))
        }
        return card
    }

    private fun glow(cx: Float, cy: Float, r: Float, color: Int) = GradientDrawable().apply {
        gradientType = GradientDrawable.RADIAL_GRADIENT
        gradientRadius = dp(r).toFloat(); setGradientCenter(cx, cy)
        colors = intArrayOf(color, color and 0x00FFFFFF)
    }

    private fun go(i: Intent): Boolean = try { startActivity(i); true } catch (_: Throwable) { false }

    private fun tv(s: String, sp: Float, color: Int, face: Typeface) = TextView(this).apply {
        text = s; textSize = sp; setTextColor(color); typeface = face
    }
    private fun lp(top: Float) = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(top) }
    private fun rounded(fill: Int, stroke: Int, r: Float) = GradientDrawable().apply {
        cornerRadius = dp(r).toFloat(); setColor(fill); if (stroke != 0) setStroke(dp(1f), stroke)
    }
    private fun ripple(bg: android.graphics.drawable.Drawable) = RippleDrawable(ColorStateList.valueOf(0x22FFFFFF), bg, null)

    private companion object {
        const val BG = 0xFF05080B.toInt()
        const val TEXT = 0xFFF1F5F9.toInt()
        const val MUTED = 0xFF8B98A5.toInt()
        const val GLASS = 0x0AFFFFFF
        const val STROKE = 0x14FFFFFF
    }
}
