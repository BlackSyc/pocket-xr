package com.hayeco.flipspaces

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.text.TextPaint
import android.text.TextUtils
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import com.hayeco.flipspaces.core.Look
import com.hayeco.flipspaces.core.spatial.KeyShortcut
import com.hayeco.flipspaces.spatial.CarouselCard
import com.hayeco.flipspaces.spatial.CarouselCards
import com.hayeco.flipspaces.spatial.SpaceCommand
import com.hayeco.flipspaces.spatial.SpaceSession
import kotlin.math.abs

/**
 * Fork: the trackpad's carousel strip, at the bottom of the portrait trackpad where the window keys were. It shows the
 * glasses' window carousel ([com.hayeco.flipspaces.core.spatial.WindowCarousel]): the centred window in the middle, the
 * windows on its left and right at the sides, each with its app's icon and name.
 *
 * Swipe left for the next window (the one on the right comes to the centre), right for the previous one; the cards
 * follow the finger, as in any carousel ([SWIPE_LEFT_IS_NEXT] flips it). Swipe the centre card up to close its window. A
 * tap on a side card brings that window to the centre. A double tap on the centre card makes its window full screen on
 * the glasses, and another (on any window full screen, from its own button too) puts it back. The full screen window's
 * card glows where it is on the strip, and the other cards dim. The Space's own state comes back through [SpaceSession.carousel].
 */
@SuppressLint("ViewConstructor")
internal class CarouselStrip(context: Context) : View(context) {
    private var cards: CarouselCards? = null
    private val icons = HashMap<String, Drawable?>()

    /** The cards' slide with the finger (px, right positive) and the centre card's lift (px, up negative). */
    private var slideX = 0f
    private var liftY = 0f
    private var downX = 0f
    private var downY = 0f
    private var downOnCentre = false
    private var settle: ValueAnimator? = null

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = context.dpf(1.5f)
    }
    private val label = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Look.INK
        textSize = context.dpf(14f)
        textAlign = Paint.Align.CENTER
    }
    private val rect = RectF()

    private val poll = object : Runnable {
        override fun run() {
            val now = SpaceSession.carousel
            if (now != cards) {
                cards = now
                invalidate()
            }
            postDelayed(this, POLL_MS)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        cards = SpaceSession.carousel
        post(poll)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(poll)
        settle?.cancel()
        super.onDetachedFromWindow()
    }

    // ---- where the cards go ----

    private fun centreW() = width * 0.46f
    private fun sideW() = width * 0.24f
    private fun gap() = context.dpf(10f)

    /** Card [slot] (-1, 0, +1) at its place, moved by the slide. */
    private fun place(slot: Int, out: RectF) {
        // Room above and below for a full screen card's glow.
        val pad = context.dpf(GLOW_DP)
        val h = height.toFloat() - 2f * pad
        val cw = centreW()
        val sw = sideW()
        val cx = width / 2f + slideX
        when (slot) {
            0 -> out.set(cx - cw / 2f, pad, cx + cw / 2f, pad + h)
            -1 -> out.set(cx - cw / 2f - gap() - sw, pad + h * 0.08f, cx - cw / 2f - gap(), pad + h * 0.92f)
            else -> out.set(cx + cw / 2f + gap(), pad + h * 0.08f, cx + cw / 2f + gap() + sw, pad + h * 0.92f)
        }
        if (slot == 0) out.offset(0f, liftY)
    }

    // ---- drawing ----

    override fun onDraw(canvas: Canvas) {
        val c = cards
        if (c?.centre == null) {
            label.color = Look.INK_2
            canvas.drawText(context.getString(R.string.carousel_no_windows), width / 2f, height / 2f - (label.ascent() + label.descent()) / 2f, label)
            return
        }
        c.left?.let { drawCard(canvas, it, -1) }
        c.right?.let { drawCard(canvas, it, 1) }
        drawCard(canvas, c.centre, 0)
    }

    private fun drawCard(canvas: Canvas, card: CarouselCard, slot: Int) {
        place(slot, rect)
        val centre = slot == 0
        // A window full screen on the glasses: its card glows wherever it is on the strip, and the others dim.
        val fullId = cards?.fullId
        val isFull = fullId == card.id
        val dimmed = fullId != null && !isFull
        // The centre card fades as it is swiped up to close.
        val a = (if (centre) (1f - abs(liftY) / (height * 0.9f)).coerceIn(0.25f, 1f) else 0.7f) * (if (dimmed) 0.35f else 1f)
        val r = context.dpf(14f)
        if (isFull) drawGlow(canvas, r, a)
        fill.color = Look.alpha(if (centre) Look.GLASS_RAISED or 0xFF000000.toInt() else Look.GLASS or 0xFF000000.toInt(), a)
        canvas.drawRoundRect(rect, r, r, fill)
        stroke.color = Look.alpha(if (centre) (if (liftY < -closeDistance() / 2f) Look.DANGER else Look.ACCENT) else 0x33FFFFFF, a)
        canvas.drawRoundRect(rect, r, r, stroke)
        val iconSize = context.dpf(if (centre) 30f else 24f)
        val textH = label.textSize
        val top = rect.centerY() - (iconSize + context.dpf(6f) + textH) / 2f
        icon(card.packageName)?.let { d ->
            d.setBounds((rect.centerX() - iconSize / 2f).toInt(), top.toInt(), (rect.centerX() + iconSize / 2f).toInt(), (top + iconSize).toInt())
            d.alpha = (a * 255).toInt()
            d.draw(canvas)
        }
        label.color = Look.alpha(if (centre) Look.INK else Look.INK_2, a)
        val text = TextUtils.ellipsize(card.label, label, rect.width() - context.dpf(16f), TextUtils.TruncateAt.END)
        canvas.drawText(text, 0, text.length, rect.centerX(), top + iconSize + context.dpf(6f) - label.ascent(), label)
        // Full screen: the rim in red, over the glow (the accent blue is the centred window's).
        if (isFull) {
            stroke.color = Look.alpha(Look.DANGER, a)
            canvas.drawRoundRect(rect, r, r, stroke)
        }
    }

    /** A soft red light round [rect]: rings, each wider and fainter, out to [GLOW_DP]. */
    private fun drawGlow(canvas: Canvas, radius: Float, alpha: Float) {
        val reach = context.dpf(GLOW_DP)
        val rings = 10
        val glowRect = RectF()
        val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = reach / rings + 1f
        }
        for (i in rings downTo 1) {
            val out = reach * i / rings
            glowRect.set(rect.left - out, rect.top - out, rect.right + out, rect.bottom + out)
            val t = 1f - i / (rings + 1f)
            ring.color = Look.alpha(Look.DANGER, alpha * 0.32f * t * t)
            canvas.drawRoundRect(glowRect, radius + out, radius + out, ring)
        }
    }

    private fun icon(packageName: String): Drawable? = icons.getOrPut(packageName) {
        if (packageName.isEmpty()) null else runCatching { context.packageManager.getApplicationIcon(packageName).mutate() }.getOrNull()
    }

    // ---- touch ----

    private fun swipeDistance() = context.dpf(48f)
    private fun closeDistance() = height * 0.45f

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val c = cards
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                settle?.cancel()
                downX = e.x
                downY = e.y
                place(0, rect)
                downOnCentre = rect.contains(e.x, e.y)
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = e.x - downX
                val dy = e.y - downY
                if (abs(dx) >= abs(dy)) {
                    slideX = dx.coerceIn(-width / 2f, width / 2f)
                    liftY = 0f
                } else {
                    slideX = 0f
                    liftY = if (downOnCentre) dy.coerceIn(-height.toFloat(), 0f) else 0f
                }
                invalidate()
            }
            MotionEvent.ACTION_UP -> {
                val dx = e.x - downX
                val dy = e.y - downY
                when {
                    c?.centre == null -> Unit
                    abs(dx) >= swipeDistance() && abs(dx) > abs(dy) -> step(if ((dx < 0f) == SWIPE_LEFT_IS_NEXT) +1 else -1)
                    downOnCentre && -dy >= closeDistance() && abs(dy) > abs(dx) -> close(c.centre)
                    abs(dx) < swipeDistance() / 3f && abs(dy) < swipeDistance() / 3f -> tap(e.x, e.y, c)
                }
                settleBack()
            }
            MotionEvent.ACTION_CANCEL -> settleBack()
        }
        return true
    }

    /** When the centre card was last tapped, for a double tap; 0 after one was taken. */
    private var centreTapMs = 0L

    private fun tap(x: Float, y: Float, c: CarouselCards) {
        place(0, rect)
        val centre = c.centre
        if (centre != null && rect.contains(x, y)) {
            val now = android.os.SystemClock.uptimeMillis()
            if (now - centreTapMs <= DOUBLE_TAP_MS) {
                centreTapMs = 0L
                performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                SpaceSession.send(SpaceCommand.ToggleFullWindow(centre.id))
                Log.i(TAG, "carousel strip: ${if (c.full) "full screen ended" else "window ${centre.id} ${centre.label} full screen"} (double tap)")
            } else {
                centreTapMs = now
            }
            return
        }
        centreTapMs = 0L
        place(-1, rect)
        if (c.left != null && rect.contains(x, y)) return step(-1)
        place(1, rect)
        if (c.right != null && rect.contains(x, y)) return step(+1)
    }

    /** The carousel one window that way: -1 the left one to the centre, +1 the right one. */
    private fun step(dir: Int) {
        performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
        SpaceSession.send(SpaceCommand.Shortcut(if (dir > 0) KeyShortcut.NEXT_WINDOW else KeyShortcut.PREVIOUS_WINDOW))
        Log.i(TAG, "carousel strip: ${if (dir > 0) "next" else "previous"} window")
    }

    private fun close(card: CarouselCard) {
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        SpaceSession.send(SpaceCommand.Remove(card.id))
        Log.i(TAG, "carousel strip: window ${card.id} ${card.label} closed with a swipe up")
    }

    private fun settleBack() {
        val fromX = slideX
        val fromY = liftY
        if (fromX == 0f && fromY == 0f) return
        settle = ValueAnimator.ofFloat(1f, 0f).apply {
            duration = SETTLE_MS
            addUpdateListener {
                val k = it.animatedValue as Float
                slideX = fromX * k
                liftY = fromY * k
                invalidate()
            }
            start()
        }
    }

    private companion object {
        const val TAG = "FlipSpaces/Trackpad"
        const val POLL_MS = 120L
        const val SETTLE_MS = 180L
        const val DOUBLE_TAP_MS = 350L

        /** How far a full screen card's glow reaches, dp. */
        const val GLOW_DP = 10f

        /** A swipe to the left brings the next window (the one on the right) to the centre; false flips it. */
        const val SWIPE_LEFT_IS_NEXT = true
    }
}
