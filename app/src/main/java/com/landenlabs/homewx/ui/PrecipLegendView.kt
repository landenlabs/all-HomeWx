// ----------------------------------------------------------------------
// Copyright (c) 2026 LanDen Labs - Dennis Lang
// https://landenlabs.com
// ----------------------------------------------------------------------

package com.landenlabs.homewx.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import kotlin.math.roundToInt

// Server palettes for [PrecipLegend], file-level because an enum's entries initialize before
// its companion object.
/** pyiem.mrms.make_colorramp(): blue -> cyan -> green -> yellow -> red -> magenta -> white-ish. */
private val iemRamp: IntArray = IntArray(256).also { ramp ->
    for (i in 0 until 256) {
        val b = when (i) {
            in 0..36 -> 255
            in 37..76 -> (77 - i) * 6
            in 160..195 -> (i - 160) * 6
            in 196..255 -> 254
            else -> 0
        }
        val g = when (i) {
            in 0..36 -> i * 6
            in 37..115 -> 254
            in 116..155 -> (156 - i) * 6
            in 196..255 -> (i - 196) * 4
            else -> 0
        }
        val r = when (i) {
            in 77..116 -> (i - 77) * 6
            in 117..255 -> 254
            else -> 0
        }
        ramp[i] = Color.rgb(r, g, b)
    }
}

/** Inverse of make_mrms_rasters.convert_to_image, in palette-index space. */
private fun iemIndexForInches(inches: Double): Float {
    val mm = inches * 25.4
    return when {
        mm < 25 -> mm / 0.25
        mm < 125 -> 100 + (mm - 25) / 1.25
        mm < 500 -> 180 + (mm - 125) / 5
        else -> 254.0
    }.toFloat().coerceIn(1f, 254f)
}

/** WPC QPF band lower bound (inches) to fill color, low to high. */
private val wpcBands: List<Pair<Double, Int>> = listOf(
    0.01 to Color.rgb(127, 255, 0),
    0.10 to Color.rgb(0, 255, 0),
    0.25 to Color.rgb(8, 139, 0),
    0.50 to Color.rgb(16, 78, 139),
    0.75 to Color.rgb(30, 144, 255),
    1.00 to Color.rgb(0, 178, 238),
    1.25 to Color.rgb(0, 238, 238),
    1.50 to Color.rgb(137, 104, 205),
    1.75 to Color.rgb(145, 44, 238),
    2.00 to Color.rgb(139, 0, 139),
    2.50 to Color.rgb(139, 0, 0),
    3.00 to Color.rgb(255, 0, 0),
    4.00 to Color.rgb(238, 64, 0),
    5.00 to Color.rgb(255, 127, 0),
    7.00 to Color.rgb(206, 133, 0),
    10.0 to Color.rgb(255, 215, 0),
    15.0 to Color.rgb(255, 255, 0),
    20.0 to Color.rgb(255, 192, 183),
)

/** NDFD wind speed palette, low to high: the 101 equal-width cells of the color bar at the top of
 *  graphical.weather.gov/images/conus/WindSpd1_conus.png. The digital.weather.gov WMS paints its
 *  ndfd.conus.windspd tiles with exactly these RGB values (every pixel of a CONUS render matched,
 *  checked 2026-12-07); the server has no GetLegendGraphic, so this is the only key. */
private val ndfdWindColors: IntArray = intArrayOf(
    0xE6E6E6, 0xCCC2C6, 0xC7B2BD, 0xC2A3B7, 0xC396BE, 0xD196CA, 0xE397E1, 0xFB99F9,
    0xF391F0, 0xEB82E1, 0xD26ED7, 0xBE5ECF, 0xAF52C9, 0x963EBF, 0x822EB7, 0x731EB1,
    0x5F0EA9, 0x5002A3, 0x2E24A3, 0x2254B7, 0x1978C6, 0x109CD5, 0x04CCE9, 0x00E3F8,
    0x01E0E8, 0x01DCC0, 0x01D9A2, 0x01D684, 0x01D152, 0x01CD2A, 0x01CC02, 0x3DD104,
    0x75D504, 0xBBDA04, 0xF3DE04, 0xFFDA00, 0xFFC500, 0xFFA900, 0xFF9400, 0xFF7F00,
    0xFF6A02, 0xFF4F05, 0xFF3408, 0xFF1809, 0xF3160B, 0xE11311, 0xB40C20, 0xAA081A,
    0xA20517, 0x960213, 0x3071F2, 0x3D79F2, 0x4981F2, 0x5589F2, 0x6191F2, 0x6D99F2,
    0x79A2F2, 0x85AAF2, 0x91B2F2, 0x9DBAF2, 0xAAC2F2, 0xB6CAF2, 0xC2D2F2, 0xCEDAF2,
    0x18F218, 0x2CF222, 0x3EF22D, 0x4FF237, 0x60F241, 0x70F24B, 0x7FF255, 0x8DF260,
    0x9AF26A, 0xA6F274, 0xB1F27E, 0xBBF288, 0xC5F293, 0xCEF29D, 0xD5F2A7, 0xDCF2B1,
    0xE2F2BB, 0xE7F2C6, 0xEBF2D0, 0xF2AA18, 0xF2AF27, 0xF2B436, 0xF2B845, 0xF2BD54,
    0xF2C263, 0xF2C772, 0xF2CC81, 0xF2D18F, 0xF2D69E, 0xF2DBAD, 0xF2E0BC, 0xF2E5CB,
    0xF21818, 0xF22424, 0xF22F2F, 0xF23A3A, 0xF24646,
).map { it or 0xFF000000.toInt() }.toIntArray()

/** Width in pixels of that source color bar, and the x of its tick mark for each mph value. The
 *  cells aren't a whole number of mph wide, so labels go where the source image put them. */
private const val NDFD_WIND_BAR_PX = 514f
private val ndfdWindTickPx: Map<Int, Int> = mapOf(
    5 to 28, 10 to 48, 15 to 73, 20 to 94, 25 to 114, 30 to 140, 40 to 181, 50 to 226,
    60 to 272, 70 to 313, 80 to 359, 90 to 405, 100 to 446, 110 to 492,
)

private fun formatInches(inches: Double): String =
    if (inches >= 1 && inches % 1.0 == 0.0) inches.toInt().toString()
    else inches.toString().removePrefix("0")

/** Color scale for one of the radar tab's 72-hour rainfall layers (or the wind layer), matching what the tile server
 *  paints. [colorAt] maps a 0..1 position along the bar to a color; [labels] are the inch values
 *  to mark, each with its 0..1 position. */
enum class PrecipLegend {

    /** IEM "q2-p72h" (MRMS Q3 72-hour total). The tiles are pre-rendered 8-bit paletted PNGs:
     *  akrherz/iem scripts/mrms/make_mrms_rasters.py encodes millimeters into palette indices
     *  piecewise (0-25 mm in 0.25 mm steps -> 0..99, 25-125 mm in 1.25 mm -> 100..179,
     *  125-500 mm in 5 mm -> 180..254) and colors them with pyiem.mrms.make_colorramp(). Index 0
     *  is OFFSITE (transparent) in IEM's mapfile, so the bar runs 1..254 - the same layout as
     *  IEM's own legend image, mesonet.agron.iastate.edu/images/mrms_q3_p24h.png. */
    RAIN_72H {
        override fun colorAt(fraction: Float): Int =
            iemRamp[(1 + fraction * 253).roundToInt().coerceIn(1, 254)]

        override val labels: List<Pair<String, Float>> =
            listOf(0.25, 0.5, 1.0, 2.0, 3.0, 5.0, 10.0, 15.0).map { inches ->
                formatInches(inches) to ((iemIndexForInches(inches) - 1) / 253f)
            }
    },

    /** NOAA WPC QPF 72-hour total (MapServer layer 9). A uniqueValue renderer on field "qpf":
     *  each contour band is filled with its lower bound's color, read from
     *  mapservices.weather.noaa.gov/.../wpc_qpf/MapServer/9?f=json. The legend leaves out
     *  the white 0 class and shows the 18 bands 0.01..20 in, equal width each. */
    RAIN_FORECAST_72H {
        override fun colorAt(fraction: Float): Int =
            wpcBands[(fraction * wpcBands.size).toInt().coerceIn(0, wpcBands.size - 1)].second

        override val labels: List<Pair<String, Float>> =
            listOf(0.1, 0.5, 1.0, 2.0, 3.0, 5.0, 10.0, 20.0).map { inches ->
                formatInches(inches) to (wpcBands.indexOfFirst { it.first == inches } / wpcBands.size.toFloat())
            }
    },

    /** NDFD forecast sustained wind speed (mph), digital.weather.gov WMS ndfd.conus.windspd. */
    WIND {
        override fun colorAt(fraction: Float): Int =
            ndfdWindColors[(fraction * ndfdWindColors.size).toInt().coerceIn(0, ndfdWindColors.size - 1)]

        override val labels: List<Pair<String, Float>> =
            listOf(5, 10, 20, 30, 40, 50, 60, 80, 100).map { mph ->
                mph.toString() to (ndfdWindTickPx.getValue(mph) / NDFD_WIND_BAR_PX)
            }

        override val unit: String = "mph"
    };

    abstract fun colorAt(fraction: Float): Int
    abstract val labels: List<Pair<String, Float>>

    /** Appended to the last label. */
    open val unit: String = "in"
}

/** Thin horizontal color bar for the radar tab's rainfall layers, spanning the map's width
 *  above the layer picker. Labels (inches) are drawn inside the bar in small outlined text so it
 *  can stay one strip tall. Set [legend] to null to clear it. */
class PrecipLegendView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    var legend: PrecipLegend? = null
        set(value) {
            field = value
            invalidate()
        }

    private val barPaint = Paint().apply { style = Paint.Style.FILL }
    private val tickPaint = Paint().apply {
        color = Color.argb(160, 0, 0, 0)
        strokeWidth = dp(1f)
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 9f, resources.displayMetrics)
        isFakeBoldText = true
        setShadowLayer(dp(1.5f), 0f, 0f, Color.BLACK)
    }

    init {
        // Shadow layers on text need a software layer on older API levels.
        setLayerType(LAYER_TYPE_SOFTWARE, null)
    }

    private fun dp(v: Float) = v * resources.displayMetrics.density

    override fun onDraw(canvas: Canvas) {
        val legend = legend ?: return
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f) return

        // One column per pixel: the IEM ramp is continuous and the WPC bands are wide, so either
        // way this reproduces the server's color at every x.
        var x = 0
        while (x < width) {
            barPaint.color = legend.colorAt(x / w)
            canvas.drawRect(x.toFloat(), 0f, x + 1f, h, barPaint)
            x++
        }

        val baseline = (h - textPaint.descent() - textPaint.ascent()) / 2
        val pad = dp(2f)
        legend.labels.forEachIndexed { i, (value, fraction) ->
            // Units ride on the last label rather than a separate "in" that would collide with it.
            val label = if (i == legend.labels.lastIndex) "$value ${legend.unit}" else value
            val tx = fraction * w
            canvas.drawLine(tx, 0f, tx, h, tickPaint)
            val textW = textPaint.measureText(label)
            canvas.drawText(label, (tx + pad).coerceAtMost(w - textW - pad), baseline, textPaint)
        }
    }
}
