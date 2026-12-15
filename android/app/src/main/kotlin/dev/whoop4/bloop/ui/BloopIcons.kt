package dev.whoop4.bloop.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

/** Original stroke icons for the bottom navigation (24×24 viewport). */
object BloopIcons {
    private fun icon(name: String, vararg paths: String): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
            for (p in paths) addPath(
                pathData = PathParser().parsePathString(p).toNodes(),
                stroke = SolidColor(Color.White), strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
            )
        }.build()

    val Home = icon("home", "M4,11 L12,4 L20,11", "M6,10 V20 H18 V10")
    val Recovery = icon("recovery", "M16.5,5.2 A8,8 0 1,1 12,4")
    val Sleep = icon("sleep", "M19,14.5 A8,8 0 1,1 9.5,5 A6.5,6.5 0 0,0 19,14.5 Z")
    val Strain = icon("strain", "M13,3 L5,13 H11 L10,21 L19,10 H13 Z")
    val Live = icon("live", "M3,12 H7 L9.5,6 L14,18 L16.5,12 H21")
    val Back = icon("back", "M15,5 L8,12 L15,19")
    /** Points down; rotated 180° when a section is open. */
    val Chevron = icon("chevron", "M6,9 L12,15 L18,9")
    val Calendar = icon("calendar", "M4,6 H20 V20 H4 Z", "M4,10 H20", "M8,3 V7", "M16,3 V7")
    /** An alarm clock: a face with hands and two bells. */
    val Alarm = icon("alarm", "M12,6 A7,7 0 1,1 11.99,6", "M12,9.5 V13 L14.5,14.5", "M3.5,6.5 L6.5,3.5", "M20.5,6.5 L17.5,3.5")
    /** A lightning bolt: power / effort. */
    val Bolt = icon("bolt", "M13,2 L5,13 H11 L10,22 L19,10 H13 Z")
    val Close = icon("close", "M6,6 L18,18", "M18,6 L6,18")
    val Play = icon("play", "M8,5 L19,12 L8,19 Z")
    val Stop = icon("stop", "M7,7 H17 V17 H7 Z")
    val Plus = icon("plus", "M12,5 V19", "M5,12 H19")
    /** A clock face: something in the past, or a time. */
    val Clock = icon("clock", "M12,3 A9,9 0 1,1 11.99,3", "M12,7 V12 L15.5,14")
    val Edit = icon("edit", "M4,20 H8 L19,9 L15,5 L4,16 Z", "M13,7 L17,11")
    val Trash = icon("trash", "M4,7 H20", "M9,7 V4 H15 V7", "M6,7 L7,20 H17 L18,7")
    val Share = icon("share", "M12,15 V3", "M7,8 L12,3 L17,8", "M5,13 V20 H19 V13")
    val Ruler = icon("ruler", "M3,16 L16,3 L21,8 L8,21 Z", "M8,11 L10,13", "M11,8 L13,10", "M14,5 L16,7")
    val Upload = icon("upload", "M12,20 V8", "M7,13 L12,8 L17,13", "M5,4 H19")
    val Open = icon("open", "M9,5 L16,12 L9,19")
    val Heart = icon("heart", "M12,20 L4.5,12.5 A4.5,4.5 0 0,1 12,6.5 A4.5,4.5 0 0,1 19.5,12.5 Z")
    /** Three sliders: device & app settings. */
    val Settings = icon(
        "settings",
        "M4,6 H20", "M4,12 H20", "M4,18 H20",
        "M9,4 V8", "M15,10 V14", "M7,16 V20",
    )
}
