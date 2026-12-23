package com.example.antigravitylimits.widget

import android.content.Context
import android.graphics.Rect
import android.util.Log
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceId
import androidx.glance.GlanceTheme
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.compose
import androidx.glance.appwidget.provideContent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.antigravitylimits.data.model.GraphMode
import com.example.antigravitylimits.data.model.QuotaUtils
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Real on-device render of SmallWidgetLayout via Glance -> RemoteViews -> inflated View tree,
 * measured at exact host sizes. Records clipping (child bounds escaping parent bounds) and whether a retired Chat action is present. Uses synthetic state only; no network, no model.
 */
@RunWith(AndroidJUnit4::class)
class SmallWidgetRenderTest {

    private class Probe(private val mode: GraphMode, private val density: String) : GlanceAppWidget() {
        override val sizeMode = SizeMode.Exact
        override suspend fun provideGlance(context: Context, id: GlanceId) {
            provideContent {
                GlanceTheme {
                    SmallWidgetContainer {
                        SmallWidgetLayout(
                            state = QuotaUtils.createInitialState(),
                            graphMode = mode,
                            widgetDensity = density
                        )
                    }
                }
            }
        }
    }

    data class Result(
        val w: Int, val h: Int, val mode: GraphMode,
        val chatHeightDp: Float?, val chatClipped: Boolean, val clippedViews: List<String>
    )

    private fun dp(ctx: Context, v: Int) =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), ctx.resources.displayMetrics).toInt()

    private fun render(ctx: Context, w: Int, h: Int, mode: GraphMode): Result {
        val rv = runBlocking { Probe(mode, "compact").compose(ctx, size = DpSize(w.dp, h.dp)) }
        var result: Result? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val root = FrameLayout(ctx)
            root.addView(rv.apply(ctx, root))
            val wPx = dp(ctx, w); val hPx = dp(ctx, h)
            root.measure(
                View.MeasureSpec.makeMeasureSpec(wPx, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(hPx, View.MeasureSpec.EXACTLY)
            )
            root.layout(0, 0, wPx, hPx)
            val clipped = mutableListOf<String>()
            var chatH: Float? = null
            var chatClipped = false
            val zeroHeightCountdowns = mutableListOf<String>()
            val density = ctx.resources.displayMetrics.density
            val rootRect = Rect(0, 0, wPx, hPx)
            fun abs(v: View): Rect {
                val loc = IntArray(2); v.getLocationInWindow(loc)
                // Not attached to a window: accumulate offsets manually.
                var x = 0; var y = 0; var cur: View? = v
                while (cur != null && cur !== root) { x += cur.left; y += cur.top; cur = cur.parent as? View }
                return Rect(x, y, x + v.width, y + v.height)
            }
            fun walk(v: View, parentRect: Rect) {
                if (v.visibility != View.VISIBLE) return
                val r = abs(v)
                val escapes = r.bottom > parentRect.bottom + 1 || r.right > parentRect.right + 1 ||
                    r.bottom > rootRect.bottom + 1 || r.right > rootRect.right + 1
                val squashed = v.height < v.minimumHeight
                val textCut = v is TextView && v.layout != null &&
                    v.layout.height > (v.height - v.paddingTop - v.paddingBottom) + 1
                val label = (v as? TextView)?.text?.toString() ?: v.javaClass.simpleName
                val isCountdown = v is TextView && Regex("""^\d+[dh]""").containsMatchIn(label)
                if (isCountdown && r.height() <= 0) zeroHeightCountdowns += "$label@${r.toShortString()}"
                if (escapes || squashed || textCut || (isCountdown && r.height() <= 0)) clipped += "$label@${r.toShortString()}"
                if (v is TextView && v.text?.toString()?.contains("Chat") == true) {
                    chatClipped = escapes || textCut
                    // Clickable container is the Chat text's ancestor with click handling.
                    var c: View? = v
                    while (c != null && c !== root && !c.isClickable) c = c.parent as? View
                    chatH = ((c ?: v).height / density)
                }
                if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i), r)
            }
            walk(root, rootRect)
            result = Result(w, h, mode, chatH, chatClipped, clipped)
        }
        return result!!
    }

    @Test
    fun renderMatrix() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val sizes = listOf(100 to 100, 100 to 139, 100 to 140, 180 to 139, 180 to 140, 180 to 160, 180 to 274)
        val results = mutableListOf<Result>()
        for (mode in listOf(GraphMode.BAR, GraphMode.RING)) for ((w, h) in sizes) {
            val r = render(ctx, w, h, mode)
            results += r
            Log.i(
                "WidgetRender",
                "size=${w}x${h}dp mode=$mode chatTargetDp=${r.chatHeightDp} chatClipped=${r.chatClipped} " +
                    "clippedCount=${r.clippedViews.size} clipped=${r.clippedViews.take(6)}"
            )
        }
        assertTrue("Retired Chat action rendered", results.none { it.chatHeightDp != null })
        val withClippedViews = results.filter { it.clippedViews.isNotEmpty() }
        assertTrue(
            "Views clipped or escaped bounds: " + withClippedViews.map { "${it.w}x${it.h} ${it.mode}: ${it.clippedViews}" },
            withClippedViews.isEmpty()
        )
    }
}
