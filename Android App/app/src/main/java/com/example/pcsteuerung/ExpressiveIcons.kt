package com.example.pcsteuerung

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

internal object ExpressiveIcons {
    val Power = outline("Power", "M12 2V12 M6 5a9 9 0 1 0 12 0")
    val Activity = outline("Activity", "M2 12h5l3-7 4 14 3-7h5")
    val Grid = outline("Grid", "M3 3h7v7H3z M14 3h7v7h-7z M3 14h7v7H3z M14 14h7v7h-7z")
    val Monitor = outline("Monitor", "M2 4h20v14H2z M12 18v4 M7 22h10")
    val Energy = outline("Energy", "M14 2 4 14h7l-1 8 10-12h-7z")
    val Clock = outline("Clock", "M12 22a10 10 0 1 0 0-20 10 10 0 0 0 0 20 M12 6v6l4 2")
    val Download = outline("Download", "M12 3v12l-5-5m5 5 5-5 M4 17v4h16v-4")
    val Key = outline("Key", "M14 13a5 5 0 1 0-3-3L3 18v3h4v-3h3v-2z")
    val Chat = outline("Chat", "M3 4h18v13H9l-6 4z")
    val Game = outline("Game", "M7 6h10q4 0 5 10 0 5-6 0H8q-6 5-6 0 1-10 5-10z M6 11h4m-2-2v4 M16 11h.1 M19 13h.1")
    val Computer = outline("Computer", "M3 4h18v13H3z M8 21h8 M12 17v4")
    val Tune = outline("Tune", "M3 7h4m4 0h10M3 17h10m4 0h4M7 5h4v4H7zM13 15h4v4h-4z")
    val Bell = outline("Bell", "M5 10a7 7 0 0 1 14 0v5l2 2H3l2-2z M10 20q2 3 4 0")
    val Palette = outline("Palette", "M12 2a10 10 0 1 0 0 20c4 0-2-6 3-6 10 0 8-14-3-14ZM7 11h.2M10 7h.2M15 7h.2M18 11h.2")
    val Extension = outline("Extension", "M3 4h6a3 3 0 0 1 6 0h5v6a3 3 0 0 1 0 6v5h-6a3 3 0 0 0-6 0H3v-6a3 3 0 0 0 0-6Z")
    val History = outline("History", "M3 10a9 9 0 1 1 1 7 M3 4v6h6 M13 8v5l4 2")
    val Backup = outline("Backup", "M4 15v5h16v-5 M12 3v12 M7 10l5 5 5-5")
    val Info = outline("Info", "M22 12a10 10 0 1 1-20 0 10 10 0 1 1 20 0 M12 11v6 M12 7v.2")
    val Edit = outline("Edit", "m4 16 13-13 4 4-13 13-5 1z M14 6l4 4")
    val Qr = outline("Qr", "M3 3h7v7H3z M14 3h7v7h-7z M3 14h7v7H3z M14 14h3v3h4v4 M14 20h2 M20 14h.1")
    val Plus = outline("Plus", "M4 12h16 M12 4v16")
    val Next = outline("Next", "m9 6 6 6-6 6")
    val External = outline("External", "M14 4h6v6 M20 4 10 14 M18 14v6H4V6h6")

    private fun outline(name: String, data: String): ImageVector = ImageVector.Builder(
        name, 24.dp, 24.dp, 24f, 24f,
    ).addPath(
        pathData = PathParser().parsePathString(data).toNodes(),
        stroke = SolidColor(Color.Black), strokeLineWidth = 1.7f,
        strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
    ).build()
}
