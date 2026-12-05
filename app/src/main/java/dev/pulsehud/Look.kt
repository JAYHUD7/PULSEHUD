package dev.pulsehud

/** User-chosen styling for the pill and the app: accent colour, pill size and pill background. */
object Look {
    class Accent(val name: String, val bright: Int, val base: Int, val soft: Int, val warm: Boolean = false)

    val ACCENTS = listOf(
        Accent("Teal", 0xFF2DD4BF.toInt(), 0xFF14B8A6.toInt(), 0xFF5EEAD4.toInt()),
        Accent("Sky", 0xFF38BDF8.toInt(), 0xFF0EA5E9.toInt(), 0xFF7DD3FC.toInt()),
        Accent("Violet", 0xFFA78BFA.toInt(), 0xFF8B5CF6.toInt(), 0xFFC4B5FD.toInt()),
        Accent("Pink", 0xFFF472B6.toInt(), 0xFFEC4899.toInt(), 0xFFF9A8D4.toInt()),
        Accent("Red", 0xFFF87171.toInt(), 0xFFEF4444.toInt(), 0xFFFCA5A5.toInt(), warm = true),
        Accent("Orange", 0xFFFB923C.toInt(), 0xFFF97316.toInt(), 0xFFFDBA74.toInt(), warm = true),
        Accent("Gold", 0xFFFACC15.toInt(), 0xFFEAB308.toInt(), 0xFFFDE047.toInt(), warm = true),
        Accent("Lime", 0xFFA3E635.toInt(), 0xFF84CC16.toInt(), 0xFFBEF264.toInt()),
        Accent("Green", 0xFF4ADE80.toInt(), 0xFF22C55E.toInt(), 0xFF86EFAC.toInt()),
        Accent("White", 0xFFF1F5F9.toInt(), 0xFF94A3B8.toInt(), 0xFFFFFFFF.toInt()),
    )
    val SIZES = listOf("Small" to 9.5f, "Medium" to 11f, "Large" to 13f)
    val BACKGROUNDS = listOf("Clear" to 0x80, "Dim" to 0xCC, "Solid" to 0xF2)
    val LAYOUTS = listOf("Row", "Stack")
    val SHAPES = listOf("Pill", "Rounded", "Square")
    val OUTLINES = listOf("Glow", "Line", "None")
    val FONTS = listOf("Mono", "Sans")

    @Volatile var accent: Accent = ACCENTS[0]; private set
    @Volatile var textSp = 11f; private set
    @Volatile var pillBg = 0xCC0D1318.toInt(); private set
    /** 0 = one row, 1 = one line per component. */
    @Volatile var layout = 0; private set
    /** 0 = capsule, 1 = rounded, 2 = square. */
    @Volatile var shape = 0; private set
    /** 0 = glow, 1 = line, 2 = none. */
    @Volatile var outline = 0; private set
    /** 0 = monospace, 1 = sans. */
    @Volatile var font = 0; private set
    /** Bumped on every change so long-lived views know to restyle. */
    @Volatile var version = 0; private set

    val bright get() = accent.bright
    val base get() = accent.base
    val soft get() = accent.soft
    /** Status "smooth" dot: the accent, unless the accent could be mistaken for a warning colour. */
    val smooth get() = if (accent.warm) 0xFF4ADE80.toInt() else accent.bright
    /** Dark ink for text and icons that sit on an accent-filled surface. */
    val onAccent get() = mix(accent.base, 0xFF000000.toInt(), 0.82f)

    fun load() {
        accent = ACCENTS[Prefs.accent.coerceIn(0, ACCENTS.lastIndex)]
        textSp = SIZES[Prefs.pillSize.coerceIn(0, SIZES.lastIndex)].second
        pillBg = (BACKGROUNDS[Prefs.pillBg.coerceIn(0, BACKGROUNDS.lastIndex)].second shl 24) or 0x0D1318
        layout = Prefs.pillLayout.coerceIn(0, LAYOUTS.lastIndex)
        shape = Prefs.pillShape.coerceIn(0, SHAPES.lastIndex)
        outline = Prefs.pillOutline.coerceIn(0, OUTLINES.lastIndex)
        font = Prefs.pillFont.coerceIn(0, FONTS.lastIndex)
        version++
    }

    /** [color] with the given alpha (0..255). */
    fun a(color: Int, alpha: Int) = (color and 0x00FFFFFF) or (alpha shl 24)

    private fun mix(c1: Int, c2: Int, t: Float): Int {
        fun ch(s: Int) = (((c1 shr s) and 0xFF) * (1 - t) + ((c2 shr s) and 0xFF) * t).toInt() shl s
        return 0xFF000000.toInt() or ch(16) or ch(8) or ch(0)
    }
}
