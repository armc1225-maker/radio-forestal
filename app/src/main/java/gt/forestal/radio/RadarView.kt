package gt.forestal.radio

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.view.View
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Radar sin mapa de fondo (funciona sin internet): tú en el centro y los compañeros
 * como puntos, según su GPS. Con la brújula, "arriba" es hacia donde miras.
 */
class RadarView(context: Context) : View(context) {

    class Dot(val label: String, val distance: Float, val bearing: Float, val stale: Boolean)

    private var dots: List<Dot> = emptyList()
    private var heading: Float? = null
    private var headingUp = false
    private var hasFix = false

    private val d = resources.displayMetrics.density

    private fun paint(hex: String, st: Paint.Style = Paint.Style.FILL): Paint {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = Color.parseColor(hex)
        p.style = st
        return p
    }

    private val bgPaint = paint("#12392A")
    private val ringPaint = paint("#3F7D5C", Paint.Style.STROKE).apply { strokeWidth = 1.5f * d }
    private val crossPaint = paint("#285A42", Paint.Style.STROKE).apply { strokeWidth = 1f * d }
    private val scalePaint = paint("#A5D6A7").apply { textSize = 11f * d }
    private val northPaint = paint("#FFB74D").apply {
        textSize = 14f * d
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
    }
    private val dotPaint = paint("#4FC3F7")
    private val stalePaint = paint("#78909C")
    private val labelPaint = paint("#FFFFFF").apply {
        textSize = 12f * d
        textAlign = Paint.Align.CENTER
    }
    private val mePaint = paint("#FFFFFF")
    private val msgPaint = paint("#C8E6C9").apply {
        textSize = 13f * d
        textAlign = Paint.Align.CENTER
    }

    fun update(dots: List<Dot>, heading: Float?, headingUp: Boolean, hasFix: Boolean) {
        this.dots = dots
        this.heading = heading
        this.headingUp = headingUp && heading != null
        this.hasFix = hasFix
        invalidate()
    }

    private fun niceRange(maxDist: Float): Float {
        val steps = floatArrayOf(50f, 100f, 200f, 500f, 1000f, 2000f, 5000f, 10000f, 20000f, 50000f, 100000f)
        val need = maxDist * 1.2f
        for (s in steps) if (s >= need) return s
        return steps.last()
    }

    private fun fmt(m: Float): String =
        if (m < 1000f) "${m.toInt()} m" else String.format(java.util.Locale.US, "%.0f km", m / 1000f)

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val cx = w / 2f
        val cy = h / 2f
        val r = min(w, h) / 2f - 24f * d
        if (r <= 0f) return

        c.drawCircle(cx, cy, r, bgPaint)
        c.drawLine(cx - r, cy, cx + r, cy, crossPaint)
        c.drawLine(cx, cy - r, cx, cy + r, crossPaint)
        c.drawCircle(cx, cy, r, ringPaint)
        c.drawCircle(cx, cy, r / 2f, ringPaint)

        var maxDist = 0f
        for (dot in dots) if (dot.distance > maxDist) maxDist = dot.distance
        val range = niceRange(maxDist)
        c.drawText(fmt(range), cx + 4f * d, cy - r + 14f * d, scalePaint)
        c.drawText(fmt(range / 2f), cx + 4f * d, cy - r / 2f + 14f * d, scalePaint)

        // "arriba" es hacia donde miras (si hay brújula) o el norte
        val rot = if (headingUp) heading ?: 0f else 0f

        // norte
        val nt = Math.toRadians((0f - rot).toDouble())
        val nx = cx + ((r + 12f * d) * sin(nt)).toFloat()
        val ny = cy - ((r + 12f * d) * cos(nt)).toFloat()
        c.drawText("N", nx, ny + 5f * d, northPaint)

        // yo, con una flecha hacia donde miro
        c.save()
        val arrowAngle = if (headingUp) 0f else (heading ?: 0f)
        c.rotate(arrowAngle, cx, cy)
        val arrow = Path().apply {
            moveTo(cx, cy - 11f * d)
            lineTo(cx + 7f * d, cy + 8f * d)
            lineTo(cx, cy + 4f * d)
            lineTo(cx - 7f * d, cy + 8f * d)
            close()
        }
        if (heading != null) c.drawPath(arrow, mePaint) else c.drawCircle(cx, cy, 6f * d, mePaint)
        c.restore()

        // compañeros
        for (dot in dots) {
            val dist = min(dot.distance / range, 1f) * r
            val th = Math.toRadians((dot.bearing - rot).toDouble())
            val x = cx + (dist * sin(th)).toFloat()
            val y = cy - (dist * cos(th)).toFloat()
            c.drawCircle(x, y, 7f * d, if (dot.stale) stalePaint else dotPaint)
            c.drawText(dot.label, x, y - 12f * d, labelPaint)
        }

        val note = when {
            !hasFix -> "Esperando tu GPS… sal a cielo abierto"
            dots.isEmpty() -> "Nadie ha compartido su ubicación todavía"
            else -> null
        }
        if (note != null) c.drawText(note, cx, cy + r / 2f, msgPaint)
    }
}
