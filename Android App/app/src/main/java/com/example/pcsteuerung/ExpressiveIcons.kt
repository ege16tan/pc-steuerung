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

    private fun outline(name: String, data: String): ImageVector = ImageVector.Builder(
        name, 24.dp, 24.dp, 24f, 24f,
    ).addPath(
        pathData = PathParser().parsePathString(data).toNodes(),
        stroke = SolidColor(Color.Black), strokeLineWidth = 1.7f,
        strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
    ).build()
}
