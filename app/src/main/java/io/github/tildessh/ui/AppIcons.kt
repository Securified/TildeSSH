package io.github.tildessh.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

private const val SHIELD = "M12,2L4,5v6.09c0,5.05 3.41,9.76 8,10.91c4.59,-1.15 8,-5.86 8,-10.91V5L12,2z" +
    "M18,11.09c0,4 -2.55,7.7 -6,8.83c-3.45,-1.13 -6,-4.82 -6,-8.83v-4.7l6,-2.25l6,2.25V11.09z"

/** Icons missing from material-icons-core (paths from Material Icons, Apache-2.0). The extended set is several MB. */
internal object AppIcons {
    val Server = icon(
        "M20,13H4c-0.55,0 -1,0.45 -1,1v6c0,0.55 0.45,1 1,1h16c0.55,0 1,-0.45 1,-1v-6c0,-0.55 -0.45,-1 -1,-1z" +
            "M7,19c-1.1,0 -2,-0.9 -2,-2s0.9,-2 2,-2 2,0.9 2,2 -0.9,2 -2,2z" +
            "M20,3H4c-0.55,0 -1,0.45 -1,1v6c0,0.55 0.45,1 1,1h16c0.55,0 1,-0.45 1,-1V4c0,-0.55 -0.45,-1 -1,-1z" +
            "M7,9c-1.1,0 -2,-0.9 -2,-2s0.9,-2 2,-2 2,0.9 2,2 -0.9,2 -2,2z",
    )

    val Label = icon(
        "M17.63,5.84C17.27,5.33 16.67,5 16,5L5,5.01C3.9,5.01 3,5.9 3,7v10c0,1.1 0.9,1.99 2,1.99L16,19" +
            "c0.67,0 1.27,-0.33 1.63,-0.84L22,12l-4.37,-6.16z",
    )

    val Folder = icon(
        "M10,4H4c-1.1,0 -1.99,0.9 -1.99,2L2,18c0,1.1 0.9,2 2,2h16c1.1,0 2,-0.9 2,-2V8c0,-1.1 -0.9,-2 -2,-2h-8l-2,-2z",
    )

    val Key = icon(
        "M12.65,10C11.83,7.67 9.61,6 7,6c-3.31,0 -6,2.69 -6,6s2.69,6 6,6c2.61,0 4.83,-1.67 5.65,-4H17v4h4v-4h2v-4H12.65z" +
            "M7,14c-1.1,0 -2,-0.9 -2,-2s0.9,-2 2,-2 2,0.9 2,2 -0.9,2 -2,2z",
    )

    val Password = icon(
        "M2,17h20v2H2V17z" +
            "M3.15,12.95L4,11.47l0.85,1.48 1.3,-0.75L5.3,10.72H7v-1.5H5.3l0.85,-1.47L4.85,7" +
            " 4,8.47 3.15,7l-1.3,0.75L2.7,9.22H1v1.5h1.7L1.85,12.2z" +
            "M9.85,12.2l1.3,0.75L12,11.47l0.85,1.48 1.3,-0.75 -0.85,-1.48H15v-1.5h-1.7l0.85,-1.47L12.85,7" +
            " 12,8.47 11.15,7l-1.3,0.75 0.85,1.47H9v1.5h1.7z" +
            "M23,9.22h-1.7l0.85,-1.47L20.85,7" +
            " 20,8.47 19.15,7l-1.3,0.75 0.85,1.47H17v1.5h1.7l-0.85,1.48 1.3,0.75L20,11.47l0.85,1.48 1.3,-0.75 -0.85,-1.48H23z",
    )

    val Snippets = icon(
        "M9.4,16.6L4.8,12l4.6,-4.6L8,6l-6,6 6,6 1.4,-1.4z" +
            "M14.6,16.6l4.6,-4.6 -4.6,-4.6L16,6l6,6 -6,6 -1.4,-1.4z",
    )

    val ArrowPad = icon(
        "M10,9h4V6h3l-5,-5 -5,5h3v3zM9,10H6V7l-5,5 5,5v-3h3v-4zM23,12l-5,-5v3h-3v4h3v3l5,-5zM14,15h-4v3H7l5,5 5,-5h-3v-3z",
    )

    val Keyboard = icon(
        "M20,5H4c-1.1,0 -1.99,0.9 -1.99,2L2,17c0,1.1 0.9,2 2,2h16c1.1,0 2,-0.9 2,-2V7c0,-1.1 -0.9,-2 -2,-2z" +
            "M11,8h2v2h-2V8zM11,11h2v2h-2v-2zM8,8h2v2H8V8zM8,11h2v2H8v-2zM7,13H5v-2h2v2zM7,10H5V8h2v2z" +
            "M16,17H8v-2h8v2zM16,13h-2v-2h2v2zM16,10h-2V8h2v2zM19,13h-2v-2h2v2zM19,10h-2V8h2v2z",
    )

    val KeyboardHide = icon(
        "M20,3H4c-1.1,0 -1.99,0.9 -1.99,2L2,15c0,1.1 0.9,2 2,2h16c1.1,0 2,-0.9 2,-2V5c0,-1.1 -0.9,-2 -2,-2z" +
            "M11,6h2v2h-2V6zM11,9h2v2h-2V9zM8,6h2v2H8V6zM8,9h2v2H8V9zM7,11H5V9h2v2zM7,8H5V6h2v2z" +
            "M16,15H8v-2h8v2zM16,11h-2V9h2v2zM16,8h-2V6h2v2zM19,11h-2V9h2v2zM19,8h-2V6h2v2zM12,23l4,-4H8l4,4z",
    )

    val Sort = icon("M3,18h6v-2H3v2zM3,6v2h18V6H3zM3,13h12v-2H3v2z", autoMirror = true)

    /** Material's outlined "gpp_good". */
    val ShieldCheck = icon("${SHIELD}M8.82,10.59L7.4,12l3.54,3.54l5.66,-5.66l-1.41,-1.41l-4.24,4.24L8.82,10.59z")

    /** Material's outlined "gpp_maybe". */
    val ShieldWarning = icon("${SHIELD}M11,14h2v2h-2V14zM11,7h2v5h-2V7z")

    private fun icon(path: String, autoMirror: Boolean = false) = ImageVector.Builder(
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
        autoMirror = autoMirror,
    ).addPath(pathData = addPathNodes(path), fill = SolidColor(Color.Black)).build()
}
