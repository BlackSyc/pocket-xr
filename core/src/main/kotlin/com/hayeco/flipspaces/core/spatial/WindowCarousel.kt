package com.hayeco.flipspaces.core.spatial

import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.exp
import kotlin.math.tan

/**
 * Fork: every window sits in one carousel. One window is centred in the middle of the view; the others stand left and
 * right of it, flat in the same plane, in the order they were opened, so on the 32:9 wide screen its neighbours peek
 * in at the sides. A head flick ([HeadFlick]) or Ctrl+Alt+Left/Right turns the carousel one window that way.
 *
 * Every window has the same fixed size: 16:9, [HEIGHT_SHARE] of the view's height (measured on the flat canvas, so by
 * tangent, not by angle), flat in one plane [PanelLimits.DEFAULT_DISTANCE] in front. Nothing else moves or resizes a window: the Space
 * lays them out again from this every frame.
 *
 * Windows slide between places: each has a shown slot that eases to its slot ([advance]). Slot 0 is the centre, -1 the
 * first window on the left, +1 the first on the right; with an even count the extra one goes left, so the window
 * that was centred before a new one opened is always on its left.
 */
class WindowCarousel {
    private val order = ArrayList<Int>()
    private val shown = HashMap<Int, Float>()

    /** The centred window, null with none. */
    var centreId: Int? = null
        private set

    /**
     * The window full screen ([toggleFull]): the largest 16:9 window the view holds, alone, in the middle. Any window, not
     * only the centred one: a side window slides to the middle for it and back to its own place after, and the carousel's
     * order and centre stay as they were. Null for none. Turning the carousel, or that window going, puts it back.
     */
    var fullId: Int? = null
        private set

    /** Window [id] full screen, or (full screen already) back to its place. False when [id] is not in the carousel. */
    fun toggleFull(id: Int): Boolean {
        if (id !in order) return false
        fullId = if (fullId == id) null else id
        retarget()
        return true
    }

    /** Ends full screen, if a window is. */
    fun endFull() {
        if (fullId == null) return
        fullId = null
        retarget()
    }

    /** Where window [id] is shown now: the middle while it is full screen, else its slot. */
    private fun place(id: Int): Int? = if (id == fullId) 0 else slot(id)

    /** True for a window the Space does not show now: every one but the full screen window while there is one. */
    fun hidden(id: Int): Boolean {
        val full = fullId ?: return false
        return id != full
    }

    /** The windows in carousel order (left to right round the ring, from wherever the list starts). */
    val ids: List<Int> get() = order

    /** The window in [slot] now (0 centre, -1 the first on the left, +1 the first on the right), or null with none there. */
    fun idAt(slot: Int): Int? = order.firstOrNull { slot(it) == slot }

    /** The slot of [id] now (0 centre, negative left), or null when it is not in the carousel. */
    fun slot(id: Int): Int? {
        val i = order.indexOf(id)
        val c = order.indexOf(centreId)
        if (i < 0 || c < 0) return null
        return slotOf(i, c, order.size)
    }

    /**
     * The carousel against [panels]: a window gone leaves it (the one on its right takes the centre if it was centred),
     * and a new one goes in just right of the centre and takes it. The first time it sees windows (a Space opened again
     * with windows saved) they keep the order they stand in round [anchorYawDeg], the nearest to it centred. True when
     * anything changed.
     */
    fun sync(panels: List<SpacePanel>, anchorYawDeg: Float): Boolean {
        val present = panels.map { it.id }
        if (order.isEmpty() && centreId == null) {
            if (present.isEmpty()) return false
            val sorted = panels.sortedBy { wrapDegrees(it.yawDeg - anchorYawDeg) }
            order += sorted.map { it.id }
            centreId = panels.minByOrNull { abs(wrapDegrees(it.yawDeg - anchorYawDeg)) }?.id
            shown.clear()
            for (id in order) shown[id] = slot(id)!!.toFloat()
            return true
        }
        val presentSet = present.toHashSet()
        var changed = false
        val gone = order.filter { it !in presentSet }
        if (gone.isNotEmpty()) {
            val centre = centreId
            if (centre != null && centre in gone) {
                // The next window to the right that stays, round the ring; else none.
                val c = order.indexOf(centre)
                centreId = (1 until order.size).map { order[(c + it) % order.size] }.firstOrNull { it in presentSet }
            }
            order.removeAll(gone.toSet())
            gone.forEach { shown.remove(it) }
            changed = true
        }
        for (id in present) {
            if (id in order) continue
            val c = order.indexOf(centreId)
            order.add(if (c < 0) order.size else c + 1, id)
            centreId = id
            shown[id] = 0f
            changed = true
        }
        if (centreId == null && order.isNotEmpty()) {
            centreId = order.first()
            changed = true
        }
        if (fullId != null && fullId !in order) fullId = null
        if (changed) retarget()
        return changed
    }

    /** Turns the carousel so the window [dir] (-1 left, +1 right) of the centred one is centred. Returns its id. */
    fun step(dir: Int): Int? {
        if (order.isEmpty() || dir == 0) return null
        val c = order.indexOf(centreId).coerceAtLeast(0)
        val n = order.size
        centreId = order[((c + dir) % n + n) % n]
        fullId = null
        retarget()
        return centreId
    }

    /**
     * Window [id] one place [dir] (-1 left, +1 right) along the carousel's order: it swaps places with its neighbour
     * there, both sliding, and every place keeps its spot, so the window that comes into the middle place is the centred
     * one now (Move left on the centred window centres the one that was on its left). Round the ring at the ends. False
     * when it is not here.
     */
    fun move(id: Int, dir: Int): Boolean {
        val i = order.indexOf(id)
        val n = order.size
        if (i < 0 || n < 2 || dir == 0) return false
        val c = order.indexOf(centreId)
        val j = ((i + dir) % n + n) % n
        order[i] = order[j]
        order[j] = id
        if (c >= 0) centreId = order[c]
        retarget()
        return true
    }

    /** Centres window [id] (brought back from the launcher, picked with the keyboard). False when it is not here. */
    fun centre(id: Int): Boolean {
        if (id !in order) return false
        if (centreId != id) {
            centreId = id
            fullId = null
            retarget()
        }
        return true
    }

    /** Moves every window's shown slot toward its slot over [dtMs]. True while any is still sliding. */
    fun advance(dtMs: Float): Boolean {
        val k = if (dtMs > 0f) 1f - exp(-dtMs / SLIDE_TAU_MS) else 0f
        var moving = false
        for (id in order) {
            val target = place(id)?.toFloat() ?: continue
            val now = shown[id] ?: target
            var next = now + (target - now) * k
            if (abs(target - next) < SETTLED) next = target else moving = true
            shown[id] = next
        }
        return moving
    }

    /** True while a window is still sliding. */
    val moving: Boolean get() = order.any { id -> place(id)?.let { abs((shown[id] ?: it.toFloat()) - it) >= SETTLED } ?: false }

    /**
     * [layout] with every carousel window in its shown place round [anchorYawDeg], [anchorPitchDeg] for a view
     * [viewHDeg] high. All the windows stand flat in one plane [PanelLimits.DEFAULT_DISTANCE] in front, facing straight
     * back along the anchor, side by side; none is turned toward the user, so they look like flat screens on the canvas
     * and never overlap. Each is the same size in metres; one further out along the plane is further away, so its
     * angles are a little smaller, but its display keeps the centre window's pixels and app size, so sliding never lays
     * an app out again.
     */
    fun arrange(layout: SpaceLayout, anchorYawDeg: Float, anchorPitchDeg: Float, viewHDeg: Float, viewWDeg: Float = viewHDeg * ASPECT): SpaceLayout {
        if (order.isEmpty()) return if (layout.wrap == null) layout else layout.copy(wrap = null)
        val d = PanelLimits.DEFAULT_DISTANCE
        val h = heightDeg(viewHDeg)
        val w = widthDeg(h)
        val widthM = 2f * d * tan(w / 2f * DEG)
        val heightM = 2f * d * tan(h / 2f * DEG)
        val stepM = widthM + 2f * d * tan(GAP_DEG / 2f * DEG)
        val ahead = Vec3.direction(anchorYawDeg, anchorPitchDeg)
        val side = (ahead cross Vec3.UP).let { if (it.length < 1e-6f) Vec3.RIGHT else it.normalized() }
        val first = layout.panels.firstOrNull() ?: return layout
        val (appW, appH) = PanelDisplaySize.naturalDp(first.copy(widthDeg = w, heightDeg = h))
        // The full screen window: the largest 16:9 that fits the view, [FULL_SHARE] of its height (by tangent, clear of the
        // view's faded edges), and no wider than the view; the others move out past it, and the Space hides them ([hidden]).
        val full = fullId?.takeIf { it in order }
        val viewTanH = FULL_SHARE * tan(viewHDeg.coerceIn(5f, 170f) / 2f * DEG)
        val viewTanW = FULL_SHARE * tan(viewWDeg.coerceIn(5f, 170f) / 2f * DEG)
        val fullTanH = minOf(viewTanH, viewTanW / ASPECT)
        val fullH = 2f * atan(fullTanH) / DEG
        val fullW = 2f * atan(fullTanH * ASPECT) / DEG
        val fullWidthM = 2f * d * tan(fullW / 2f * DEG)
        val fullHeightM = 2f * d * tan(fullH / 2f * DEG)
        val (fullAppW, fullAppH) = PanelDisplaySize.naturalDp(first.copy(widthDeg = fullW, heightDeg = fullH))
        val push = if (full != null) (fullWidthM - widthM) / 2f + 2f * d * tan(GAP_DEG / 2f * DEG) else 0f
        val panels = layout.panels.map { p ->
            val target = place(p.id) ?: return@map p
            val s = shown[p.id] ?: target.toFloat()
            val isFull = p.id == full
            val c = ahead * d + side * (s * stepM + push * s.coerceIn(-1f, 1f))
            val dist = c.length
            val a = Angles.of(c)
            val wM = if (isFull) fullWidthM else widthM
            val hM = if (isFull) fullHeightM else heightM
            p.copy(
                yawDeg = wrapDegrees(a.yawDeg),
                pitchDeg = a.pitchDeg,
                distanceM = dist,
                widthDeg = 2f * atan(wM / (2f * dist)) / DEG,
                heightDeg = 2f * atan(hM / (2f * dist)) / DEG,
                curve = 0f,
                appWidthDp = if (isFull) fullAppW else appW,
                appHeightDp = if (isFull) fullAppH else appH,
                displayAreaDeg2 = if (isFull) fullW * fullH else w * h,
                faceYawDeg = anchorYawDeg,
                facePitchDeg = anchorPitchDeg,
            )
        }
        return layout.copy(panels = panels, wrap = null)
    }

    /** After the centre or the windows changed: a window whose slot jumped across the ring comes in from that side. */
    private fun retarget() {
        val n = order.size
        for (id in order) {
            val target = place(id)!!.toFloat()
            var s = shown[id] ?: target
            if (abs(target - s) > n / 2f) s += n * if (target > s) 1f else -1f
            shown[id] = s
        }
    }

    companion object {
        /**
         * The carousel and its fixed windows are on. The app turns it on at start (FlipSpacesApp); off, as in core's own
         * tests, is Pocket XR's own free windows.
         */
        @Volatile var enabled: Boolean = false

        /**
         * Glasses that hold the picture in the room themselves (the XREAL One series: anchored in widescreen, and Anchor or
         * Follow from their own menu otherwise). On them the Space is drawn fixed in front of the glasses in every view, as
         * in widescreen, so their own Anchor or Follow is what the user sees; Pocket XR's head tracking only reads flicks.
         */
        fun glassesHold(model: GlassesModel?): Boolean =
            model == GlassesModel.ONE || model == GlassesModel.ONE_PRO || model == GlassesModel.ONE_PRO_PLUS || model == GlassesModel.ONE_S

        /** Spatial Mouse draws a laser from the phone to the cursor; the launcher's Laser button switches it, saved (SpaceStore.laser). */
        @Volatile var laserEnabled: Boolean = true

        /** Head flicks turn the carousel; the launcher's Flick button switches it, saved (SpaceStore.headFlick). */
        @Volatile var flickEnabled: Boolean = true

        /** A window's height, a share of the view's. */
        const val HEIGHT_SHARE = 0.6f

        /** A full screen window's share of the view's height, by tangent: clear of the glasses' faded edges. */
        const val FULL_SHARE = 0.9f

        /** A window's shape, width over height. */
        const val ASPECT = 16f / 9f

        /** The space between two windows, degrees as seen at the centre's distance. */
        const val GAP_DEG = 1.5f

        /** How fast a window slides to its place: the time constant of its ease, ms (about 0.25 s to settle). */
        const val SLIDE_TAU_MS = 55f

        /** Close enough to its slot to stop, in slots. */
        const val SETTLED = 0.002f

        /** A window's height in degrees for a view [viewHDeg] high. */
        fun heightDeg(viewHDeg: Float): Float {
            val half = (viewHDeg.coerceIn(5f, 170f) / 2f) * DEG
            return 2f * atan(HEIGHT_SHARE * tan(half)) / DEG
        }

        /** A window's width in degrees for its height [hDeg], 16:9 in metres. */
        fun widthDeg(hDeg: Float): Float = 2f * atan(ASPECT * tan(hDeg / 2f * DEG)) / DEG

        /** The slot of the window at [i] with the centre at [c] among [n]: 0, then right +1, left -1, ...; the extra one left. */
        fun slotOf(i: Int, c: Int, n: Int): Int {
            if (n <= 0) return 0
            var k = ((i - c) % n + n) % n
            if (k > (n - 1) / 2) k -= n
            return k
        }

    }
}
