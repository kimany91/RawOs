package com.rawos.launcher

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Paint
import android.graphics.Typeface
import android.view.animation.PathInterpolator
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max

/** Colours, fonts and motion shared by every screen. */
object Skin {
    const val RED = 0xFFD71921.toInt()

    var dark = true
    var wallpaper = false
    val bg get() = if (dark) 0xFF000000.toInt() else 0xFFE4E4E1.toInt()
    val tile get() = if (dark) 0xFF161617.toInt() else 0xFFF7F7F5.toInt()
    val line get() = if (dark) 0xFF2C2C2E.toInt() else 0xFFCDCDC9.toInt()
    val fg get() = if (dark) 0xFFF4F4F2.toInt() else 0xFF0C0C0C.toInt()
    val dim get() = if (dark) 0xFF97979A.toInt() else 0xFF5E5E5C.toInt()
    /** Letters that match a search: red, light enough to read. */
    val mark get() = if (dark) 0xFFFF5257.toInt() else 0xFFC4121A.toInt()
    val scrim get() = if (dark) 0x33000000 else 0x33E4E4E1

    lateinit var dots: Typeface
    lateinit var mono: Typeface
    lateinit var monoBold: Typeface

    /** Leaves fast, lands softly, never bounces. */
    val ease = PathInterpolator(0.2f, 0f, 0f, 1f)

    fun load(c: Context) {
        dots = c.resources.getFont(R.font.doto)
        mono = c.resources.getFont(R.font.martian)
        monoBold = c.resources.getFont(R.font.martian_bold)
    }

    fun text(face: Typeface, px: Float, align: Paint.Align = Paint.Align.LEFT) =
        Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = face; textSize = px; textAlign = align }
}

fun Context.dp(v: Float) = v * resources.displayMetrics.density
fun Context.dp(v: Int) = Math.round(v * resources.displayMetrics.density)
fun Context.sp(v: Float) =
    android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)

fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t

/** Pulls [at] towards [to], [firm] in radians per second. Under 1, [calm] lets it swing. */
class Spring(private val firm: Float, private val calm: Float) {
    var at = 0f
    var to = 0f
    var speed = 0f

    fun advance(dt: Float) {
        val n = max(1, ceil(dt / 0.004f).toInt())
        repeat(n) {
            speed += (firm * firm * (to - at) - 2 * calm * firm * speed) * dt / n
            at += speed * dt / n
        }
    }

    /** Within [near] of the end and hardly moving. */
    fun still(near: Float) = abs(to - at) < near && abs(speed) < near * 30
    fun rest() { at = to; speed = 0f }
}

/** Runs [step] from [from] to [to]; [end] is skipped if the animator is cancelled. */
fun animate(from: Float, to: Float, ms: Long, step: (Float) -> Unit, end: () -> Unit = {}): ValueAnimator =
    ValueAnimator.ofFloat(from, to).apply {
        duration = ms
        interpolator = Skin.ease
        addUpdateListener { step(it.animatedValue as Float) }
        addListener(object : AnimatorListenerAdapter() {
            var cancelled = false
            override fun onAnimationCancel(a: Animator) { cancelled = true }
            override fun onAnimationEnd(a: Animator) { if (!cancelled) end() }
        })
        start()
    }
