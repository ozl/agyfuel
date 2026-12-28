package com.example.antigravitylimits.widget

import android.content.Context
import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import com.example.antigravitylimits.R
import androidx.glance.LocalSize
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import com.example.antigravitylimits.MainActivity
import com.example.antigravitylimits.data.model.AntigravityLimitsState
import com.example.antigravitylimits.data.model.AgentStatusSnapshot
import com.example.antigravitylimits.data.model.safeState
import com.example.antigravitylimits.data.model.CodexPlanLimits
import com.example.antigravitylimits.data.model.GraphMode
import com.example.antigravitylimits.data.model.OpenAiApiUsage
import com.example.antigravitylimits.data.model.QuotaUtils
import com.example.antigravitylimits.data.model.SourceStatus
import com.example.antigravitylimits.data.model.ThemeMode
import com.example.antigravitylimits.data.model.TimerMode
import com.example.antigravitylimits.data.storage.LimitsPreferences
import kotlinx.coroutines.flow.first
import java.util.Locale

val ActionGroupKey = ActionParameters.Key<String>("action_group")
val ActionScreenKey = ActionParameters.Key<String>("screen")
val ActionOpenSettingsKey = ActionParameters.Key<Boolean>("open_settings")

fun getOpenSettingsAction() = actionStartActivity<MainActivity>(
    actionParametersOf(
        ActionScreenKey to "settings",
        ActionOpenSettingsKey to true
    )
)

suspend fun updateAllGlanceWidgets(context: Context) {
    try { AntigravityGlanceWidget().updateAll(context) } catch (_: Throwable) {}
    try { AntigravitySmallGlanceWidget().updateAll(context) } catch (_: Throwable) {}
    try { AntigravityMediumGlanceWidget().updateAll(context) } catch (_: Throwable) {}
    try { AntigravityLargeGlanceWidget().updateAll(context) } catch (_: Throwable) {}
}

class ToggleTimerActionCallback : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters
    ) {
        val group = parameters[ActionGroupKey] ?: "gemini"
        val prefs = LimitsPreferences(context)
        prefs.toggleTimerMode(group)
        updateAllGlanceWidgets(context)
    }
}

class ToggleGraphActionCallback : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters
    ) {
        val group = parameters[ActionGroupKey] ?: "gemini"
        val prefs = LimitsPreferences(context)
        prefs.toggleGraphMode(group)
        updateAllGlanceWidgets(context)
    }
}


fun getGlanceColorProviders(themeMode: ThemeMode): androidx.glance.color.ColorProviders {
    return when (themeMode) {
        ThemeMode.DARK -> androidx.glance.material3.ColorProviders(
            light = com.example.antigravitylimits.theme.DarkColorScheme,
            dark = com.example.antigravitylimits.theme.DarkColorScheme
        )
        ThemeMode.LIGHT -> androidx.glance.material3.ColorProviders(
            light = com.example.antigravitylimits.theme.LightColorScheme,
            dark = com.example.antigravitylimits.theme.LightColorScheme
        )
        ThemeMode.AUTOMATIC -> androidx.glance.material3.ColorProviders(
            light = com.example.antigravitylimits.theme.LightColorScheme,
            dark = com.example.antigravitylimits.theme.DarkColorScheme
        )
    }
}

class AntigravityGlanceWidget : GlanceAppWidget() {

    companion object {
        val SMALL_SQUARE = DpSize(100.dp, 100.dp)
        val MEDIUM_RECT = DpSize(240.dp, 110.dp)
        val LARGE_RECT = DpSize(240.dp, 240.dp)
    }

    override val sizeMode = SizeMode.Responsive(
        setOf(SMALL_SQUARE, MEDIUM_RECT, LARGE_RECT)
    )

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val prefs = LimitsPreferences(context)

        provideContent {
            val state by prefs.stateFlow.collectAsState(initial = AntigravityLimitsState())
            val themeMode by prefs.themeModeFlow.collectAsState(initial = ThemeMode.AUTOMATIC)
            val timerGemini by prefs.timerModeGeminiFlow.collectAsState(initial = TimerMode.FIVE_HOUR)
            val timerClaude by prefs.timerModeClaudeFlow.collectAsState(initial = TimerMode.FIVE_HOUR)
            val graphGemini by prefs.graphModeGeminiFlow.collectAsState(initial = GraphMode.RING)
            val graphClaude by prefs.graphModeClaudeFlow.collectAsState(initial = GraphMode.RING)
            val agentStatus by prefs.agentStatusFlow.collectAsState(initial = AgentStatusSnapshot())
            val widgetDensity by prefs.widgetDensityFlow.collectAsState(initial = "balanced")

            GlanceTheme(colors = getGlanceColorProviders(themeMode)) {
                WidgetRoot(
                    context = context,
                    state = state,
                    themeMode = themeMode,
                    timerGemini = timerGemini,
                    timerClaude = timerClaude,
                    graphGemini = graphGemini,
                    graphClaude = graphClaude
                    ,agentStatus = agentStatus,
                    widgetDensity = widgetDensity
                )
            }
        }
    }
}

class AntigravitySmallGlanceWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val prefs = LimitsPreferences(context)
        val initialLimitsState = prefs.stateFlow.first()
        val initialTheme = prefs.themeModeFlow.first()
        val initialTimerGemini = prefs.timerModeGeminiFlow.first()
        val initialGraphGemini = prefs.graphModeGeminiFlow.first()
        val initialDensity = prefs.widgetDensityFlow.first()

        provideContent {
            val state by prefs.stateFlow.collectAsState(initial = initialLimitsState)
            val themeMode by prefs.themeModeFlow.collectAsState(initial = initialTheme)
            val timerGemini by prefs.timerModeGeminiFlow.collectAsState(initial = initialTimerGemini)
            val graphGemini by prefs.graphModeGeminiFlow.collectAsState(initial = initialGraphGemini)
            val widgetDensity by prefs.widgetDensityFlow.collectAsState(initial = initialDensity)

            GlanceTheme(colors = getGlanceColorProviders(themeMode)) {
                SmallWidgetContainer {
                    when {
                        state.sourceStatus == SourceStatus.UNAVAILABLE && state.categories.isEmpty() ->
                            UnavailableWidgetLayout("Refresh unavailable")
                        else -> SmallWidgetLayout(
                            state = state,
                            themeMode = themeMode,
                            timerMode = timerGemini,
                            graphMode = graphGemini
                            ,widgetDensity = widgetDensity
                        )
                    }
                }
            }
        }
    }
}

class AntigravityMediumGlanceWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val prefs = LimitsPreferences(context)
        val initialLimitsState = prefs.stateFlow.first()
        val initialTheme = prefs.themeModeFlow.first()
        val initialTimerGemini = prefs.timerModeGeminiFlow.first()
        val initialTimerClaude = prefs.timerModeClaudeFlow.first()
        val initialGraphGemini = prefs.graphModeGeminiFlow.first()
        val initialGraphClaude = prefs.graphModeClaudeFlow.first()
        val initialAgentStatus = prefs.agentStatusFlow.first()
        val initialDensity = prefs.widgetDensityFlow.first()

        provideContent {
            val state by prefs.stateFlow.collectAsState(initial = initialLimitsState)
            val themeMode by prefs.themeModeFlow.collectAsState(initial = initialTheme)
            val timerGemini by prefs.timerModeGeminiFlow.collectAsState(initial = initialTimerGemini)
            val timerClaude by prefs.timerModeClaudeFlow.collectAsState(initial = initialTimerClaude)
            val graphGemini by prefs.graphModeGeminiFlow.collectAsState(initial = initialGraphGemini)
            val graphClaude by prefs.graphModeClaudeFlow.collectAsState(initial = initialGraphClaude)
            val agentStatus by prefs.agentStatusFlow.collectAsState(initial = initialAgentStatus)
            val widgetDensity by prefs.widgetDensityFlow.collectAsState(initial = initialDensity)

            GlanceTheme(colors = getGlanceColorProviders(themeMode)) {
                WidgetContainer {
                    when {
                        state.sourceStatus == SourceStatus.UNAVAILABLE && state.categories.isEmpty() ->
                            UnavailableWidgetLayout("Refresh unavailable")
                        else -> MediumWidgetLayout(
                            state = state,
                            themeMode = themeMode,
                            geminiTimerMode = timerGemini,
                            claudeTimerMode = timerClaude,
                            geminiGraphMode = graphGemini,
                            claudeGraphMode = graphClaude,
                            agentStatus = agentStatus
                            ,widgetDensity = widgetDensity
                        )
                    }
                }
            }
        }
    }
}

class AntigravityLargeGlanceWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val prefs = LimitsPreferences(context)
        val initialLimitsState = prefs.stateFlow.first()
        val initialTheme = prefs.themeModeFlow.first()
        val initialTimerGemini = prefs.timerModeGeminiFlow.first()
        val initialTimerClaude = prefs.timerModeClaudeFlow.first()
        val initialGraphGemini = prefs.graphModeGeminiFlow.first()
        val initialGraphClaude = prefs.graphModeClaudeFlow.first()
        val initialAgentStatus = prefs.agentStatusFlow.first()
        val initialDensity = prefs.widgetDensityFlow.first()

        provideContent {
            val state by prefs.stateFlow.collectAsState(initial = initialLimitsState)
            val themeMode by prefs.themeModeFlow.collectAsState(initial = initialTheme)
            val timerGemini by prefs.timerModeGeminiFlow.collectAsState(initial = initialTimerGemini)
            val timerClaude by prefs.timerModeClaudeFlow.collectAsState(initial = initialTimerClaude)
            val graphGemini by prefs.graphModeGeminiFlow.collectAsState(initial = initialGraphGemini)
            val graphClaude by prefs.graphModeClaudeFlow.collectAsState(initial = initialGraphClaude)
            val agentStatus by prefs.agentStatusFlow.collectAsState(initial = initialAgentStatus)
            val widgetDensity by prefs.widgetDensityFlow.collectAsState(initial = initialDensity)

            GlanceTheme(colors = getGlanceColorProviders(themeMode)) {
                WidgetContainer {
                    when {
                        state.sourceStatus == SourceStatus.UNAVAILABLE && state.categories.isEmpty() ->
                            UnavailableWidgetLayout("Refresh unavailable")
                        else -> LargeWidgetLayout(
                            state = state,
                            themeMode = themeMode,
                            geminiTimerMode = timerGemini,
                            claudeTimerMode = timerClaude,
                            geminiGraphMode = graphGemini,
                            claudeGraphMode = graphClaude,
                            agentStatus = agentStatus
                            ,widgetDensity = widgetDensity
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun WidgetContainer(content: @Composable () -> Unit) {
    WidgetSurface(12.dp, content)
}

@Composable
internal fun SmallWidgetContainer(content: @Composable () -> Unit) {
    WidgetSurface(if (LocalSize.current.height < 120.dp) 6.dp else 12.dp, content)
}

@Composable
private fun WidgetSurface(padding: Dp, content: @Composable () -> Unit) {
    Box(
        modifier = GlanceModifier
            .fillMaxSize()
            .background(GlanceTheme.colors.surface)
            .cornerRadius(24.dp)
            .padding(padding)
    ) {
        content()
    }
}

@Composable
fun WidgetRoot(
    context: Context,
    state: AntigravityLimitsState,
    themeMode: ThemeMode = ThemeMode.AUTOMATIC,
    timerGemini: TimerMode = TimerMode.FIVE_HOUR,
    timerClaude: TimerMode = TimerMode.FIVE_HOUR,
    graphGemini: GraphMode = GraphMode.RING,
    graphClaude: GraphMode = GraphMode.RING,
    agentStatus: AgentStatusSnapshot = AgentStatusSnapshot(),
    widgetDensity: String = "balanced"
) {
    val size = LocalSize.current

    WidgetSurface(if (size.height < 120.dp && size.width < 180.dp) 6.dp else 12.dp) {
        when {
            state.sourceStatus == SourceStatus.UNAVAILABLE && state.categories.isEmpty() ->
                UnavailableWidgetLayout("Refresh unavailable")
            size.height >= 160.dp -> LargeWidgetLayout(
                state = state,
                themeMode = themeMode,
                geminiTimerMode = timerGemini,
                claudeTimerMode = timerClaude,
                geminiGraphMode = graphGemini,
                claudeGraphMode = graphClaude
                ,agentStatus = agentStatus, widgetDensity = widgetDensity
            )
            size.width >= 180.dp -> MediumWidgetLayout(
                state = state,
                themeMode = themeMode,
                geminiTimerMode = timerGemini,
                claudeTimerMode = timerClaude,
                geminiGraphMode = graphGemini,
                claudeGraphMode = graphClaude
                ,widgetDensity = widgetDensity
            )
            else -> SmallWidgetLayout(
                state = state,
                themeMode = themeMode,
                timerMode = timerGemini,
                graphMode = graphGemini,
                widgetDensity = widgetDensity
            )
        }
    }
}

@Composable
fun UnavailableWidgetLayout(message: String) {
    Column(
        modifier = GlanceModifier.fillMaxSize().clickable(actionStartActivity<MainActivity>()),
        verticalAlignment = Alignment.CenterVertically,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = "AGYFuel",
            style = TextStyle(
                color = GlanceTheme.colors.onSurfaceVariant,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold
            ),
            modifier = GlanceModifier.clickable(actionStartActivity<MainActivity>())
        )
        Spacer(modifier = GlanceModifier.height(8.dp))
        Text(
            text = message,
            style = TextStyle(
                color = GlanceTheme.colors.onSurfaceVariant,
                fontSize = 10.sp
            ),
            modifier = GlanceModifier.clickable(actionStartActivity<MainActivity>())
        )
    }
}

@Composable
fun SmallWidgetLayout(
    state: AntigravityLimitsState,
    themeMode: ThemeMode = ThemeMode.AUTOMATIC,
    timerMode: TimerMode = TimerMode.FIVE_HOUR,
    graphMode: GraphMode = GraphMode.BAR,
    widgetDensity: String = "balanced"
) {
    val gemini = state.geminiQuota
    val percent5h = gemini?.fiveHour?.remainingPercent
    val percentWeekly = gemini?.weekly?.remainingPercent

    val reset5hStr = QuotaUtils.formatResetWithClockTime(gemini?.fiveHour?.resetTimestampEpochMs)
    val resetWklyStr = QuotaUtils.formatWeeklyResetWithClockTime(gemini?.weekly?.resetTimestampEpochMs)

    val context = androidx.glance.LocalContext.current
    val isDark = when (themeMode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.AUTOMATIC -> (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    }

    val p5Color = if (isDark) 0xFF00FF66.toInt() else 0xFF059669.toInt()
    val t5Color = if (isDark) 0x3300FF66.toInt() else 0x26059669.toInt()
    val pWkColor = if (isDark) 0xFF00E5FF.toInt() else 0xFF0284C7.toInt()
    val tWkColor = if (isDark) 0x3300E5FF.toInt() else 0x260284C7.toInt()

    val headerText = QuotaUtils.formatHeaderStatus(state.sourceStatus, state.observedAtEpochMs, compact = true)

    Column(
        modifier = GlanceModifier.fillMaxSize(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = headerText,
            style = TextStyle(
                color = GlanceTheme.colors.onSurfaceVariant,
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold
            ),
            maxLines = 2,
            modifier = GlanceModifier.fillMaxWidth().clickable(getOpenSettingsAction())
        )

        Spacer(modifier = GlanceModifier.height(3.dp))

        // Tappable Body for Bars <-> Circles toggle
        Column(
            modifier = GlanceModifier
                .fillMaxWidth()
                .defaultWeight()
                .clickable(actionRunCallback<ToggleGraphActionCallback>())
        ) {
            // Card 1: 5H
            SmallDataCard(
                label = "5H",
                percent = percent5h,
                resetCountdown = reset5hStr,
                progressColor = p5Color,
                trackColor = t5Color,
                graphMode = graphMode,
                modifier = GlanceModifier.fillMaxWidth().defaultWeight()
            )

            Spacer(modifier = GlanceModifier.height(3.dp))

            // Card 2: WEEKLY
            SmallDataCard(
                label = "WEEKLY",
                percent = percentWeekly,
                resetCountdown = resetWklyStr,
                progressColor = pWkColor,
                trackColor = tWkColor,
                graphMode = graphMode,
                modifier = GlanceModifier.fillMaxWidth().defaultWeight()
            )
        }
    }
}

@Composable
fun SmallDataCard(
    label: String,
    percent: Int?,
    resetCountdown: String,
    progressColor: Int,
    trackColor: Int,
    graphMode: GraphMode,
    modifier: GlanceModifier = GlanceModifier
) {
    val percentStr = if (percent != null) "$percent%" else "--"
    val countdownStr = WidgetLayoutMetrics.compactSmallCountdown(resetCountdown)
    val hostHeightDp = LocalSize.current.height

    Column(
        modifier = modifier
            .background(GlanceTheme.colors.surfaceVariant)
            .cornerRadius(12.dp)
            .clickable(actionRunCallback<ToggleGraphActionCallback>())
            .padding(horizontal = 7.dp, vertical = if (hostHeightDp < 120.dp) 1.dp else 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        if (graphMode == GraphMode.RING) {
            val useCompactRingRow = hostHeightDp < 180.dp
            val ringBmp = RingBitmapGenerator.generateDonutRingBitmap(
                percent = percent,
                sizePx = 180,
                strokeWidthPx = 20f,
                progressColor = progressColor,
                trackColor = trackColor,
                percentText = ""
            )
            if (useCompactRingRow) {
                val compactRingDp = if (hostHeightDp < 120.dp) 26 else 36
                val compactRingTextSp = if (hostHeightDp < 120.dp) 8.sp else 9.5.sp
                Row(
                    modifier = GlanceModifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(
                        modifier = GlanceModifier.size(compactRingDp.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Image(
                            provider = ImageProvider(ringBmp),
                            contentDescription = label,
                            modifier = GlanceModifier.fillMaxSize()
                        )
                        Text(
                            text = percentStr,
                            style = TextStyle(
                                color = GlanceTheme.colors.onSurface,
                                fontSize = compactRingTextSp,
                                fontWeight = FontWeight.Bold
                            ),
                            maxLines = 1
                        )
                    }
                    Spacer(modifier = GlanceModifier.width(6.dp))
                    Column(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalAlignment = Alignment.Start
                    ) {
                        Text(
                            text = label,
                            style = TextStyle(
                                color = GlanceTheme.colors.onSurfaceVariant,
                                fontSize = WidgetLayoutMetrics.SMALL_LABEL_SP.sp,
                                fontWeight = FontWeight.Bold
                            ),
                            maxLines = 1
                        )
                        Text(
                            text = countdownStr,
                            style = TextStyle(
                                color = GlanceTheme.colors.primary,
                                fontSize = WidgetLayoutMetrics.SMALL_COUNTDOWN_SP.sp,
                                fontWeight = FontWeight.Medium
                            ),
                            maxLines = 1
                        )
                    }
                }
            } else {
                Text(
                    text = label,
                    style = TextStyle(
                        color = GlanceTheme.colors.onSurfaceVariant,
                        fontSize = WidgetLayoutMetrics.SMALL_LABEL_SP.sp,
                        fontWeight = FontWeight.Bold
                    ),
                    maxLines = 1
                )
                Spacer(modifier = GlanceModifier.height(1.dp))
                Box(
                    modifier = GlanceModifier.size(WidgetLayoutMetrics.SMALL_RING_DP.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Image(
                        provider = ImageProvider(ringBmp),
                        contentDescription = label,
                        modifier = GlanceModifier.fillMaxSize()
                    )
                    Text(
                        text = percentStr,
                        style = TextStyle(
                            color = GlanceTheme.colors.onSurface,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold
                        ),
                        maxLines = 1
                    )
                }
                Spacer(modifier = GlanceModifier.height(1.dp))
                Text(
                    text = countdownStr,
                    style = TextStyle(
                        color = GlanceTheme.colors.primary,
                        fontSize = WidgetLayoutMetrics.SMALL_COUNTDOWN_SP.sp,
                        fontWeight = FontWeight.Medium
                    ),
                    maxLines = 1
                )
            }
        } else {
            Row(
                modifier = GlanceModifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = label,
                    style = TextStyle(
                        color = GlanceTheme.colors.onSurfaceVariant,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold
                    )
                )
                Spacer(modifier = GlanceModifier.defaultWeight())
                Text(
                    text = percentStr,
                    style = TextStyle(
                        color = GlanceTheme.colors.onSurface,
                        fontSize = if (hostHeightDp < 120.dp) 10.sp else 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                )
            }
            val colsBmp = RingBitmapGenerator.generateVerticalColumnsBitmap(
                percent = percent,
                widthPx = 280,
                heightPx = 54,
                columnColor = progressColor,
                trackColor = trackColor,
                columnCount = 7,
                cornerRadius = 4f
            )
            if (hostHeightDp < 180.dp) {
                Row(
                    modifier = GlanceModifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Image(
                        provider = ImageProvider(colsBmp),
                        contentDescription = label,
                        modifier = GlanceModifier.defaultWeight().height(10.dp)
                    )
                    Spacer(modifier = GlanceModifier.width(4.dp))
                    SmallBarCountdown(countdownStr)
                }
            } else {
                Spacer(modifier = GlanceModifier.height(2.dp))
                Image(
                    provider = ImageProvider(colsBmp),
                    contentDescription = label,
                    modifier = GlanceModifier.fillMaxWidth().height(18.dp)
                )
                Spacer(modifier = GlanceModifier.height(2.dp))
                SmallBarCountdown(countdownStr)
            }
        }
    }
}

@Composable
private fun SmallBarCountdown(text: String) {
    Text(
        text = text,
        style = TextStyle(
            color = GlanceTheme.colors.primary,
            fontSize = WidgetLayoutMetrics.SMALL_COUNTDOWN_SP.sp,
            fontWeight = FontWeight.Medium
        ),
        maxLines = 1
    )
}

@Composable
fun MediumWidgetLayout(
    state: AntigravityLimitsState,
    themeMode: ThemeMode = ThemeMode.AUTOMATIC,
    geminiTimerMode: TimerMode = TimerMode.FIVE_HOUR,
    claudeTimerMode: TimerMode = TimerMode.FIVE_HOUR,
    geminiGraphMode: GraphMode = GraphMode.RING,
    claudeGraphMode: GraphMode = GraphMode.RING,
    agentStatus: AgentStatusSnapshot = AgentStatusSnapshot(),
    widgetDensity: String = "balanced"
) {
    val gemini = state.geminiQuota
    val gemini5h = gemini?.fiveHour?.remainingPercent
    val geminiWeekly = gemini?.weekly?.remainingPercent

    val reset5h = QuotaUtils.formatResetWithClockTime(gemini?.fiveHour?.resetTimestampEpochMs)
    val resetWkly = QuotaUtils.formatWeeklyResetWithClockTime(gemini?.weekly?.resetTimestampEpochMs)

    val context = androidx.glance.LocalContext.current
    val isDark = when (themeMode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.AUTOMATIC -> (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    }

    val p5Color = if (isDark) 0xFF00FF66.toInt() else 0xFF059669.toInt()
    val t5Color = if (isDark) 0x3300FF66.toInt() else 0x26059669.toInt()
    val pWkColor = if (isDark) 0xFF00E5FF.toInt() else 0xFF0284C7.toInt()
    val tWkColor = if (isDark) 0x3300E5FF.toInt() else 0x260284C7.toInt()

    val headerText = QuotaUtils.formatHeaderStatus(state.sourceStatus, state.observedAtEpochMs)
    val statusLine = QuotaUtils.formatActionableStatusLineWithRunway(state, dropPercentPerHour = null)

    Column(
        modifier = GlanceModifier.fillMaxSize()
    ) {
        // Top Header Row
        Row(
            modifier = GlanceModifier.fillMaxWidth()
                .clickable(getOpenSettingsAction()),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = headerText,
                style = TextStyle(
                    color = GlanceTheme.colors.onSurface,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold
                ),
                maxLines = 1,
                modifier = GlanceModifier.clickable(getOpenSettingsAction())
            )
            Spacer(modifier = GlanceModifier.defaultWeight())
            Box(
                modifier = GlanceModifier
                    .clickable(actionRunCallback<RefreshActionCallback>())
                    .background(GlanceTheme.colors.primaryContainer)
                    .cornerRadius(8.dp)
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            ) {
                Text(
                    text = "↻ SYNC",
                    style = TextStyle(
                        color = GlanceTheme.colors.onPrimaryContainer,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold
                    )
                )
            }
        }

        Spacer(modifier = GlanceModifier.height(2.dp))

        // Tappable Body for Bars <-> Circles toggle
        Row(
            modifier = GlanceModifier
                .fillMaxWidth()
                .defaultWeight()
                .clickable(actionRunCallback<ToggleGraphActionCallback>()),
            verticalAlignment = Alignment.CenterVertically
        ) {
            MediumDataCard(
                label = "GEMINI · 5H",
                percent = gemini5h,
                resetCountdown = QuotaUtils.formatWidgetTimer("Refill", reset5h),
                progressColor = p5Color,
                trackColor = t5Color,
                graphMode = geminiGraphMode,
                modifier = GlanceModifier.fillMaxHeight().defaultWeight()
            )

            Spacer(modifier = GlanceModifier.width(6.dp))

            MediumDataCard(
                label = "GEMINI · WEEKLY",
                percent = geminiWeekly,
                resetCountdown = QuotaUtils.formatWidgetTimer("Reset", resetWkly),
                progressColor = pWkColor,
                trackColor = tWkColor,
                graphMode = geminiGraphMode,
                modifier = GlanceModifier.fillMaxHeight().defaultWeight()
            )
        }

        Spacer(modifier = GlanceModifier.height(2.dp))

        // Lower Footer / Status Region (Opens Settings) - Two Clean Lines
        Column(
            modifier = GlanceModifier.fillMaxWidth()
                .background(GlanceTheme.colors.surfaceVariant)
                .cornerRadius(8.dp)
                .clickable(getOpenSettingsAction())
                .padding(horizontal = 8.dp, vertical = 3.dp)
        ) {
            Text(
                text = QuotaUtils.formatActionableStatusLine(state),
                style = TextStyle(
                    color = GlanceTheme.colors.primary,
                    fontSize = 8.5.sp,
                    fontWeight = FontWeight.Bold
                ),
                maxLines = 1
            )
            Spacer(modifier = GlanceModifier.height(1.dp))
            Text(
                text = "Server Default: ${state.activeModel?.displayName ?: state.activeModelId}",
                style = TextStyle(
                    color = GlanceTheme.colors.onSurfaceVariant,
                    fontSize = 8.sp
                ),
                maxLines = 1
            )
        }
    }
}

@Composable
fun MediumDataCard(
    label: String,
    percent: Int?,
    resetCountdown: String,
    progressColor: Int,
    trackColor: Int,
    graphMode: GraphMode,
    modifier: GlanceModifier = GlanceModifier
) {
    val percentStr = if (percent != null) "$percent%" else "--"

    Column(
        modifier = modifier
            .background(GlanceTheme.colors.surfaceVariant)
            .cornerRadius(14.dp)
            .clickable(actionRunCallback<ToggleGraphActionCallback>())
            .padding(horizontal = 10.dp, vertical = WidgetLayoutMetrics.MEDIUM_CARD_VERTICAL_PADDING_DP.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        if (graphMode == GraphMode.RING) {
            Text(
                text = label,
                style = TextStyle(
                    color = GlanceTheme.colors.onSurfaceVariant,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold
                ),
                maxLines = 1
            )
            Spacer(modifier = GlanceModifier.height(1.dp))
            val bitmap = RingBitmapGenerator.generateDonutRingBitmap(
                percent = percent,
                sizePx = 260,
                strokeWidthPx = 26f,
                progressColor = progressColor,
                trackColor = trackColor,
                percentText = ""
            )
            Box(
                modifier = GlanceModifier.size(WidgetLayoutMetrics.MEDIUM_RING_DP.dp)
                    .clickable(actionRunCallback<ToggleGraphActionCallback>()),
                contentAlignment = Alignment.Center
            ) {
                Image(
                    provider = ImageProvider(bitmap),
                    contentDescription = label,
                    modifier = GlanceModifier.fillMaxSize()
                )
                Text(
                    text = percentStr,
                    style = TextStyle(
                        color = GlanceTheme.colors.onSurface,
                        fontSize = WidgetLayoutMetrics.MEDIUM_RING_TEXT_SP.sp,
                        fontWeight = FontWeight.Bold
                    ),
                    maxLines = 1
                )
            }
            Spacer(modifier = GlanceModifier.height(1.dp))
            Text(
                text = resetCountdown,
                style = TextStyle(
                    color = GlanceTheme.colors.primary,
                    fontSize = 8.sp,
                    fontWeight = FontWeight.Medium
                ),
                maxLines = 1
            )
        } else {
            Row(
                modifier = GlanceModifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = label,
                    style = TextStyle(
                        color = GlanceTheme.colors.onSurfaceVariant,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold
                    ),
                    maxLines = 1
                )
                Spacer(modifier = GlanceModifier.defaultWeight())
                Text(
                    text = percentStr,
                    style = TextStyle(
                        color = GlanceTheme.colors.onSurface,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                )
            }
            Spacer(modifier = GlanceModifier.height(3.dp))
            val colsBmp = RingBitmapGenerator.generateVerticalColumnsBitmap(
                percent = percent,
                widthPx = 300,
                heightPx = 90,
                columnColor = progressColor,
                trackColor = trackColor,
                columnCount = 7,
                cornerRadius = 5f
            )
            Image(
                provider = ImageProvider(colsBmp),
                contentDescription = label,
                modifier = GlanceModifier.fillMaxWidth().height(48.dp)
                    .clickable(actionRunCallback<ToggleGraphActionCallback>())
            )
            Spacer(modifier = GlanceModifier.height(3.dp))
            Row(
                modifier = GlanceModifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = resetCountdown,
                    style = TextStyle(
                        color = GlanceTheme.colors.primary,
                        fontSize = 8.sp,
                        fontWeight = FontWeight.Medium
                    ),
                    maxLines = 1
                )
                Spacer(modifier = GlanceModifier.defaultWeight())
            }
        }
    }
}

@Composable
fun LargeWidgetLayout(
    state: AntigravityLimitsState,
    themeMode: ThemeMode = ThemeMode.AUTOMATIC,
    geminiTimerMode: TimerMode = TimerMode.FIVE_HOUR,
    claudeTimerMode: TimerMode = TimerMode.FIVE_HOUR,
    geminiGraphMode: GraphMode = GraphMode.RING,
    claudeGraphMode: GraphMode = GraphMode.RING,
    agentStatus: AgentStatusSnapshot = AgentStatusSnapshot(),
    widgetDensity: String = "balanced"
) {
    val gemini = state.geminiQuota
    val claude = state.claudeGptQuota

    val gemini5h = gemini?.fiveHour?.remainingPercent
    val geminiWeekly = gemini?.weekly?.remainingPercent
    val claude5h = claude?.fiveHour?.remainingPercent
    val claudeWeekly = claude?.weekly?.remainingPercent

    val reset5h = QuotaUtils.formatResetWithClockTime(gemini?.fiveHour?.resetTimestampEpochMs)
    val resetWkly = QuotaUtils.formatWeeklyResetWithClockTime(gemini?.weekly?.resetTimestampEpochMs)

    val codexPlan = state.codexState.planLimits
    val openAi = state.codexState.apiUsage

    val context = androidx.glance.LocalContext.current
    val isDark = when (themeMode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.AUTOMATIC -> (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    }

    val p5Color = if (isDark) 0xFF00FF66.toInt() else 0xFF059669.toInt()
    val t5Color = if (isDark) 0x3300FF66.toInt() else 0x26059669.toInt()
    val pWkColor = if (isDark) 0xFF00E5FF.toInt() else 0xFF0284C7.toInt()
    val tWkColor = if (isDark) 0x3300E5FF.toInt() else 0x260284C7.toInt()
    val pCodexColor = if (isDark) 0xFF10B981.toInt() else 0xFF059669.toInt()
    val tCodexColor = if (isDark) 0x3310B981.toInt() else 0x26059669.toInt()
    val pClaudeColor = if (isDark) 0xFFA78BFA.toInt() else 0xFF7C3AED.toInt()
    val tClaudeColor = if (isDark) 0x33A78BFA.toInt() else 0x267C3AED.toInt()

    val recommendation = QuotaUtils.computeNextMoveRecommendation(state)
    val baseBurnRate5h = QuotaUtils.computeBurnRateFormatted(gemini5h, null, 0)
    val secondaryPoolGlance = QuotaUtils.formatSecondaryPoolGlance(state)

    Column(
        modifier = GlanceModifier.fillMaxSize()
    ) {
        // Header
        Row(
            modifier = GlanceModifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = GlanceModifier.clickable(getOpenSettingsAction())
            ) {
                Text(
                    text = "AGYFuel",
                    style = TextStyle(
                        color = GlanceTheme.colors.onSurface,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                )
                Text(
                    text = "${state.tierName} · ${QuotaUtils.formatCompactStatus(state.sourceStatus)} • ${QuotaUtils.formatSyncAge(state.observedAtEpochMs)}",
                    style = TextStyle(
                        color = GlanceTheme.colors.onSurfaceVariant,
                        fontSize = 9.sp
                    )
                )
            }
            Spacer(modifier = GlanceModifier.defaultWeight())
            Box(
                modifier = GlanceModifier
                    .clickable(actionRunCallback<RefreshActionCallback>())
                    .background(GlanceTheme.colors.primaryContainer)
                    .cornerRadius(10.dp)
                    .padding(horizontal = 7.dp, vertical = 3.dp)
            ) {
                Text(
                    text = "↻ SYNC",
                    style = TextStyle(
                        color = GlanceTheme.colors.onPrimaryContainer,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold
                    )
                )
            }
        }

        Spacer(modifier = GlanceModifier.height(6.dp))

        AgentStatusWidgetLine(agentStatus, widgetDensity)

        Spacer(modifier = GlanceModifier.height(4.dp))

        // Body content filling full 4x4 host height with proportional section distribution and safe bottom inset
        Column(
            modifier = GlanceModifier.fillMaxWidth()
        ) {
            // Primary 2 Data Cards (5H & Weekly) ~ 32% content height (156dp)
            Row(
                modifier = GlanceModifier
                    .fillMaxWidth()
                    .height(156.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                LargePrimaryDataCard(
                    label = "GEMINI · 5H",
                    percent = gemini5h,
                    burnRate = baseBurnRate5h,
                    countdown = QuotaUtils.formatWidgetTimer("Refill in", reset5h),
                    progressColor = p5Color,
                    trackColor = t5Color,
                    graphMode = geminiGraphMode,
                    modifier = GlanceModifier.defaultWeight()
                )

                Spacer(modifier = GlanceModifier.width(8.dp))

                LargePrimaryDataCard(
                    label = "GEMINI · WEEKLY",
                    percent = geminiWeekly,
                    burnRate = "Trend unavailable",
                    countdown = QuotaUtils.formatWidgetTimer("Reset in", resetWkly),
                    progressColor = pWkColor,
                    trackColor = tWkColor,
                    graphMode = geminiGraphMode,
                    modifier = GlanceModifier.defaultWeight()
                )
            }

            Spacer(modifier = GlanceModifier.height(3.dp))

            // Secondary Telemetry Cards Row 1: Codex & OpenAI ~ 14% content height (70dp)
            Row(
                modifier = GlanceModifier
                    .fillMaxWidth()
                    .height(70.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val codexResetCountdown = QuotaUtils.formatCountdown(codexPlan.resetTimestampEpochMs)
                val isCodexAvailable = codexPlan.isAvailable && codexPlan.remainingPercent != null
                val workCodex = state.codexState.workCodex
                val isCodexAvailableWithV2 = isCodexAvailable || workCodex.hasAnyWindow
                val planDisplay = codexPlan.widgetPrimaryText()

                Row(
                    modifier = GlanceModifier
                        .defaultWeight()
                        .fillMaxHeight()
                        .background(GlanceTheme.colors.surfaceVariant)
                        .cornerRadius(14.dp)
                        .clickable(actionRunCallback<ToggleGraphActionCallback>())
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(
                        modifier = GlanceModifier.defaultWeight(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (workCodex.hasAnyWindow) {
                            Text(
                                text = workCodex.widgetTitle(),
                                style = TextStyle(
                                    color = GlanceTheme.colors.onSurfaceVariant,
                                    fontSize = 8.sp,
                                    fontWeight = FontWeight.Bold
                                ),
                                maxLines = 1
                            )
                            workCodex.widgetRows(isCompact = false).forEach { rowLine ->
                                Text(
                                    text = rowLine,
                                    style = TextStyle(
                                        color = GlanceTheme.colors.onSurface,
                                        fontSize = 8.sp,
                                        fontWeight = FontWeight.Bold
                                    ),
                                    maxLines = 1
                                )
                            }
                        } else {
                            Text(
                                text = "Codex plan limits",
                                style = TextStyle(
                                    color = GlanceTheme.colors.onSurfaceVariant,
                                    fontSize = 8.5.sp,
                                    fontWeight = FontWeight.Bold
                                ),
                                maxLines = 1
                            )
                            Spacer(modifier = GlanceModifier.height(2.dp))
                            Text(
                                text = planDisplay,
                                style = TextStyle(
                                    color = GlanceTheme.colors.onSurface,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Bold
                                ),
                                maxLines = 1
                            )
                            Spacer(modifier = GlanceModifier.height(2.dp))
                            Text(
                                text = codexPlan.widgetSubtitle(
                                    resetCountdown = codexResetCountdown,
                                    syncAge = QuotaUtils.formatSyncAge(codexPlan.capturedAtEpochMs ?: 0L)
                                ),
                                style = TextStyle(
                                    color = GlanceTheme.colors.onSurfaceVariant,
                                    fontSize = 8.5.sp
                                ),
                                maxLines = 1
                            )
                        }
                    }

                    val codexGraphPercent = if (workCodex.hasAnyWindow) {
                        workCodex.primaryChartPercent()
                    } else {
                        codexPlan.remainingPercent
                    }
                    if (isCodexAvailableWithV2 && codexGraphPercent != null) {
                        Spacer(modifier = GlanceModifier.width(4.dp))
                        val ringSizeDp = if (workCodex.hasAnyWindow) 34.dp else 42.dp
                        if (geminiGraphMode == GraphMode.RING) {
                            val ringBmp = RingBitmapGenerator.generateDonutRingBitmap(
                                percent = codexGraphPercent,
                                sizePx = 140,
                                strokeWidthPx = 16f,
                                progressColor = pCodexColor,
                                trackColor = tCodexColor,
                                percentText = ""
                            )
                            Image(
                                provider = ImageProvider(ringBmp),
                                contentDescription = "Codex ring",
                                modifier = GlanceModifier.size(ringSizeDp)
                            )
                        } else {
                            val colsBmp = RingBitmapGenerator.generateVerticalColumnsBitmap(
                                percent = codexGraphPercent,
                                widthPx = 140,
                                heightPx = 90,
                                columnColor = pCodexColor,
                                trackColor = tCodexColor,
                                columnCount = 5,
                                cornerRadius = 3f
                            )
                            Image(
                                provider = ImageProvider(colsBmp),
                                contentDescription = "Codex bars",
                                modifier = GlanceModifier.width(ringSizeDp).height(24.dp)
                            )
                        }
                    }
                }

                Spacer(modifier = GlanceModifier.width(8.dp))

                val budgetLimit = openAi.budgetLimitUsd
                val hasValidBudget = openAi.isConfigured && budgetLimit != null && budgetLimit > 0
                val openAiPctUsed = if (hasValidBudget && budgetLimit != null) {
                    (((openAi.spendUsd ?: 0.0) / budgetLimit) * 100).toInt().coerceIn(0, 100)
                } else null

                val (openAiMainLine, openAiSubLine) = when {
                    !openAi.isConfigured -> "Unavailable" to "No budget · Spend --"
                    openAi.budgetLimitUsd != null -> "${openAi.spendFormatted} (${openAiPctUsed}% used)" to "Budget $${String.format(Locale.US, "%.0f", openAi.budgetLimitUsd)}"
                    else -> openAi.spendFormatted to "No budget · Active"
                }

                val claudeCode = state.claudeCodeState
                val showClaudeCodeCard = claudeCode.hasAnyWindow

                Row(
                    modifier = GlanceModifier
                        .defaultWeight()
                        .fillMaxHeight()
                        .background(GlanceTheme.colors.surfaceVariant)
                        .cornerRadius(14.dp)
                        .clickable(actionRunCallback<ToggleGraphActionCallback>())
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (showClaudeCodeCard) {
                        Column(
                            modifier = GlanceModifier.defaultWeight(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = claudeCode.widgetTitle(),
                                style = TextStyle(
                                    color = GlanceTheme.colors.onSurfaceVariant,
                                    fontSize = 8.sp,
                                    fontWeight = FontWeight.Bold
                                ),
                                maxLines = 1
                            )
                            claudeCode.widgetRows().forEach { rowLine ->
                                Text(
                                    text = rowLine,
                                    style = TextStyle(
                                        color = GlanceTheme.colors.onSurface,
                                        fontSize = 8.sp,
                                        fontWeight = FontWeight.Bold
                                    ),
                                    maxLines = 1
                                )
                            }
                        }
                        val ccPercent = claudeCode.primaryChartPercent()
                        val ccColor = if (isDark) 0xFFD97757.toInt() else 0xFFC25934.toInt()
                        val ccTrack = if (isDark) 0x33D97757.toInt() else 0x26C25934.toInt()
                        val ringBmp = RingBitmapGenerator.generateDonutRingBitmap(
                            percent = ccPercent,
                            sizePx = 110,
                            strokeWidthPx = 14f,
                            progressColor = ccColor,
                            trackColor = ccTrack,
                            percentText = ""
                        )
                        Image(
                            provider = ImageProvider(ringBmp),
                            contentDescription = "Claude Code ring",
                            modifier = GlanceModifier.size(34.dp)
                        )
                    } else {
                        Column(
                            modifier = GlanceModifier.defaultWeight(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "OpenAI API usage",
                                style = TextStyle(
                                    color = GlanceTheme.colors.onSurfaceVariant,
                                    fontSize = 8.5.sp,
                                    fontWeight = FontWeight.Bold
                                ),
                                maxLines = 1
                            )
                            Spacer(modifier = GlanceModifier.height(2.dp))
                            Text(
                                text = openAiMainLine,
                                style = TextStyle(
                                    color = GlanceTheme.colors.onSurface,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                ),
                                maxLines = 1
                            )
                            Spacer(modifier = GlanceModifier.height(2.dp))
                            Text(
                                text = openAiSubLine,
                                style = TextStyle(
                                    color = GlanceTheme.colors.onSurfaceVariant,
                                    fontSize = 8.5.sp
                                ),
                                maxLines = 1
                            )
                        }

                        if (hasValidBudget && openAiPctUsed != null) {
                            Spacer(modifier = GlanceModifier.width(6.dp))
                            if (geminiGraphMode == GraphMode.RING) {
                                val ringBmp = RingBitmapGenerator.generateDonutRingBitmap(
                                    percent = openAiPctUsed,
                                    sizePx = 140,
                                    strokeWidthPx = 16f,
                                    progressColor = pCodexColor,
                                    trackColor = tCodexColor,
                                    percentText = ""
                                )
                                Image(
                                    provider = ImageProvider(ringBmp),
                                    contentDescription = "OpenAI budget ring",
                                    modifier = GlanceModifier.size(42.dp)
                                )
                            } else {
                                val colsBmp = RingBitmapGenerator.generateVerticalColumnsBitmap(
                                    percent = openAiPctUsed,
                                    widthPx = 140,
                                    heightPx = 90,
                                    columnColor = pCodexColor,
                                    trackColor = tCodexColor,
                                    columnCount = 5,
                                    cornerRadius = 3f
                                )
                                Image(
                                    provider = ImageProvider(colsBmp),
                                    contentDescription = "OpenAI budget bars",
                                    modifier = GlanceModifier.width(42.dp).height(28.dp)
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = GlanceModifier.height(6.dp))

            // Secondary Telemetry Cards Row 2: AGY Claude/GPT Pool & Active Engine ~ 14% content height (70dp)
            Row(
                modifier = GlanceModifier
                    .fillMaxWidth()
                    .height(70.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val claudeDisplay = "Week: ${claudeWeekly?.let { "$it%" } ?: "Unavailable"}"
                Row(
                    modifier = GlanceModifier
                        .defaultWeight()
                        .fillMaxHeight()
                        .background(GlanceTheme.colors.surfaceVariant)
                        .cornerRadius(14.dp)
                        .clickable(actionRunCallback<ToggleGraphActionCallback>())
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(
                        modifier = GlanceModifier.defaultWeight(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "AGY Claude Pool",
                            style = TextStyle(
                                color = GlanceTheme.colors.onSurfaceVariant,
                                fontSize = 8.sp,
                                fontWeight = FontWeight.Bold
                            ),
                            maxLines = 1
                        )
                        Spacer(modifier = GlanceModifier.height(2.dp))
                        Text(
                            text = claudeDisplay,
                            style = TextStyle(
                                color = GlanceTheme.colors.onSurface,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold
                            ),
                            maxLines = 1
                        )
                        Spacer(modifier = GlanceModifier.height(2.dp))
                        Text(
                            text = WidgetLayoutMetrics.formatClaudeFiveHourLine(claude5h),
                            style = TextStyle(
                                color = GlanceTheme.colors.onSurfaceVariant,
                                fontSize = 8.sp
                            ),
                            maxLines = 1
                        )
                    }

                    for ((windowLabel, windowPercent) in listOf("Week" to claudeWeekly, "5H" to claude5h)) {
                        if (windowPercent == null) continue
                        Spacer(modifier = GlanceModifier.width(4.dp))
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        if (claudeGraphMode == GraphMode.RING) {
                            val ringBmp = RingBitmapGenerator.generateDonutRingBitmap(
                                percent = windowPercent,
                                sizePx = 140,
                                strokeWidthPx = 16f,
                                progressColor = pClaudeColor,
                                trackColor = tClaudeColor,
                                percentText = ""
                            )
                            Image(
                                provider = ImageProvider(ringBmp),
                                contentDescription = "Claude $windowLabel remaining $windowPercent percent ring",
                                modifier = GlanceModifier.size(WidgetLayoutMetrics.LARGE_SECONDARY_RING_DP.dp)
                            )
                        } else {
                            val colsBmp = RingBitmapGenerator.generateVerticalColumnsBitmap(
                                percent = windowPercent,
                                widthPx = 140,
                                heightPx = 90,
                                columnColor = pClaudeColor,
                                trackColor = tClaudeColor,
                                columnCount = 5,
                                cornerRadius = 3f
                            )
                            Image(
                                provider = ImageProvider(colsBmp),
                                contentDescription = "Claude $windowLabel remaining $windowPercent percent bars",
                                modifier = GlanceModifier.width(WidgetLayoutMetrics.LARGE_SECONDARY_RING_DP.dp).height(18.dp)
                            )
                        }
                        Text(text = windowLabel, style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 7.5.sp))
                        }
                    }
                }

                Spacer(modifier = GlanceModifier.width(8.dp))

                Column(
                    modifier = GlanceModifier
                        .defaultWeight()
                        .fillMaxHeight()
                        .background(GlanceTheme.colors.surfaceVariant)
                        .cornerRadius(14.dp)
                        .clickable(actionRunCallback<ToggleGraphActionCallback>())
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Server Default",
                        style = TextStyle(
                            color = GlanceTheme.colors.onSurfaceVariant,
                            fontSize = 8.5.sp,
                            fontWeight = FontWeight.Bold
                        ),
                        maxLines = 1
                    )
                    Spacer(modifier = GlanceModifier.height(2.dp))
                    Text(
                        text = state.activeModel?.displayName?.take(16) ?: state.activeModelId.take(16),
                        style = TextStyle(
                            color = GlanceTheme.colors.onSurface,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold
                        ),
                        maxLines = 1
                    )
                    Spacer(modifier = GlanceModifier.height(2.dp))
                    Text(
                        text = "${state.tierName} · ${state.sourceStatus}",
                        style = TextStyle(
                            color = GlanceTheme.colors.onSurfaceVariant,
                            fontSize = 8.5.sp
                        ),
                        maxLines = 1
                    )
                }
            }

            Spacer(modifier = GlanceModifier.height(6.dp))

            val limiting = QuotaUtils.computeLimitingPool(state)
            val limitingPoolName = when (limiting.poolName) {
                "Gemini Wkly" -> "Gemini Weekly"
                "Gemini 5H" -> "Gemini 5-Hour"
                "Claude Wkly" -> "Claude Weekly"
                "Claude 5H" -> "Claude 5-Hour"
                else -> limiting.poolName
            }
            val limitingText = if (limiting.remainingPercent != null) {
                "$limitingPoolName ${limiting.remainingPercent}%"
            } else {
                "Healthy"
            }

            // Source-Backed Operational Guidance Banner ~ 12% content height (54dp)
            Column(
                modifier = GlanceModifier.fillMaxWidth()
                    .height(54.dp)
                    .background(GlanceTheme.colors.surfaceVariant)
                    .cornerRadius(14.dp)
                    .clickable(getOpenSettingsAction())
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "💡 $recommendation",
                    style = TextStyle(
                        color = GlanceTheme.colors.primary,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold
                    ),
                    maxLines = 1
                )

                Spacer(modifier = GlanceModifier.height(2.dp))

                Text(
                    text = "Limiting pool: $limitingText",
                    style = TextStyle(
                        color = GlanceTheme.colors.onSurface,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Medium
                    ),
                    maxLines = 1
                )
            }

            Spacer(modifier = GlanceModifier.height(6.dp))

            // Expanded Source-Backed Lower Section: Balanced Two-Column Data-Card Grid ~ 16% content height (76dp)
            Row(
                modifier = GlanceModifier
                    .fillMaxWidth()
                    .height(76.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Column 1: Refill & Reset Timers with Full Clock Time
                Column(
                    modifier = GlanceModifier
                        .defaultWeight()
                        .fillMaxHeight()
                        .background(GlanceTheme.colors.surfaceVariant)
                        .cornerRadius(14.dp)
                        .clickable(getOpenSettingsAction())
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "RESET & REFILL",
                        style = TextStyle(
                            color = GlanceTheme.colors.onSurfaceVariant,
                            fontSize = 8.5.sp,
                            fontWeight = FontWeight.Bold
                        ),
                        maxLines = 1
                    )
                    Spacer(modifier = GlanceModifier.height(2.dp))
                    Text(
                        text = "5H: $reset5h",
                        style = TextStyle(
                            color = GlanceTheme.colors.onSurface,
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.Bold
                        ),
                        maxLines = 1
                    )
                    Spacer(modifier = GlanceModifier.height(2.dp))
                    Text(
                        text = "Wkly: $resetWkly",
                        style = TextStyle(
                            color = GlanceTheme.colors.onSurfaceVariant,
                            fontSize = 8.5.sp
                        ),
                        maxLines = 1
                    )
                }

                Spacer(modifier = GlanceModifier.width(8.dp))

                // Column 2: Source & Language Server Status
                Column(
                    modifier = GlanceModifier
                        .defaultWeight()
                        .fillMaxHeight()
                        .background(GlanceTheme.colors.surfaceVariant)
                        .cornerRadius(14.dp)
                        .clickable(getOpenSettingsAction())
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "SOURCE STATUS",
                        style = TextStyle(
                            color = GlanceTheme.colors.onSurfaceVariant,
                            fontSize = 8.5.sp,
                            fontWeight = FontWeight.Bold
                        ),
                        maxLines = 1
                    )
                    Spacer(modifier = GlanceModifier.height(2.dp))
                    Text(
                        text = "Antigravity language server",
                        style = TextStyle(
                            color = GlanceTheme.colors.onSurface,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold
                        ),
                        maxLines = 1
                    )
                    Spacer(modifier = GlanceModifier.height(2.dp))
                    Text(
                        text = "${QuotaUtils.formatCompactStatus(state.sourceStatus)} • ${QuotaUtils.formatSyncAge(state.observedAtEpochMs)}",
                        style = TextStyle(
                            color = GlanceTheme.colors.primary,
                            fontSize = 8.5.sp,
                            fontWeight = FontWeight.Bold
                        ),
                        maxLines = 1
                    )
                }
            }
        }
    }
}

@Composable
private fun AgentStatusWidgetLine(snapshot: AgentStatusSnapshot, density: String = "balanced") {
    if (density == "compact") return
    val label = if (!snapshot.available) {
        "Agents · status unavailable"
    } else {
        val running = snapshot.sessions.count { it.safeState() == "running" }
        val waiting = snapshot.sessions.count { it.safeState() == "waiting" || it.needsDecision }
        "Agents · $running running · $waiting waiting" +
            if (density == "expanded") " · ${snapshot.sessions.count { it.safeState() == "failed" }} failed" else ""
    }
    Row(
        modifier = GlanceModifier.fillMaxWidth()
            .background(GlanceTheme.colors.surfaceVariant)
            .cornerRadius(8.dp)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = TextStyle(
                color = GlanceTheme.colors.onSurfaceVariant,
                fontSize = 8.sp,
                fontWeight = FontWeight.Medium
            ),
            maxLines = 1
        )
    }
}

internal object WidgetLayoutMetrics {
    const val SMALL_RING_DP = 42
    const val SMALL_CARD_VERTICAL_PADDING_DP = 2
    const val SMALL_LABEL_SP = 9.0f
    const val SMALL_COUNTDOWN_SP = 8.0f
    const val MEDIUM_RING_DP = 48
    const val MEDIUM_CARD_VERTICAL_PADDING_DP = 3
    const val MEDIUM_RING_TEXT_SP = 11.0f
    const val LARGE_PRIMARY_RING_DP = 84
    const val LARGE_HEADER_STACKED = true
    const val LARGE_SECONDARY_RING_DP = 22

    fun compactSmallCountdown(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed == "--") return "--"
        val parenIdx = trimmed.indexOf(" (")
        return if (parenIdx > 0) trimmed.substring(0, parenIdx).trim() else trimmed
    }

    fun formatClaudeFiveHourLine(percent: Int?): String =
        "5H: ${percent?.let { "$it%" } ?: "Unavailable"}"
}

@Composable
fun LargePrimaryDataCard(
    label: String,
    percent: Int?,
    burnRate: String,
    countdown: String,
    progressColor: Int,
    trackColor: Int,
    graphMode: GraphMode,
    modifier: GlanceModifier = GlanceModifier
) {
    val percentStr = if (percent != null) "$percent%" else "--"

    Column(
        modifier = modifier
            .fillMaxHeight()
            .background(GlanceTheme.colors.surfaceVariant)
            .cornerRadius(14.dp)
            .clickable(actionRunCallback<ToggleGraphActionCallback>())
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Column(
            modifier = GlanceModifier.fillMaxWidth(),
            horizontalAlignment = Alignment.Start
        ) {
            Text(
                text = label,
                style = TextStyle(
                    color = GlanceTheme.colors.onSurfaceVariant,
                    fontSize = 8.5.sp,
                    fontWeight = FontWeight.Bold
                ),
                maxLines = 1
            )
            Text(
                text = burnRate,
                style = TextStyle(
                    color = GlanceTheme.colors.primary,
                    fontSize = 8.sp,
                    fontWeight = FontWeight.Bold
                ),
                maxLines = 1
            )
        }

        Spacer(modifier = GlanceModifier.height(2.dp))

        // Proportional graph area for identical outer dimensions in both modes (84dp)
        if (graphMode == GraphMode.RING) {
            val ringBmp = RingBitmapGenerator.generateDonutRingBitmap(
                percent = percent,
                sizePx = 360,
                strokeWidthPx = 34f,
                progressColor = progressColor,
                trackColor = trackColor,
                percentText = ""
            )
            Box(
                modifier = GlanceModifier.size(WidgetLayoutMetrics.LARGE_PRIMARY_RING_DP.dp)
                    .clickable(actionRunCallback<ToggleGraphActionCallback>()),
                contentAlignment = Alignment.Center
            ) {
                Image(
                    provider = ImageProvider(ringBmp),
                    contentDescription = label,
                    modifier = GlanceModifier.fillMaxSize()
                )
                Text(
                    text = percentStr,
                    style = TextStyle(
                        color = GlanceTheme.colors.onSurface,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    ),
                    maxLines = 1
                )
            }
        } else {
            Column(
                modifier = GlanceModifier.fillMaxWidth().height(96.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(
                    modifier = GlanceModifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = percentStr,
                        style = TextStyle(
                            color = GlanceTheme.colors.onSurface,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold
                        ),
                        maxLines = 1
                    )
                    Spacer(modifier = GlanceModifier.defaultWeight())
                }
                Spacer(modifier = GlanceModifier.height(3.dp))
                val colsBmp = RingBitmapGenerator.generateVerticalColumnsBitmap(
                    percent = percent,
                    widthPx = 280,
                    heightPx = 120,
                    columnColor = progressColor,
                    trackColor = trackColor,
                    columnCount = 7,
                    cornerRadius = 4f
                )
                Image(
                    provider = ImageProvider(colsBmp),
                    contentDescription = label,
                    modifier = GlanceModifier.fillMaxWidth().height(64.dp)
                        .clickable(actionRunCallback<ToggleGraphActionCallback>())
                )
            }
        }

        Spacer(modifier = GlanceModifier.height(3.dp))

        Text(
            text = countdown,
            style = TextStyle(
                color = GlanceTheme.colors.primary,
                fontSize = 8.5.sp,
                fontWeight = FontWeight.Medium
            ),
            maxLines = 1
        )
    }
}
