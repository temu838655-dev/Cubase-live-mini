package com.cubaselive.mini.ui.studio

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cubaselive.mini.audio.Analysis
import com.cubaselive.mini.audio.DetectedKey
import com.cubaselive.mini.audio.EqMath
import com.cubaselive.mini.audio.EqParams
import com.cubaselive.mini.audio.HarmonyParams
import com.cubaselive.mini.audio.Meters
import com.cubaselive.mini.audio.NoteNames
import com.cubaselive.mini.audio.ReverbParams
import com.cubaselive.mini.audio.ScaleKind
import com.cubaselive.mini.audio.TunerParams
import com.cubaselive.mini.data.PresetInfo
import com.cubaselive.mini.ui.components.GhostButton
import com.cubaselive.mini.ui.components.InlineMessage
import com.cubaselive.mini.ui.components.Knob
import com.cubaselive.mini.ui.components.PanelSwitch
import com.cubaselive.mini.ui.components.ShimmerBox
import com.cubaselive.mini.ui.components.StudioChip
import com.cubaselive.mini.ui.components.StudioPanel
import com.cubaselive.mini.ui.components.StudioSlider
import com.cubaselive.mini.ui.components.SwitchRow
import com.cubaselive.mini.ui.components.Tone
import com.cubaselive.mini.ui.components.pressScale
import com.cubaselive.mini.ui.theme.Studio
import com.cubaselive.mini.ui.theme.UiText
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.roundToInt

@Composable
private fun VoiceKnobRow(content: @Composable RowScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.Top,
        content = content,
    )
}

// ---- auto-tune and key ----

@Composable
fun AutoTunePanel(
    tuner: TunerParams,
    followKey: Boolean,
    keyWaiting: Boolean,
    keyShift: Int,
    meters: StateFlow<Meters>,
    analysis: StateFlow<Analysis>,
    onTuner: ((TunerParams) -> TunerParams) -> Unit,
    onTranspose: (Int) -> Unit,
    onScale: (ScaleKind) -> Unit,
    onFollow: (Boolean) -> Unit,
    onResetKey: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val defaults = TunerParams()
    StudioPanel(
        title = UiText.PANEL_AUTOTUNE,
        modifier = modifier,
        accent = Studio.Accent,
        trailing = {
            PanelSwitch(tuner.correct, { on -> onTuner { it.copy(correct = on) } }, UiText.PANEL_AUTOTUNE)
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            PitchReadout(meters)
            KeyRow(tuner = tuner, keyShift = keyShift, followKey = followKey, keyWaiting = keyWaiting, onTranspose = onTranspose)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ScaleKind.entries.forEach { kind ->
                    StudioChip(label = kind.label, selected = tuner.scale == kind, onClick = { onScale(kind) })
                }
            }
            SwitchRow(
                title = UiText.KEY_FOLLOW_TITLE,
                subtitle = UiText.KEY_FOLLOW_SUBTITLE,
                checked = followKey,
                onCheckedChange = onFollow,
            )
            DetectedKeys(analysis = analysis, onReset = onResetKey)
            Box(Modifier.alpha(if (tuner.correct) 1f else 0.45f)) {
                VoiceKnobRow {
                    Knob(
                        value = tuner.retuneMs,
                        onValueChange = { v -> onTuner { it.copy(retuneMs = v) } },
                        valueRange = 0f..400f,
                        label = UiText.KNOB_RETUNE,
                        valueText = if (tuner.retuneMs < 1f) UiText.RETUNE_INSTANT else UiText.ms(tuner.retuneMs),
                        defaultValue = defaults.retuneMs,
                    )
                    Knob(
                        value = tuner.amount,
                        onValueChange = { v -> onTuner { it.copy(amount = v) } },
                        valueRange = 0f..1f,
                        label = UiText.KNOB_AMOUNT,
                        valueText = UiText.percent(tuner.amount),
                        defaultValue = defaults.amount,
                    )
                }
            }
            Text(UiText.AT_LATENCY_NOTE, style = Studio.BodyDim.copy(fontSize = 12.sp))
        }
    }
}

@Composable
private fun StepButton(label: String, description: String, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    Box(
        Modifier
            .size(56.dp)
            .pressScale(source)
            .clip(CircleShape)
            .background(Studio.SurfaceHigh)
            .border(1.dp, Studio.OutlineStrong, CircleShape)
            .clickable(
                interactionSource = source,
                indication = LocalIndication.current,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = Studio.BigValue.copy(color = Studio.Accent, fontSize = 20.sp))
    }
}

@Composable
private fun KeyRow(tuner: TunerParams, keyShift: Int, followKey: Boolean, keyWaiting: Boolean, onTranspose: (Int) -> Unit) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        StepButton(label = "−1", description = UiText.KEY_DOWN_DESC, onClick = { onTranspose(-1) })
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(UiText.KEY_LABEL, style = Studio.Label.copy(fontSize = 10.sp))
            val minor = tuner.scale == ScaleKind.Minor
            Text(
                text = when {
                    keyWaiting -> UiText.STRIP_KEY_NONE
                    tuner.scale == ScaleKind.Chromatic -> tuner.scale.label
                    else -> NoteNames.key(tuner.keyRoot, minor)
                },
                style = Studio.BigValue.copy(fontSize = 30.sp, color = if (keyWaiting) Studio.TextDisabled else Studio.Accent),
            )
            val sub = buildString {
                if (keyWaiting) {
                    append(UiText.STRIP_KEY_WAIT)
                } else if (tuner.scale != ScaleKind.Chromatic) {
                    append(UiText.keyPair(NoteNames.key(tuner.keyRoot, minor), NoteNames.relativeKey(tuner.keyRoot, minor)))
                }
                if (followKey && keyShift != 0) {
                    if (isNotEmpty()) append(" · ")
                    append(UiText.keyShift(keyShift))
                }
                if (!keyWaiting && followKey && tuner.tuningCents != 0f) {
                    if (isNotEmpty()) append(" · ")
                    append(UiText.tuning(tuner.tuningCents))
                }
            }
            if (sub.isNotEmpty()) Text(sub, style = Studio.Label.copy(fontSize = 11.sp))
        }
        StepButton(label = "+1", description = UiText.KEY_UP_DESC, onClick = { onTranspose(1) })
    }
}

@Composable
private fun DetectedKeys(analysis: StateFlow<Analysis>, onReset: () -> Unit) {
    val a by analysis.collectAsStateWithLifecycle()
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            DetectedLine(UiText.KEY_FROM_BACKING, a.backing)
        }
        GhostButton(UiText.KEY_RESET, onReset, color = Studio.TextSecondary)
    }
}

@Composable
private fun DetectedLine(label: String, key: DetectedKey) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("$label: ", style = Studio.BodyDim)
        Text(
            text = when {
                key.valid -> "${key.name} = ${key.relativeName} · ${UiText.confidence(key.score)}"
                key.seconds > 0f -> UiText.KEY_LISTENING
                else -> UiText.KEY_NO_MUSIC_YET
            },
            style = Studio.Value.copy(color = if (key.valid) Studio.Accent else Studio.TextDisabled),
        )
    }
}

internal data class PitchUi(val note: String?, val cents: Int, val target: String?)

internal fun toPitchUi(m: Meters): PitchUi {
    if (m.sungMidi < 0f) return PitchUi(null, 0, null)
    val nearest = m.sungMidi.roundToInt()
    val cents = (((m.sungMidi - nearest) * 100f).roundToInt().coerceIn(-50, 50) / 2) * 2
    val target = if (m.targetMidi >= 0f) NoteNames.note(m.targetMidi.roundToInt()) else null
    return PitchUi(NoteNames.note(nearest), cents, target)
}

/** Live note name and a needle showing how many cents sharp or flat the singer is. */
@Composable
private fun PitchReadout(meters: StateFlow<Meters>) {
    val flow = remember(meters) { meters.map { toPitchUi(it) }.distinctUntilChanged() }
    val pitch by flow.collectAsStateWithLifecycle(initialValue = PitchUi(null, 0, null))
    val needle = when {
        pitch.note == null -> Studio.TextDisabled
        abs(pitch.cents) <= 10 -> Studio.MeterGreen
        abs(pitch.cents) <= 25 -> Studio.MeterYellow
        else -> Studio.MeterRed
    }
    val description = pitch.note?.let { "$it, ${UiText.cents(pitch.cents)}" } ?: UiText.AT_NO_PITCH
    Row(
        Modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) { contentDescription = description },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.width(72.dp)) {
            Text(pitch.note ?: UiText.AT_NO_PITCH, style = Studio.BigValue.copy(fontSize = 30.sp, color = needle), maxLines = 1)
            val target = pitch.target
            Text(
                text = if (target != null && target != pitch.note) "→ $target" else " ",
                style = Studio.Label.copy(fontSize = 11.sp),
                maxLines = 1,
            )
        }
        Spacer(Modifier.width(12.dp))
        Canvas(
            Modifier
                .weight(1f)
                .height(40.dp),
        ) {
            val w = size.width
            val h = size.height
            val mid = w / 2f
            val trackY = h / 2f
            drawLine(Studio.Outline, Offset(0f, trackY), Offset(w, trackY), strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
            for (t in -2..2) {
                val x = mid + t * (w / 2f) / 2f
                val tall = if (t == 0) h * 0.42f else h * 0.22f
                drawLine(
                    if (t == 0) Studio.Accent.copy(alpha = 0.8f) else Studio.OutlineStrong,
                    Offset(x, trackY - tall),
                    Offset(x, trackY + tall),
                    strokeWidth = if (t == 0) 2.dp.toPx() else 1.dp.toPx(),
                )
            }
            if (pitch.note != null) {
                val x = mid + (pitch.cents / 50f) * (w / 2f - 8.dp.toPx())
                drawCircle(needle.copy(alpha = 0.25f), radius = 12.dp.toPx(), center = Offset(x, trackY))
                drawCircle(needle, radius = 7.dp.toPx(), center = Offset(x, trackY))
            }
        }
    }
}

// ---- harmony ----

@Composable
fun HarmonyPanel(
    harmony: HarmonyParams,
    onChange: ((HarmonyParams) -> HarmonyParams) -> Unit,
    modifier: Modifier = Modifier,
) {
    StudioPanel(
        title = UiText.PANEL_HARMONY,
        modifier = modifier,
        accent = Studio.Violet,
        trailing = {
            PanelSwitch(harmony.enabled, { on -> onChange { it.copy(enabled = on) } }, UiText.PANEL_HARMONY)
        },
    ) {
        Column(
            Modifier.alpha(if (harmony.enabled) 1f else 0.45f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            StudioSlider(
                label = UiText.HARMONY_THIRD,
                valueText = UiText.percent(harmony.thirdLevel),
                value = harmony.thirdLevel,
                onValueChange = { v -> onChange { it.copy(thirdLevel = v) } },
                range = 0f..1.2f,
                accent = Studio.Violet,
            )
            StudioSlider(
                label = UiText.HARMONY_FIFTH,
                valueText = UiText.percent(harmony.fifthLevel),
                value = harmony.fifthLevel,
                onValueChange = { v -> onChange { it.copy(fifthLevel = v) } },
                range = 0f..1.2f,
                accent = Studio.Violet,
            )
            Text(UiText.HARMONY_HINT, style = Studio.BodyDim.copy(fontSize = 12.sp))
        }
    }
}

// ---- eq ----

private val BAND_FREQ_RANGES = listOf(40f..400f, 100f..1000f, 200f..5000f, 1000f..10000f, 3000f..16000f)
private const val CURVE_POINTS = 96
private const val CURVE_DB = 18f

@Composable
fun EqPanel(
    eq: EqParams,
    selectedBand: Int,
    onChange: ((EqParams) -> EqParams) -> Unit,
    onSelectBand: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    StudioPanel(
        title = UiText.PANEL_EQ,
        modifier = modifier,
        accent = Studio.Violet,
        trailing = {
            PanelSwitch(eq.enabled, { on -> onChange { it.copy(enabled = on) } }, UiText.PANEL_EQ)
        },
    ) {
        Column(
            Modifier.alpha(if (eq.enabled) 1f else 0.45f),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StudioChip(label = UiText.EQ_BASIC, selected = !eq.pro, onClick = { onChange { it.copy(pro = false) } })
                StudioChip(label = UiText.EQ_PRO, selected = eq.pro, onClick = { onChange { it.copy(pro = true) } })
            }
            EqCurve(eq = eq, highlight = if (eq.pro) selectedBand else -1)
            if (!eq.pro) {
                EqBasicSliders(eq, onChange)
            } else {
                EqProControls(eq, selectedBand, onChange, onSelectBand)
            }
        }
    }
}

@Composable
private fun EqBasicSliders(eq: EqParams, onChange: ((EqParams) -> EqParams) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        val rows = listOf(
            EqParams.BASS to UiText.EQ_BASS,
            EqParams.MID to UiText.EQ_MID,
            EqParams.TREBLE to UiText.EQ_TREBLE,
        )
        rows.forEach { (index, label) ->
            StudioSlider(
                label = label,
                valueText = UiText.dbSigned(eq.bands[index].gainDb),
                value = eq.bands[index].gainDb,
                onValueChange = { v -> onChange { it.withBand(index) { band -> band.copy(gainDb = v) } } },
                range = -EqParams.GAIN_RANGE..EqParams.GAIN_RANGE,
                accent = Studio.Violet,
            )
        }
    }
}

@Composable
private fun EqProControls(
    eq: EqParams,
    selectedBand: Int,
    onChange: ((EqParams) -> EqParams) -> Unit,
    onSelectBand: (Int) -> Unit,
) {
    val index = selectedBand.coerceIn(0, EqParams.BAND_COUNT - 1)
    val band = eq.bands[index]
    val defaults = EqParams.DEFAULT_BANDS[index]
    val freqRange = BAND_FREQ_RANGES[index]
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            EqParams.BAND_NAMES.forEachIndexed { i, name ->
                StudioChip(label = name, selected = i == index, onClick = { onSelectBand(i) })
            }
        }
        VoiceKnobRow {
            Knob(
                value = ln(band.freqHz.coerceIn(freqRange.start, freqRange.endInclusive)),
                onValueChange = { v -> onChange { it.withBand(index) { b -> b.copy(freqHz = exp(v)) } } },
                valueRange = ln(freqRange.start)..ln(freqRange.endInclusive),
                label = UiText.KNOB_FREQ,
                valueText = UiText.hz(band.freqHz),
                defaultValue = ln(defaults.freqHz),
                accent = Studio.Violet,
            )
            Knob(
                value = band.gainDb,
                onValueChange = { v -> onChange { it.withBand(index) { b -> b.copy(gainDb = v) } } },
                valueRange = -EqParams.GAIN_RANGE..EqParams.GAIN_RANGE,
                label = UiText.KNOB_GAIN,
                valueText = UiText.dbSigned(band.gainDb),
                defaultValue = 0f,
                accent = Studio.Violet,
            )
            Knob(
                value = band.q,
                onValueChange = { v -> onChange { it.withBand(index) { b -> b.copy(q = v) } } },
                valueRange = 0.3f..4f,
                label = UiText.KNOB_Q,
                valueText = UiText.q(band.q),
                defaultValue = defaults.q,
                accent = Studio.Violet,
            )
        }
    }
}

@Composable
private fun EqCurve(eq: EqParams, highlight: Int) {
    val curve = remember(eq) { EqMath.curveDb(eq, CURVE_POINTS) }
    val shape = RoundedCornerShape(14.dp)
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(96.dp)
            .clip(shape)
            .background(Studio.Bg)
            .border(1.dp, Studio.Outline, shape),
    ) {
        val w = size.width
        val h = size.height
        val pad = 8.dp.toPx()
        val mid = h / 2f
        fun yOf(db: Float): Float = mid - (db.coerceIn(-CURVE_DB, CURVE_DB) / CURVE_DB) * (mid - pad)
        fun xOf(freq: Double): Float = (w * (ln(freq / EqMath.F_MIN) / ln(EqMath.F_MAX / EqMath.F_MIN))).toFloat()

        for (f in doubleArrayOf(100.0, 1000.0, 10000.0)) {
            drawLine(Studio.Outline, Offset(xOf(f), 0f), Offset(xOf(f), h), strokeWidth = 1.dp.toPx())
        }
        for (db in floatArrayOf(-12f, 12f)) {
            drawLine(Studio.Outline.copy(alpha = 0.10f), Offset(0f, yOf(db)), Offset(w, yOf(db)), strokeWidth = 1.dp.toPx())
        }
        drawLine(Studio.OutlineStrong, Offset(0f, mid), Offset(w, mid), strokeWidth = 1.dp.toPx())

        val path = Path()
        for (i in 0 until CURVE_POINTS) {
            val x = w * i / (CURVE_POINTS - 1)
            val y = yOf(curve[i])
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, Studio.Violet, style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))

        if (eq.pro) {
            for (i in 0 until EqParams.BAND_COUNT) {
                val b = eq.bands[i]
                val c = Offset(xOf(b.freqHz.toDouble()), yOf(b.gainDb))
                val selected = i == highlight
                drawCircle(if (selected) Studio.Accent else Studio.TextSecondary, radius = if (selected) 6.dp.toPx() else 4.dp.toPx(), center = c)
            }
        }
    }
}

// ---- reverb ----

@Composable
fun ReverbPanel(
    reverb: ReverbParams,
    onChange: ((ReverbParams) -> ReverbParams) -> Unit,
    modifier: Modifier = Modifier,
) {
    val defaults = ReverbParams()
    StudioPanel(
        title = UiText.PANEL_REVERB,
        modifier = modifier,
        accent = Studio.Violet,
        trailing = {
            PanelSwitch(reverb.enabled, { on -> onChange { it.copy(enabled = on) } }, UiText.PANEL_REVERB)
        },
    ) {
        Box(Modifier.alpha(if (reverb.enabled) 1f else 0.45f)) {
            VoiceKnobRow {
                Knob(
                    value = reverb.size,
                    onValueChange = { v -> onChange { it.copy(size = v) } },
                    valueRange = 0f..1f,
                    label = UiText.KNOB_SIZE,
                    valueText = UiText.percent(reverb.size),
                    defaultValue = defaults.size,
                    accent = Studio.Violet,
                )
                Knob(
                    value = reverb.damp,
                    onValueChange = { v -> onChange { it.copy(damp = v) } },
                    valueRange = 0f..1f,
                    label = UiText.KNOB_DAMP,
                    valueText = UiText.percent(reverb.damp),
                    defaultValue = defaults.damp,
                    accent = Studio.Violet,
                )
                Knob(
                    value = reverb.mix,
                    onValueChange = { v -> onChange { it.copy(mix = v) } },
                    valueRange = 0f..1f,
                    label = UiText.KNOB_MIX,
                    valueText = UiText.percent(reverb.mix),
                    defaultValue = defaults.mix,
                    accent = Studio.Violet,
                )
            }
        }
    }
}

// ---- presets ----

@Composable
fun PresetPanel(
    presets: List<PresetInfo>,
    loaded: Boolean,
    activeId: String?,
    notice: PresetNotice?,
    onApply: (String) -> Unit,
    onSave: (String) -> Unit,
    onDelete: (String) -> Unit,
    onDismissNotice: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var showSave by rememberSaveable { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf<PresetInfo?>(null) }

    StudioPanel(
        title = UiText.PANEL_PRESETS,
        modifier = modifier,
        accent = Studio.Warning,
        trailing = { GhostButton(UiText.PRESET_SAVE, { showSave = true }, color = Studio.Warning) },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (!loaded) {
                ShimmerBox(Modifier.fillMaxWidth().height(44.dp), RoundedCornerShape(22.dp))
                ShimmerBox(Modifier.fillMaxWidth().height(44.dp), RoundedCornerShape(22.dp))
            } else {
                val builtIn = presets.filter { it.builtIn }
                val user = presets.filter { !it.builtIn }
                PresetGroup(UiText.PRESET_BUILT_IN, builtIn, activeId, onApply)
                if (user.isEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(UiText.PRESET_EMPTY_TITLE, style = Studio.Body)
                        Text(UiText.PRESET_EMPTY_BODY, style = Studio.BodyDim)
                    }
                } else {
                    PresetGroup(UiText.PRESET_YOURS, user, activeId, onApply)
                }
                val active = user.firstOrNull { it.id == activeId }
                if (active != null) {
                    GhostButton(
                        text = "${UiText.PRESET_DELETE} \"${active.name}\"",
                        onClick = { confirmDelete = active },
                        color = Studio.Danger,
                    )
                }
            }
            PresetNoticeLine(notice, onDismissNotice)
        }
    }

    if (showSave) {
        SavePresetDialog(
            onConfirm = { name ->
                showSave = false
                onSave(name)
            },
            onDismiss = { showSave = false },
        )
    }
    confirmDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("${UiText.PRESET_DELETE} \"${target.name}\"?") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = null
                    onDelete(target.id)
                }) { Text(UiText.PRESET_DELETE, color = Studio.Danger) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text(UiText.PRESET_CANCEL) } },
            containerColor = Studio.SurfaceHigh,
        )
    }
}

@Composable
private fun PresetGroup(title: String, items: List<PresetInfo>, activeId: String?, onApply: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, style = Studio.Label.copy(fontSize = 10.sp))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items.forEach { item ->
                StudioChip(label = item.name, selected = item.id == activeId, onClick = { onApply(item.id) })
            }
        }
    }
}

@Composable
private fun PresetNoticeLine(notice: PresetNotice?, onDismiss: () -> Unit) {
    if (notice == null) return
    val (text, tone) = when (notice) {
        is PresetNotice.Saved -> UiText.presetSaved(notice.name) to Tone.Info
        is PresetNotice.Loaded -> UiText.presetLoaded(notice.name) to Tone.Info
        is PresetNotice.Deleted -> UiText.presetDeleted(notice.name) to Tone.Info
        PresetNotice.SaveFailed -> UiText.PRESET_SAVE_FAILED to Tone.Danger
        PresetNotice.LoadFailed -> UiText.PRESET_LOAD_FAILED to Tone.Danger
        PresetNotice.TooNew -> UiText.PRESET_TOO_NEW to Tone.Warning
    }
    InlineMessage(
        text = text,
        tone = tone,
        actionLabel = UiText.DISMISS,
        onAction = onDismiss,
    )
}

@Composable
private fun SavePresetDialog(onConfirm: (String) -> Unit, onDismiss: () -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    val valid = name.trim().isNotEmpty()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(UiText.PRESET_SAVE_TITLE) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(40) },
                label = { Text(UiText.PRESET_NAME_LABEL) },
                singleLine = true,
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { if (valid) onConfirm(name) }),
            )
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(name) }, enabled = valid) { Text(UiText.PRESET_CONFIRM) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(UiText.PRESET_CANCEL) } },
        containerColor = Studio.SurfaceHigh,
    )
}
