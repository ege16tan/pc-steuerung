package com.example.pcsteuerung

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/**
 * Wahr, wenn die experimentelle Polygon-Optik aktiv ist (PaletteMode.POLYGON).
 * Wird in MainActivity um den App-Inhalt gesetzt; Karten fragen den Wert fuer
 * ihre feine Umrandung ab.
 */
val LocalPolygonUi = compositionLocalOf { false }

/**
 * Gemeinsame Design-Tokens der UI-Politur: drei Radien und drei Abstaende.
 * Gilt fuer alle Paletten (Polygon, Material You, One UI), damit Startseite,
 * Einstellungen und Detailkarten dieselbe ruhige Geometrie teilen.
 */
internal object UiTokens {
    /** Grosse Flaechen: Home-Tiles und Hero-Panel. */
    val RadiusLarge = 24.dp
    /** Standardflaechen: Einstellungszeilen, -gruppen, Detailkarten, Such-Pill. */
    val RadiusStandard = 16.dp
    /** Kleine Flaechen und Eingaben. */
    val RadiusSmall = 12.dp
    /** Zeilenabstand innerhalb einer Gruppe. */
    val GapCompact = 6.dp
    /** Kachelraster und kompakte Abstaende. */
    val GapRegular = 10.dp
    /** Gruppenabstand und Rand des Kachelrasters. */
    val GapMedium = 16.dp
}

/**
 * Statischer Polygon-Hintergrund: tiefer Navy-Verlauf (hell: Blau-Verlauf)
 * mit einem deterministischen Low-Poly-Muster aus dezenten Dreiecken.
 *
 * Als erstes Kind in einen Box-Container legen; fuellt die verfuegbare Flaeche
 * und nimmt keine Eingaben an. Verlauf, Dreieckspfade und Linien werden in
 * [drawWithCache] einmal je Groesse/Theme aufgebaut; der Draw selbst zeichnet
 * nur noch die gecachten Pfade (keine Allokationen, keine Animation).
 */
@Composable
fun PolygonBackground(modifier: Modifier = Modifier, dark: Boolean = true) {
    Spacer(
        modifier = modifier
            .fillMaxSize()
            .drawWithCache {
                val w = size.width
                val h = size.height
                val gradient = if (dark) {
                    Brush.linearGradient(
                        colorStops = arrayOf(
                            0f to Color(0xFF060A13),
                            0.55f to Color(0xFF0C1630),
                            1f to Color(0xFF081020),
                        ),
                        start = Offset.Zero,
                        end = Offset(w, h),
                    )
                } else {
                    Brush.linearGradient(
                        colorStops = arrayOf(
                            0f to Color(0xFFF4F8FF),
                            0.55f to Color(0xFFE4EEFF),
                            1f to Color(0xFFEEF3FF),
                        ),
                        start = Offset.Zero,
                        end = Offset(w, h),
                    )
                }
                val mesh = buildPolygonMesh(w, h, dark)
                val lineColor = if (dark) {
                    Color(0xFF9CC4FF).copy(alpha = 0.14f)
                } else {
                    Color(0xFF3B82F6).copy(alpha = 0.08f)
                }
                val stroke = Stroke(width = 0.8.dp.toPx())
                onDrawBehind {
                    drawRect(brush = gradient)
                    mesh.layers.forEach { layer -> drawPath(layer.path, layer.color) }
                    drawPath(mesh.lines, lineColor, style = stroke)
                }
            },
    )
}

/**
 * Feine helle Umrandung fuer Polygon-Karten. Ausserhalb der Polygon-Palette
 * unveraendert; im hellen Theme (helle Hintergrundfarbe) dunklere Kontur.
 * [highlighted] ist dem Hero-Panel vorbehalten: kraeftigere blaue Kontur
 * (1.5dp, primary 85 %), waehrend normale Karten nur 1dp hell umrandet sind.
 */
@Composable
fun Modifier.polygonCard(shape: Shape, highlighted: Boolean = false): Modifier {
    if (!LocalPolygonUi.current) return this
    val colors = MaterialTheme.colorScheme
    val dark = colors.background.luminance() < 0.5f
    val borderColor = when {
        highlighted -> colors.primary.copy(alpha = 0.65f)
        dark -> Color.White.copy(alpha = 0.16f)
        else -> colors.outline.copy(alpha = 0.35f)
    }
    val borderWidth = if (highlighted) 1.5.dp else 1.dp
    return border(borderWidth, borderColor, shape)
}

private class PolygonLayer(val path: Path, val color: Color)

private class PolygonMesh(val layers: List<PolygonLayer>, val lines: Path)

/** Deterministischer 24-Bit-Hash (kein Random, gleiches Muster auf jedem Geraet). */
private fun polygonHash(seed: Int): Float {
    var x = seed * 0x45D9F3B
    x = (x xor (x ushr 16)) * 0x45D9F3B
    x = x xor (x ushr 16)
    return ((x ushr 8) and 0xFFFFFF).toFloat() / 16777215f
}

/**
 * Baut das Low-Poly-Netz fuer eine Flaeche: leicht verzerrtes Gitter
 * (4 Spalten, 4-7 Zeilen je Seitenverhaeltnis) mit 32-56 Dreiecken.
 * Wird nur aus [drawWithCache] aufgerufen, also einmal je Groesse/Theme.
 */
private fun buildPolygonMesh(width: Float, height: Float, dark: Boolean): PolygonMesh {
    val linePath = Path()
    if (width <= 0f || height <= 0f) return PolygonMesh(emptyList(), linePath)

    val cols = 4
    val rows = (4f * height / width).roundToInt().coerceIn(4, 7)
    val cellW = width / cols
    val cellH = height / rows
    val vertexCount = (cols + 1) * (rows + 1)
    val xs = FloatArray(vertexCount)
    val ys = FloatArray(vertexCount)
    for (r in 0..rows) {
        for (c in 0..cols) {
            val i = r * (cols + 1) + c
            val jx = if (c in 1 until cols) {
                (polygonHash(r * 97 + c * 13 + 1) - 0.5f) * cellW * 0.55f
            } else {
                0f
            }
            val jy = if (r in 1 until rows) {
                (polygonHash(r * 61 + c * 29 + 2) - 0.5f) * cellH * 0.55f
            } else {
                0f
            }
            xs[i] = c * cellW + jx
            ys[i] = r * cellH + jy
        }
    }

    val fillColors = if (dark) {
        listOf(Color(0xFF3B82F6), Color(0xFF6366F1), Color(0xFF22D3EE))
    } else {
        listOf(Color(0xFF2563EB), Color(0xFF4F46E5), Color(0xFF0EA5E9))
    }
    val fillAlphas = if (dark) floatArrayOf(0.045f, 0.075f, 0.11f) else floatArrayOf(0.025f, 0.045f, 0.07f)
    val bucketCount = fillColors.size * fillAlphas.size
    val fillPaths = Array(bucketCount) { Path() }
    val used = BooleanArray(bucketCount)
    val seenEdges = HashSet<Long>()
    var triangleIndex = 0

    fun addEdge(i: Int, j: Int) {
        val lo = minOf(i, j)
        val hi = maxOf(i, j)
        val key = (lo.toLong() shl 32) or hi.toLong()
        if (seenEdges.add(key)) {
            linePath.moveTo(xs[lo], ys[lo])
            linePath.lineTo(xs[hi], ys[hi])
        }
    }

    fun addTriangle(i1: Int, i2: Int, i3: Int) {
        val colorIndex = (polygonHash(triangleIndex * 7 + 101) * fillColors.size)
            .toInt().coerceIn(0, fillColors.size - 1)
        val alphaIndex = (polygonHash(triangleIndex * 11 + 211) * fillAlphas.size)
            .toInt().coerceIn(0, fillAlphas.size - 1)
        val bucket = colorIndex * fillAlphas.size + alphaIndex
        val path = fillPaths[bucket]
        path.moveTo(xs[i1], ys[i1])
        path.lineTo(xs[i2], ys[i2])
        path.lineTo(xs[i3], ys[i3])
        path.close()
        used[bucket] = true
        addEdge(i1, i2)
        addEdge(i2, i3)
        addEdge(i3, i1)
        triangleIndex++
    }

    for (r in 0 until rows) {
        for (c in 0 until cols) {
            val a = r * (cols + 1) + c
            val b = a + 1
            val d = a + (cols + 1)
            val e = d + 1
            if (polygonHash(r * 131 + c * 17 + 5) < 0.5f) {
                addTriangle(a, b, e)
                addTriangle(a, e, d)
            } else {
                addTriangle(a, b, d)
                addTriangle(b, e, d)
            }
        }
    }

    val layers = ArrayList<PolygonLayer>(bucketCount)
    for (colorIndex in fillColors.indices) {
        for (alphaIndex in fillAlphas.indices) {
            val bucket = colorIndex * fillAlphas.size + alphaIndex
            if (used[bucket]) {
                layers.add(
                    PolygonLayer(
                        fillPaths[bucket],
                        fillColors[colorIndex].copy(alpha = fillAlphas[alphaIndex]),
                    )
                )
            }
        }
    }
    return PolygonMesh(layers, linePath)
}
