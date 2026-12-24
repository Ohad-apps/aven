package com.ohadapps.aven.ui

import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import androidx.media3.common.util.ExperimentalApi
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.CompositionPlayer
import androidx.media3.ui.PlayerView
import com.ohadapps.aven.R
import com.ohadapps.aven.core.FitMode
import com.ohadapps.aven.core.RESOLUTION_PRESETS
import com.ohadapps.aven.core.TextPosition
import com.ohadapps.aven.core.TransitionType
import com.ohadapps.aven.core.fmtTime
import com.ohadapps.aven.media.CompositionBuilder
import com.ohadapps.aven.media.MediaImport
import kotlinx.coroutines.delay

@Composable
fun AvenApp(app: AvenAppState, initialDark: Boolean = false,
            initialScreen: String? = null) {
    var dark by remember { mutableStateOf(initialDark || app.settings.darkMode) }
    var showSettings by remember { mutableStateOf(initialScreen == "settings") }
    var showProjects by remember { mutableStateOf(initialScreen == "projects") }
    var showExport by remember { mutableStateOf(initialScreen == "export") }
    var playheadMs by remember { mutableLongStateOf(0L) }
    var seekRequestMs by remember { mutableStateOf<Long?>(null) }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()) { uris -> app.importUris(uris) }
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("video/mp4")) { uri ->
        if (uri != null) app.exportTo(uri)
    }

    AvenTheme(dark = dark) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
            Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                Column(Modifier.fillMaxSize()) {
                    TopBar(app,
                        onImport = { importLauncher.launch(arrayOf("video/*")) },
                        onSettings = { showSettings = true },
                        onProjects = { showProjects = true },
                        onExport = { showExport = true })
                    Row(Modifier.weight(1f).fillMaxWidth()) {
                        MediaPool(app, Modifier.width(250.dp).fillMaxHeight())
                        Column(Modifier.weight(1f).fillMaxHeight()) {
                            PreviewPane(app, playheadMs,
                                onPlayhead = { playheadMs = it },
                                seekRequestMs = seekRequestMs,
                                onSeekConsumed = { seekRequestMs = null },
                                modifier = Modifier.weight(1f).fillMaxWidth())
                            ChatPane(app, Modifier.fillMaxWidth().height(170.dp))
                        }
                    }
                    SegmentToolbar(app, playheadMs)
                    TimelinePane(app, playheadMs) { segId, startMs ->
                        app.selectedSegmentId = segId
                        app.injectChip("[מקטע ${segId.removePrefix("S")}]")
                        seekRequestMs = startMs
                        playheadMs = startMs
                    }
                    if (app.status.isNotBlank()) {
                        Text(app.status, style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.fillMaxWidth()
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .padding(horizontal = 12.dp, vertical = 4.dp))
                    }
                }
            }
        }
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        if (showSettings) SettingsDialog(app, dark,
            onDarkChange = { dark = it; app.settings.darkMode = it },
            onClose = { showSettings = false })
        if (showProjects) ProjectsDialog(app, onClose = { showProjects = false })
        if (showExport) ExportDialog(app,
            onPickDestination = {
                showExport = false
                exportLauncher.launch("${app.state.name}.mp4")
            },
            onClose = { showExport = false })
        }
    }
}

@Composable
private fun TopBar(app: AvenAppState, onImport: () -> Unit, onSettings: () -> Unit,
                   onProjects: () -> Unit, onExport: () -> Unit) {
    val state = app.state
    Row(
        Modifier.fillMaxWidth().background(SageDark).padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Image(painterResource(R.drawable.ic_launcher_foreground), contentDescription = "aven",
            modifier = Modifier.size(36.dp).clip(RoundedCornerShape(8.dp)))
        Column {
            Text("aven", color = WarmWhite, fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Text("${state.name} • \u2066${state.width}×${state.height} ${state.fps}fps\u2069",
                color = WarmWhite.copy(alpha = 0.8f), fontSize = 11.sp)
        }
        Spacer(Modifier.weight(1f))
        if (app.busy) CircularProgressIndicator(Modifier.size(20.dp), color = WarmWhite)
        OutlinedButton(onClick = { app.op { app.engine.undo() } },
            enabled = app.engine.canUndo) { Text("↩ בטל", color = WarmWhite) }
        OutlinedButton(onClick = { app.op { app.engine.redo() } },
            enabled = app.engine.canRedo) { Text("↪ שחזר", color = WarmWhite) }
        TextButton(onClick = onProjects) { Text("פרויקטים", color = WarmWhite) }
        TextButton(onClick = onImport) { Text("+ סרטונים", color = WarmWhite) }
        TextButton(onClick = onSettings) { Text("הגדרות", color = WarmWhite) }
        Button(onClick = onExport) { Text("ייצוא MP4") }
    }
}

@Composable
private fun MediaPool(app: AvenAppState, modifier: Modifier) {
    val state = app.state
    val context = LocalContext.current
    Column(modifier.background(MaterialTheme.colorScheme.surface).padding(8.dp)) {
        Text("גלריה", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(6.dp))
        if (state.clips.isEmpty()) {
            Text("אין סרטונים עדיין.\nייבא סרטון או צור סרטון לדוגמה.",
                style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(8.dp))
            Button(onClick = { app.addDemoClip() }) { Text("צור סרטון לדוגמה") }
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(state.clips, key = { it.id }) { clip ->
                val selected = app.selectedClipId == clip.id
                Card(
                    modifier = Modifier.fillMaxWidth()
                        .border(if (selected) 2.dp else 0.dp, Sage, RoundedCornerShape(12.dp))
                        .clickable {
                            app.selectedClipId = clip.id
                            app.injectChip("[סרטון ${clip.id.removePrefix("C")}]")
                        },
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant),
                ) {
                    Column(Modifier.padding(8.dp)) {
                        val thumbFile = remember(clip.uri) {
                            MediaImport.thumbnailFile(context, clip.uri)
                        }
                        val thumb = remember(clip.uri, app.state) {
                            if (thumbFile.exists())
                                BitmapFactory.decodeFile(thumbFile.absolutePath) else null
                        }
                        if (thumb != null) {
                            Image(thumb.asImageBitmap(), contentDescription = clip.displayName,
                                modifier = Modifier.fillMaxWidth().height(90.dp)
                                    .clip(RoundedCornerShape(8.dp)),
                                contentScale = ContentScale.Crop)
                        }
                        if (clip.id in app.missingClipIds) {
                            Text("⚠ הקובץ חסר או בלי הרשאה. ייבא מחדש.",
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodySmall)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Surface(color = SageDark, shape = RoundedCornerShape(6.dp)) {
                                Text(clip.id, color = WarmWhite, fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                            }
                            Spacer(Modifier.width(6.dp))
                            Text("${clip.displayName} • ${fmtTime(clip.durationMs)}",
                                style = MaterialTheme.typography.bodySmall, maxLines = 2)
                        }
                        var desc by remember(clip.id, clip.description) {
                            mutableStateOf(clip.description)
                        }
                        OutlinedTextField(desc, { desc = it },
                            label = { Text("תיאור בעברית") },
                            modifier = Modifier.fillMaxWidth(), singleLine = true)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedButton(onClick = {
                                app.op {
                                    app.engine.setClipDescription(clip.id, desc)
                                    "תיאור ${clip.id} נשמר"
                                }
                            }) { Text("שמור תיאור") }
                            Button(onClick = { app.op { app.engine.addClip(clip.id) } }) {
                                Text("+ לטיימליין")
                            }
                        }
                        TextButton(onClick = { app.op { app.engine.removeClipFromPool(clip.id) } }) {
                            Text("הסר מהגלריה")
                        }
                    }
                }
            }
        }
    }
}

@OptIn(UnstableApi::class, ExperimentalApi::class)
@Composable
private fun PreviewPane(app: AvenAppState, playheadMs: Long, onPlayhead: (Long) -> Unit,
                        seekRequestMs: Long?, onSeekConsumed: () -> Unit, modifier: Modifier) {
    val context = LocalContext.current
    val state = app.state
    var isPlaying by remember { mutableStateOf(false) }
    var playerError by remember { mutableStateOf<String?>(null) }
    val player = remember { CompositionPlayer.Builder(context).build() }

    DisposableEffect(Unit) {
        onDispose { player.release() }
    }
    LaunchedEffect(state) {
        delay(250)
        if (state.segments.isEmpty()) {
            player.stop(); player.clearMediaItems(); return@LaunchedEffect
        }
        val pos = player.currentPosition.coerceAtLeast(0)
        val wasPlaying = player.isPlaying
        runCatching {
            player.setComposition(CompositionBuilder.build(state))
            player.prepare()
            player.seekTo(pos.coerceAtMost(state.totalDurationMs))
            if (wasPlaying) player.play()
            playerError = null
        }.onFailure { playerError = "שגיאת תצוגה מקדימה: ${it.message}" }
    }
    LaunchedEffect(seekRequestMs) {
        seekRequestMs?.let { player.seekTo(it); onSeekConsumed() }
    }
    LaunchedEffect(Unit) {
        while (true) {
            delay(200)
            isPlaying = player.isPlaying
            if (player.playbackState != Player.STATE_IDLE) {
                onPlayhead(player.currentPosition.coerceAtLeast(0))
            }
        }
    }

    Column(modifier.background(Color.Black)) {
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            if (state.segments.isEmpty()) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Image(painterResource(R.drawable.ic_launcher_foreground),
                        contentDescription = null, modifier = Modifier.size(110.dp))
                    Text("הטיימליין ריק", color = WarmWhite,
                        style = MaterialTheme.typography.titleMedium)
                    Text("ייבא סרטון, או בקש מהסוכן לערוך", color = WarmWhite.copy(alpha = 0.75f))
                }
            } else {
                AndroidView(
                    factory = { ctx ->
                        PlayerView(ctx).apply {
                            useController = false
                            this.player = player
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            }
            playerError?.let {
                Text(it, color = Color(0xFFFFB4A2),
                    modifier = Modifier.align(Alignment.BottomCenter).padding(8.dp))
            }
        }
        Row(
            Modifier.fillMaxWidth().background(SageDark)
                .padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Text("${fmtTime(playheadMs)} / ${fmtTime(state.totalDurationMs)}",
                    color = WarmWhite, fontSize = 12.sp)
            }
            Slider(
                value = if (state.totalDurationMs > 0)
                    playheadMs.toFloat() / state.totalDurationMs else 0f,
                onValueChange = { f ->
                    val ms = (f * state.totalDurationMs).toLong()
                    player.seekTo(ms); onPlayhead(ms)
                },
                modifier = Modifier.weight(1f),
                enabled = state.segments.isNotEmpty(),
            )
            OutlinedButton(onClick = {
                val ms = (playheadMs - 1000L / state.fps.coerceAtLeast(1)).coerceAtLeast(0)
                player.seekTo(ms); onPlayhead(ms)
            }) { Text("⏮", color = WarmWhite) }
            Button(onClick = {
                if (player.isPlaying) player.pause() else player.play()
            }, enabled = state.segments.isNotEmpty()) {
                Text(if (isPlaying) "⏸ השהה" else "▶ נגן")
            }
            OutlinedButton(onClick = {
                val ms = (playheadMs + 1000L / state.fps.coerceAtLeast(1))
                    .coerceAtMost(state.totalDurationMs)
                player.seekTo(ms); onPlayhead(ms)
            }) { Text("⏭", color = WarmWhite) }
        }
    }
}

@Composable
private fun ChatPane(app: AvenAppState, modifier: Modifier) {
    var input by remember { mutableStateOf("") }
    Column(modifier.background(MaterialTheme.colorScheme.surface).padding(8.dp)) {
        val modeLabel = when {
            app.settings.useLocalParser && app.settings.hasApiKey ->
                "מפענח מקומי לפקודות פשוטות + מודל ${app.settings.model}"
            app.settings.useLocalParser -> "מפענח מקומי בלבד (אין מפתח API)"
            else -> "מודל ${app.settings.model}"
        }
        Text("צ׳אט עם הסוכן • $modeLabel", style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        LazyColumn(Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            items(app.chat) { msg ->
                val bg = when (msg.role) {
                    "user" -> Sage.copy(alpha = 0.35f)
                    "agent" -> MaterialTheme.colorScheme.surfaceVariant
                    "local" -> Color(0xFFE3EAD9)
                    else -> Color.Transparent
                }
                Surface(color = bg, shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()) {
                    Text(msg.text, style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                }
            }
        }
        if (app.chips.isNotEmpty()) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.horizontalScroll(rememberScrollState())) {
                app.chips.forEach { chip ->
                    FilterChip(selected = true, onClick = { app.chips.remove(chip) },
                        label = { Text("$chip ✕") })
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedTextField(input, { input = it },
                placeholder = { Text("למשל: חתוך [מקטע 1] בשנייה 3 ושים טקסט \"התחלה\"") },
                modifier = Modifier.weight(1f), singleLine = false, maxLines = 2)
            if (app.busy) {
                OutlinedButton(onClick = { app.stopChat() }) { Text("עצור") }
            }
            Button(onClick = {
                app.sendChat(input); input = ""
            }, enabled = !app.busy) { Text("שלח") }
        }
    }
}

@Composable
private fun SegmentToolbar(app: AvenAppState, playheadMs: Long) {
    val state = app.state
    val seg = state.segments.firstOrNull { it.id == app.selectedSegmentId }
    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant)
            .horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (seg == null) {
            Text("בחר מקטע בטיימליין כדי לערוך אותו ידנית",
                style = MaterialTheme.typography.bodySmall)
            return@Row
        }
        Text("${seg.id} • ${seg.clipId} • ${fmtTime(seg.timelineDurationMs)} • ${seg.speed}x" +
            if (seg.muted) " • מושתק" else "",
            fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodySmall)
        TextButton(onClick = {
            val starts = state.segmentStartsMs()
            val idx = state.segments.indexOf(seg)
            val atSec = (playheadMs - starts[idx]) / 1000.0
            app.op { app.engine.splitSegment(seg.id, atSec) }
        }) { Text("✂ פצל בראש הנגן") }
        TextButton(onClick = {
            app.op { app.engine.trimSegment(seg.id, trimStartSec = 0.5) }
        }) { Text("קצר התחלה 0.5ש") }
        TextButton(onClick = {
            app.op { app.engine.trimSegment(seg.id, trimEndSec = 0.5) }
        }) { Text("קצר סוף 0.5ש") }
        TextButton(onClick = {
            val speeds = listOf(0.25f, 0.5f, 1f, 1.5f, 2f, 4f)
            val next = speeds.firstOrNull { it > seg.speed } ?: speeds.first()
            app.op { app.engine.setSegmentSpeed(seg.id, next) }
        }) { Text("מהירות") }
        TextButton(onClick = {
            app.op { app.engine.setSegmentAudio(seg.id, muted = !seg.muted) }
        }) { Text(if (seg.muted) "בטל השתקה" else "השתק") }
        TextButton(onClick = {
            val next = when (seg.transitionAfter) {
                TransitionType.NONE -> TransitionType.FADE
                TransitionType.FADE -> TransitionType.CROSSFADE
                TransitionType.CROSSFADE -> TransitionType.NONE
            }
            app.op { app.engine.setTransition(seg.id, next, 500) }
        }) { Text("מעבר: ${seg.transitionAfter}") }
        var textInput by remember(seg.id) { mutableStateOf("") }
        OutlinedTextField(textInput, { textInput = it },
            placeholder = { Text("טקסט על המקטע") },
            modifier = Modifier.width(170.dp), singleLine = true)
        TextButton(onClick = {
            app.op { app.engine.addTextOverlay(seg.id, textInput, 0.0, 3.0, TextPosition.BOTTOM) }
            textInput = ""
        }) { Text("+ טקסט") }
        TextButton(onClick = {
            val idx = state.segments.indexOf(seg)
            if (idx > 0) app.op {
                app.engine.moveSegment(seg.id, "before", state.segments[idx - 1].id)
            }
        }) { Text("הזז קודם") }
        TextButton(onClick = {
            val idx = state.segments.indexOf(seg)
            if (idx < state.segments.lastIndex) app.op {
                app.engine.moveSegment(seg.id, "after", state.segments[idx + 1].id)
            }
        }) { Text("הזז אחר כך") }
        Text("עוצמה ${seg.volumePercent}%", style = MaterialTheme.typography.bodySmall)
        Slider(value = seg.volumePercent.toFloat(),
            onValueChange = { v ->
                app.op { app.engine.setSegmentAudio(seg.id, volumePercent = v.toInt()) }
            },
            valueRange = 0f..200f, modifier = Modifier.width(110.dp))
        TextButton(onClick = {
            app.op {
                app.engine.setSegmentAudio(seg.id,
                    fadeInMs = if (seg.fadeInMs > 0) 0 else 500,
                    fadeOutMs = if (seg.fadeOutMs > 0) 0 else 500)
            }
        }) { Text("דהיות שמע") }
        state.overlays.filter { it.segmentId == seg.id }.forEach { ov ->
            FilterChip(selected = true,
                onClick = { app.op { app.engine.removeTextOverlay(ov.id) } },
                label = { Text("${ov.id}: ${ov.text} ✕") })
        }
        TextButton(onClick = { app.op { app.engine.deleteSegments(listOf(seg.id)) } }) {
            Text("מחק מקטע")
        }
    }
}

@Composable
private fun TimelinePane(app: AvenAppState, playheadMs: Long,
                         onSegmentClick: (String, Long) -> Unit) {
    val state = app.state
    var pxPerSec by remember { mutableFloatStateOf(36f) }
    Column(
        Modifier.fillMaxWidth().height(118.dp)
            .background(MaterialTheme.colorScheme.surface).padding(6.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("טיימליין", style = MaterialTheme.typography.labelMedium)
            TextButton(onClick = { pxPerSec = (pxPerSec * 1.4f).coerceAtMost(240f) }) {
                Text("זום +")
            }
            TextButton(onClick = { pxPerSec = (pxPerSec / 1.4f).coerceAtLeast(8f) }) {
                Text("זום −")
            }
            Spacer(Modifier.weight(1f))
            Text("אורך כולל ${fmtTime(state.totalDurationMs)}",
                style = MaterialTheme.typography.bodySmall)
        }
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Box(Modifier.fillMaxWidth().weight(1f)
                .horizontalScroll(rememberScrollState())) {
                val starts = state.segmentStartsMs()
                val totalWidth = maxOf(
                    (state.totalDurationMs / 1000f * pxPerSec).dp, 300.dp)
                Column(Modifier.width(totalWidth)) {
                    // ruler
                    Box(Modifier.fillMaxWidth().height(16.dp)
                        .pointerInput(Unit) {
                            detectTransformGestures { _, _, zoom, _ ->
                                pxPerSec = (pxPerSec * zoom).coerceIn(8f, 240f)
                            }
                        }) {
                        val totalSec = (state.totalDurationMs / 1000).toInt()
                        val step = when {
                            pxPerSec > 90 -> 1
                            pxPerSec > 35 -> 5
                            else -> 10
                        }
                        var s = 0
                        while (s <= totalSec) {
                            Text(fmtTime(s * 1000L), fontSize = 9.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.offset(x = (s * pxPerSec).dp))
                            s += step
                        }
                    }
                    Row(Modifier.fillMaxWidth().height(56.dp),
                        horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        state.segments.forEachIndexed { index, seg ->
                            val w = maxOf((seg.timelineDurationMs / 1000f * pxPerSec).dp, 54.dp)
                            val selected = app.selectedSegmentId == seg.id
                            var dragOffsetDp by remember(seg.id) { mutableFloatStateOf(0f) }
                            val density = LocalDensity.current.density
                            Box(
                                Modifier.offset(x = dragOffsetDp.dp)
                                    .width(w).fillMaxHeight()
                                    .pointerInput(seg.id, pxPerSec, state.segments) {
                                        detectDragGesturesAfterLongPress(
                                            onDragEnd = {
                                                val widthsPx = state.segments.map {
                                                    maxOf(it.timelineDurationMs / 1000f * pxPerSec,
                                                        54f * density)
                                                }
                                                var acc = 0f
                                                var target = index
                                                val center = widthsPx.take(index).sum() +
                                                    widthsPx[index] / 2 + dragOffsetDp * density
                                                for (i in widthsPx.indices) {
                                                    if (center >= acc &&
                                                        center < acc + widthsPx[i]) target = i
                                                    acc += widthsPx[i]
                                                }
                                                if (center >= acc) target = widthsPx.lastIndex
                                                dragOffsetDp = 0f
                                                if (target != index) {
                                                    val ref = state.segments[target]
                                                    app.op {
                                                        app.engine.moveSegment(seg.id,
                                                            if (target > index) "after" else "before",
                                                            ref.id)
                                                    }
                                                }
                                            },
                                            onDragCancel = { dragOffsetDp = 0f },
                                            onDrag = { change, dragAmount ->
                                                change.consume()
                                                dragOffsetDp += dragAmount.x / density
                                            })
                                    }
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (index % 2 == 0) Sage else SageDark)
                                    .border(if (selected) 3.dp else 0.dp,
                                        MaterialTheme.colorScheme.onBackground,
                                        RoundedCornerShape(8.dp))
                                    .clickable { onSegmentClick(seg.id, starts[index]) }
                                    .padding(4.dp)
                            ) {
                                Column {
                                    Text("${seg.id} • ${seg.clipId}", color = WarmWhite,
                                        fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                    Text(fmtTime(seg.timelineDurationMs), color = WarmWhite,
                                        fontSize = 10.sp)
                                    if (seg.transitionAfter != TransitionType.NONE) {
                                        Text("◐ ${seg.transitionAfter}", color = WarmWhite,
                                            fontSize = 9.sp)
                                    }
                                }
                            }
                        }
                        if (state.segments.isEmpty()) {
                            Text("אין מקטעים", style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(8.dp))
                        }
                    }
                }
                // playhead
                Box(Modifier.offset(x = (playheadMs / 1000f * pxPerSec).dp)
                    .width(2.dp).fillMaxHeight().background(Color(0xFFB3202C)))
            }
        }
    }
}

@Composable
private fun SettingsDialog(app: AvenAppState, dark: Boolean,
                           onDarkChange: (Boolean) -> Unit, onClose: () -> Unit) {
    var baseUrl by remember { mutableStateOf(app.settings.baseUrl) }
    var model by remember { mutableStateOf(app.settings.model) }
    var apiKey by remember { mutableStateOf("") }
    var localParser by remember { mutableStateOf(app.settings.useLocalParser) }
    var models by remember { mutableStateOf<List<String>>(emptyList()) }
    var probeResult by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }

    AlertDialog(onDismissRequest = onClose,
        title = { Text("הגדרות BYOK") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("המפתח נשמר מוצפן על הטאבלט בלבד ולא עוזב אותו. " +
                    "שום פריים או קובץ וידאו לא נשלח לשרת, רק טקסט הפקודה וסיכום המזהים.",
                    style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(baseUrl, { baseUrl = it }, label = { Text("Base URL") },
                    modifier = Modifier.fillMaxWidth(), singleLine = true)
                OutlinedTextField(model, { model = it }, label = { Text("מודל") },
                    modifier = Modifier.fillMaxWidth(), singleLine = true)
                OutlinedTextField(apiKey, { apiKey = it },
                    label = {
                        Text(if (app.settings.hasApiKey) "מפתח API (מוגדר, הזן כדי להחליף)"
                        else "מפתח API")
                    },
                    modifier = Modifier.fillMaxWidth(), singleLine = true,
                    visualTransformation = PasswordVisualTransformation())
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = {
                        app.settings.baseUrl = baseUrl
                        app.settings.model = model
                        if (apiKey.isNotBlank()) app.settings.setApiKey(apiKey)
                        message = "נשמר ✓"
                    }) { Text("שמור") }
                    OutlinedButton(onClick = {
                        app.settings.setApiKey("")
                        message = "המפתח נמחק"
                    }) { Text("מחק מפתח") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = {
                        app.settings.baseUrl = baseUrl
                        if (apiKey.isNotBlank()) app.settings.setApiKey(apiKey)
                        app.listModels { list, err ->
                            models = list
                            message = err ?: "נטענו ${list.size} מודלים"
                        }
                    }) { Text("טען רשימת מודלים") }
                    OutlinedButton(onClick = {
                        app.settings.baseUrl = baseUrl
                        if (apiKey.isNotBlank()) app.settings.setApiKey(apiKey)
                        probeResult = "בודק את $model…"
                        app.probeModel(model) { probeResult = it }
                    }) { Text("בדוק מודל") }
                }
                if (probeResult.isNotBlank()) Text(probeResult,
                    style = MaterialTheme.typography.bodySmall)
                if (message.isNotBlank()) Text(message,
                    style = MaterialTheme.typography.bodySmall)
                models.take(30).forEach { m ->
                    TextButton(onClick = { model = m }) { Text(m) }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("מפענח מקומי לפקודות פשוטות", Modifier.weight(1f))
                    Switch(localParser, {
                        localParser = it; app.settings.useLocalParser = it
                    })
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("מצב כהה", Modifier.weight(1f))
                    Switch(dark, onDarkChange)
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("סגור") } })
}

@Composable
private fun ProjectsDialog(app: AvenAppState, onClose: () -> Unit) {
    var projects by remember { mutableStateOf<List<com.ohadapps.aven.data.ProjectEntity>>(emptyList()) }
    var name by remember { mutableStateOf(app.state.name) }
    LaunchedEffect(Unit) { projects = app.listProjects() }
    AlertDialog(onDismissRequest = onClose,
        title = { Text("פרויקטים") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(name, { name = it }, label = { Text("שם הפרויקט") },
                        modifier = Modifier.weight(1f), singleLine = true)
                    OutlinedButton(onClick = {
                        app.op { app.engine.renameProject(name); "השם עודכן" }
                    }) { Text("שמור שם") }
                }
                Button(onClick = { app.newProject(); onClose() }) { Text("פרויקט חדש") }
                projects.forEach { p ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(p.name, Modifier.weight(1f))
                        TextButton(onClick = { app.openProject(p.id); onClose() }) {
                            Text("פתח")
                        }
                        TextButton(onClick = {
                            app.deleteProject(p.id)
                            projects = projects.filter { it.id != p.id }
                        }) { Text("מחק") }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("סגור") } })
}

@Composable
private fun ExportDialog(app: AvenAppState, onPickDestination: () -> Unit,
                         onClose: () -> Unit) {
    val state = app.state
    AlertDialog(onDismissRequest = onClose,
        title = { Text("ייצוא MP4") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("רזולוציית פרויקט:", style = MaterialTheme.typography.labelMedium)
                RESOLUTION_PRESETS.forEach { preset ->
                    FilterChip(
                        selected = state.width == preset.width && state.height == preset.height,
                        onClick = {
                            app.op {
                                app.engine.setResolution(preset.width, preset.height, preset.fps)
                                "רזולוציה ${preset.label}"
                            }
                        },
                        label = { Text(preset.label) })
                }
                var customW by remember(state.width) { mutableStateOf(state.width.toString()) }
                var customH by remember(state.height) { mutableStateOf(state.height.toString()) }
                var customFps by remember(state.fps) { mutableStateOf(state.fps.toString()) }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(customW, { customW = it }, label = { Text("רוחב") },
                        modifier = Modifier.width(100.dp), singleLine = true)
                    OutlinedTextField(customH, { customH = it }, label = { Text("גובה") },
                        modifier = Modifier.width(100.dp), singleLine = true)
                    OutlinedTextField(customFps, { customFps = it }, label = { Text("fps") },
                        modifier = Modifier.width(80.dp), singleLine = true)
                    OutlinedButton(onClick = {
                        val w = customW.toIntOrNull(); val h = customH.toIntOrNull()
                        val f = customFps.toIntOrNull()
                        if (w != null && h != null && f != null) app.op {
                            app.engine.setResolution(w, h, f); "רזולוציה ${w}×$h $f fps"
                        }
                    }) { Text("החל") }
                }
                Text("התאמת תמונה:", style = MaterialTheme.typography.labelMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(state.fitMode == FitMode.FIT,
                        { app.op { app.engine.setFitMode(FitMode.FIT); "FIT" } },
                        label = { Text("FIT") })
                    FilterChip(state.fitMode == FitMode.FILL,
                        { app.op { app.engine.setFitMode(FitMode.FILL); "FILL" } },
                        label = { Text("FILL") })
                    FilterChip(state.fitMode == FitMode.BLUR_BG,
                        { app.op { app.engine.setFitMode(FitMode.BLUR_BG); "רקע מטושטח" } },
                        label = { Text("רקע מטושטח") })
                }
                if (state.width >= 3840) {
                    Text("⚠ ייצוא 4K לוקח זמן, מחמם את הטאבלט ותופס הרבה מקום. " +
                        "אם המקודד במכשיר לא תומך ב־4K, הייצוא ייכשל בגלוי ולא ירד בשקט לרזולוציה נמוכה.",
                        style = MaterialTheme.typography.bodySmall)
                }
                Text("קובץ חדש בלבד, המקור לא נגע. מעבר הדהייה ההדדית מיוצא כדהייה דרך שחור, " +
                    "כי מנוע העריכה לא תומך בהדהייה הדדית אמיתית בין מקטעים.",
                    style = MaterialTheme.typography.bodySmall)
                app.exportProgress?.let { progress ->
                    Text("מייצא… $progress%")
                    androidx.compose.material3.LinearProgressIndicator(
                        progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
                    OutlinedButton(onClick = { app.cancelExport() }) { Text("בטל ייצוא") }
                }
                if (app.exportMessage.isNotBlank()) Text(app.exportMessage,
                    style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            Button(onClick = onPickDestination, enabled = app.exportProgress == null) {
                Text("בחר יעד וייצא")
            }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("סגור") } })
}
