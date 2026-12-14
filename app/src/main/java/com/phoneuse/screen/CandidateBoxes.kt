package com.phoneuse.screen

/**
 * Set-of-mark fallback boxes for a screen whose element tree cannot say what to tap.
 *
 * The app already numbers every actionable element it can list ([TreeCompressor]); this is for the screens where that
 * list is nearly empty or useless: a web view that exposes one giant clickable node, a game or a canvas that draws its
 * own buttons, an app whose controls are images. When a tap has changed nothing twice in a row, or the tree has almost
 * no labelled control, the executor adds these boxes to the step's answer (numbered regions with the pixel point to
 * tap) and takes the screenshot with the pixel grid, so the model can act on a place it can see instead of an element
 * it cannot name.
 *
 * Pure geometry on the compressed screen, so it is tested on the JVM; the picture itself is the app's existing grid
 * capture ([GridLines]).
 */
object CandidateBoxes {
    /** How many taps in a row may change nothing before the boxes are added as a way out. */
    const val UNCHANGED_TRIGGER = 2

    /** A tree with at most this many labelled actionable controls is "poor": the model has almost nothing to name. */
    const val POOR_LABELS = 3

    /** Most boxes added to one answer; past this they hide the screen they label. */
    const val MAX_BOXES = 24

    /** The first words of the block a step's answer carries, so a note can be put before it and an old screen cut. */
    const val MARK = "[Candidate boxes]"

    /** The grid a poor tree is cut into: columns and rows. */
    const val COLUMNS = 4
    const val ROWS = 8

    private const val MAX_LABEL = 28

    /** A tap region: [index] is its C-number, [label] the text found in it (may be blank). */
    data class Box(
        val index: Int,
        val label: String,
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int,
    ) {
        val x: Int get() = (left + right) / 2
        val y: Int get() = (top + bottom) / 2
        val name: String get() = "C$index"

        /** Whether a tap at [x], [y] lands on this box, with [slack] pixels of give for a thumb-sized guess. */
        fun contains(x: Int, y: Int, slack: Int = SLACK): Boolean =
            x >= left - slack && x <= right + slack && y >= top - slack && y <= bottom + slack
    }

    /** A point within this many pixels of a box counts as that box: a model aimed at the middle, not at a pixel. */
    const val SLACK = 10

    /**
     * Whether the fallback is due: the last [unchangedStreak] taps did nothing, or the tree lists so few labelled
     * controls that naming one is a guess. Never on a withheld screen (the boxes would be built from nothing).
     */
    fun needed(screen: CompressedScreen?, unchangedStreak: Int, poorLabels: Int = POOR_LABELS): Boolean {
        screen ?: return false
        if (screen.captureBlocked || screen.elements.isEmpty()) return false
        if (unchangedStreak >= UNCHANGED_TRIGGER) return true
        if (labelled(screen) <= poorLabels && screen.elements.size >= 6) return true
        // A web view, a canvas or a game that exposes one giant clickable node (v0.0.55): the list cannot say where
        // inside it to tap, so the boxes are the way to aim before a first blind guess, not after two misses.
        return dominant(screen)
    }

    /**
     * Whether one element covers most of the screen, which is what a tree-blind page looks like: a web view or a
     * canvas that exposes the whole page as one clickable node.
     *
     * v0.0.56: only on a tree that cannot be aimed at. In v0.0.55 any screen with one large container counted as this
     * — and nearly every screen has one (a list, a scaffold, a scroll view) — so every step of every run carried an
     * extra gridded screenshot and a candidate-box list: slower steps, bigger prompts, and nothing gained where the
     * tree already names the controls.
     */
    fun dominant(screen: CompressedScreen): Boolean {
        if (labelled(screen) > POOR_LABELS) return false
        val area = screen.displayWidth.toLong() * screen.displayHeight.toLong()
        if (area <= 0) return false
        return screen.elements.values.any { n ->
            val b = n.bounds
            n.isActionable && (b.right - b.left).toLong() * (b.bottom - b.top).toLong() >= area * DOMINANT_SHARE
        }
    }

    /** Share of the screen one element must cover to be "the whole page". */
    const val DOMINANT_SHARE = 0.6

    /** Labelled actionable controls: what the model can already act on by number. */
    fun labelled(screen: CompressedScreen): Int = screen.elements.entries.count { (i, n) ->
        n.isActionable && !labelOf(screen, i).isNullOrBlank()
    }

    /**
     * The boxes: the unlabelled actionable controls first (they are the ones the list cannot name), then the cells of
     * a [COLUMNS] x [ROWS] grid over the content area that hold something (text, a picture-like region) and are not
     * already covered by a labelled control. In reading order, at most [max].
     */
    fun of(screen: CompressedScreen, max: Int = MAX_BOXES): List<Box> {
        if (screen.captureBlocked || screen.elements.isEmpty()) return emptyList()
        val boxes = ArrayList<Box>()
        val covered = ArrayList<Bounds>()
        // The controls the model cannot name: act on their place.
        for ((i, node) in screen.elements) {
            if (!node.isActionable || !labelOf(screen, i).isNullOrBlank()) continue
            val b = (node.uncovered ?: node.bounds).clippedTo(screen.displayWidth, screen.displayHeight)
            if (b.isEmpty) continue
            boxes += Box(boxes.size + 1, "", b.left, b.top, b.right, b.bottom)
            covered += b
            if (boxes.size >= max) return boxes
        }
        // The grid: every cell that holds a node worth touching and is not under a labelled control.
        val labelledBounds = screen.elements.entries
            .filter { (i, n) -> n.isActionable && !labelOf(screen, i).isNullOrBlank() }
            .map { (_, n) -> (n.uncovered ?: n.bounds).clippedTo(screen.displayWidth, screen.displayHeight) }
        val cellW = maxOf(1, screen.displayWidth / COLUMNS)
        val cellH = maxOf(1, screen.displayHeight / ROWS)
        for (r in 0 until ROWS) {
            for (c in 0 until COLUMNS) {
                val cell = Bounds(c * cellW, r * cellH, minOf((c + 1) * cellW, screen.displayWidth), minOf((r + 1) * cellH, screen.displayHeight))
                if (cell.isEmpty) continue
                if (labelledBounds.any { it.containsPoint(cell.centerX, cell.centerY) }) continue
                val here = screen.elements.entries
                    .filter { (_, n) -> !n.covered && (n.uncovered ?: n.bounds).intersects(cell) }
                    .map { (i, _) -> labelOf(screen, i).orEmpty() }
                    .firstOrNull { it.isNotBlank() }
                if (here == null) continue
                if (covered.any { it.containsPoint(cell.centerX, cell.centerY) }) continue
                boxes += Box(boxes.size + 1, here, cell.left, cell.top, cell.right, cell.bottom)
                covered += cell
                if (boxes.size >= max) return boxes
            }
        }
        return boxes
    }

    /**
     * The block added to a step's answer; null when there is nothing to show. [withGrid] false (the user turned
     * screenshots off) leaves out the mention of the pixel grid: the points are what the model acts on then.
     */
    fun note(screen: CompressedScreen?, boxes: List<Box>, withGrid: Boolean = true): String? {
        if (screen == null || boxes.isEmpty()) return null
        return buildString {
            append(MARK).append(" This screen lists almost no labelled control")
            if (boxes.size > 0) append(", so its likely tap regions are numbered here")
            append(": tap one by x and y, the centre of its box.\n")
            for (b in boxes) {
                append(b.name).append(" (").append(b.x).append(", ").append(b.y).append(')')
                if (b.label.isNotBlank()) append(" \"").append(b.label.take(MAX_LABEL)).append('"')
                append('\n')
            }
            if (withGrid) append("The picture of this step carries the pixel grid too. ")
            append("The element numbers above are still the ones to use where a label exists.")
        }
    }

    private fun labelOf(screen: CompressedScreen, index: Int): String? =
        screen.fullLabels[index]?.takeIf { it.isNotBlank() } ?: screen.labels[index]?.takeIf { it.isNotBlank() }
}
