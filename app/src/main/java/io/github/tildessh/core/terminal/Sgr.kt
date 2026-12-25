package io.github.tildessh.core.terminal

/** This style after `CSI params m`. Unknown attributes and colors are skipped. */
internal fun CellStyle.sgr(params: CsiParams): CellStyle {
    var style = this
    var i = 0
    do {
        // Numbers after a colon belong to the one before it.
        var end = i + 1
        while (params.isSub(end)) end++
        when (val p = params[i]) {
            38, 48, 58 -> {
                val color = if (end > i + 1) {
                    colonColor(params, i + 1, end)
                } else {
                    end = i + 2 + when (params[i + 1]) { 5 -> 1; 2 -> 3; else -> 0 }
                    if (end <= params.count) color(params, i + 1, i + 2) else null
                }
                if (color != null) style = when (p) {
                    38 -> style.withForeground(color)
                    48 -> style.withBackground(color)
                    else -> style // underline colors aren't kept
                }
            }
            4 -> style = if (end > i + 1 && params[i + 1] == 0) style.without(CellStyle.UNDERLINE) else style.with(CellStyle.UNDERLINE)
            else -> if (end == i + 1) style = style.simple(p)
        }
        i = end
    } while (i < params.count)
    return style
}

private fun CellStyle.simple(p: Int): CellStyle = when (p) {
    0 -> CellStyle.DEFAULT
    1 -> with(CellStyle.BOLD)
    2 -> with(CellStyle.DIM)
    3 -> with(CellStyle.ITALIC)
    7 -> with(CellStyle.INVERSE)
    8 -> with(CellStyle.HIDDEN)
    9 -> with(CellStyle.STRIKETHROUGH)
    21 -> with(CellStyle.UNDERLINE)
    22 -> without(CellStyle.BOLD or CellStyle.DIM)
    23 -> without(CellStyle.ITALIC)
    24 -> without(CellStyle.UNDERLINE)
    27 -> without(CellStyle.INVERSE)
    28 -> without(CellStyle.HIDDEN)
    29 -> without(CellStyle.STRIKETHROUGH)
    in 30..37 -> withForeground(CellColor.palette(p - 30))
    39 -> withForeground(CellColor.DEFAULT)
    in 40..47 -> withBackground(CellColor.palette(p - 40))
    49 -> withBackground(CellColor.DEFAULT)
    in 90..97 -> withForeground(CellColor.palette(p - 90 + 8))
    in 100..107 -> withBackground(CellColor.palette(p - 100 + 8))
    else -> this
}

/** `5:n`, `2:r:g:b`, or `2::r:g:b`, whose color space is ignored. */
private fun colonColor(params: CsiParams, i: Int, end: Int): CellColor? {
    val numbers = end - i - 1
    return when {
        params[i] == 5 && numbers >= 1 -> color(params, i, i + 1)
        params[i] == 2 && numbers == 3 -> color(params, i, i + 1)
        params[i] == 2 && numbers > 3 -> color(params, i, i + 2)
        else -> null
    }
}

private fun color(params: CsiParams, kind: Int, first: Int): CellColor? {
    val a = params[first]
    val b = params[first + 1]
    val c = params[first + 2]
    return when {
        params[kind] == 5 && a <= 255 -> CellColor.palette(a)
        params[kind] == 2 && maxOf(a, b, c) <= 255 -> CellColor.rgb(a, b, c)
        else -> null
    }
}
