package com.tapandpass.ui

import android.os.Build
import android.view.HapticFeedbackConstants
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tapandpass.AppState
import com.tapandpass.Connection
import com.tapandpass.Folder
import com.tapandpass.Missing
import com.tapandpass.Options
import com.tapandpass.R
import com.tapandpass.core.FileInfo
import com.tapandpass.core.OutgoingFile
import com.tapandpass.core.Phase
import com.tapandpass.core.Result

interface Actions {
    fun fix(missing: Missing)
    fun pick()
    fun unselect(file: OutgoingFile)
    fun setBluetoothOnly(value: Boolean)
    fun send()
    fun accept()
    fun reject()
    fun cancel()
    fun dismiss()
    fun disconnect()
    fun openDownloads()
    fun clearNotice()
    fun pickFolder()
    fun pickFolderFor(index: Int)
    fun useDownloads()
    fun setName(value: String)
    fun setChooseEach(value: Boolean)
    fun finishWelcome()
}

@Composable
fun AppScreen(state: AppState, missing: Missing?, actions: Actions, options: Options = Options(welcomed = true)) {
    var settings by rememberSaveable { mutableStateOf(false) }
    val view = LocalView.current
    val connected = state.connection is Connection.Connected
    LaunchedEffect(connected) {
        if (connected) view.performHapticFeedback(if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.LONG_PRESS)
    }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.safeDrawingPadding().padding(horizontal = 24.dp, vertical = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            state.notice?.let { NoticeBar(Texts.notice(it), actions::clearNotice) }
            val c = state.connection
            when (val p = state.phase) {
                is Phase.Finished -> Finished(p, state.saved, actions)
                is Phase.Incoming -> Incoming(p, c, state, options, actions)
                is Phase.Offering -> Busy(stringResource(R.string.waiting_title), stringResource(R.string.waiting_detail, Texts.peer(c)), actions)
                is Phase.Preparing -> Busy(stringResource(R.string.preparing_title), stringResource(R.string.preparing_detail), actions)
                is Phase.Transferring -> Transferring(p, c, actions)
                else -> when {
                    c is Connection.Connected -> Connected(state, c, actions)
                    c == Connection.Waiting && !options.welcomed && missing != Missing.NFC_HARDWARE -> OptionsPage(
                        stringResource(R.string.welcome_title, stringResource(R.string.app_name)), stringResource(R.string.welcome_detail),
                        stringResource(R.string.continue_button), options, actions, actions::finishWelcome,
                    )
                    c == Connection.Waiting && settings -> {
                        BackHandler { settings = false }
                        OptionsPage(stringResource(R.string.settings), null, stringResource(R.string.done), options, actions) { settings = false }
                    }
                    missing != null -> Setup(missing, actions)
                    else -> {
                        if (c == Connection.Waiting) TextButton({ settings = true }, Modifier.align(Alignment.End)) { Text(stringResource(R.string.settings)) }
                        Home(state, actions)
                    }
                }
            }
        }
    }
}

/** Bottom card. Tapping outside closes it, unless there is an offer to answer. */
@Composable
fun PopupScreen(state: AppState, missing: Missing?, actions: Actions, sharing: Boolean, options: Options = Options(), close: () -> Unit) {
    val view = LocalView.current
    val c = state.connection
    LaunchedEffect(c is Connection.Connected) {
        if (c is Connection.Connected) view.performHapticFeedback(if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.LONG_PRESS)
    }
    CompositionLocalProvider(LocalCompact provides true) {
        Box(
            Modifier.fillMaxSize().pointerInput(state.phase is Phase.Incoming) {
                if (state.phase !is Phase.Incoming) detectTapGestures { close() }
            }.safeDrawingPadding().padding(12.dp),
            contentAlignment = Alignment.BottomCenter,
        ) {
            Surface(
                Modifier.widthIn(max = 480.dp).fillMaxWidth().pointerInput(Unit) { detectTapGestures { } },
                shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.background,
            ) {
                Column(Modifier.padding(24.dp)) {
                    when (val p = state.phase) {
                        is Phase.Finished -> Finished(p, state.saved, actions)
                        is Phase.Incoming -> Incoming(p, c, state, options, actions)
                        is Phase.Offering -> Busy(stringResource(R.string.waiting_title), stringResource(R.string.waiting_detail, Texts.peer(c)), actions)
                        is Phase.Preparing -> Busy(stringResource(R.string.preparing_title), stringResource(R.string.preparing_detail), actions)
                        is Phase.Transferring -> Transferring(p, c, actions, hide = close)
                        else -> when {
                            c is Connection.Connected -> Connected(state, c, actions)
                            missing != null -> Setup(missing, actions)
                            sharing && c == Connection.Waiting -> Page({ SecondaryButton(stringResource(R.string.cancel), close) }) {
                                Heading(stringResource(R.string.home_title), state.notice?.let { Texts.notice(it) } ?: stringResource(R.string.share_detail))
                                Selection(state, actions)
                            }
                            state.notice != null -> Page({ PrimaryButton(stringResource(R.string.close), close) }) { Heading(Texts.notice(state.notice), stringResource(R.string.retry_detail)) }
                            else -> Page({ SecondaryButton(stringResource(R.string.cancel), close) }) {
                                Heading(stringResource(R.string.connecting_title), stringResource(R.string.connecting_detail))
                                LinearProgressIndicator(Modifier.fillMaxWidth())
                            }
                        }
                    }
                }
            }
        }
    }
}

private val LocalCompact = staticCompositionLocalOf { false }

@Composable
private fun ColumnScope.Home(state: AppState, actions: Actions) = Page(
    buttons = { PickButton(state, actions) },
) {
    val connecting = state.connection == Connection.Connecting
    Phones(if (connecting) 1f else null)
    when {
        connecting -> Heading(stringResource(R.string.connecting_title), stringResource(R.string.connecting_detail))
        !state.discoverable -> Heading(stringResource(R.string.radio_title), stringResource(R.string.radio_detail))
        else -> Heading(stringResource(R.string.home_title), stringResource(R.string.home_detail))
    }
    Selection(state, actions)
}

@Composable
private fun ColumnScope.Connected(state: AppState, c: Connection.Connected, actions: Actions) = Page(
    buttons = {
        if (state.selected.isNotEmpty()) state.selected.size.let { PrimaryButton(pluralStringResource(R.plurals.send_files, it, it), actions::send) }
        PickButton(state, actions)
        TextButton(actions::disconnect) { Text(stringResource(R.string.disconnect)) }
    },
) {
    if (state.selected.isEmpty()) Phones(1f)
    Heading(stringResource(R.string.connected_title, Texts.peer(c)), stringResource(R.string.connected_detail))
    val spoken = stringResource(R.string.code_label, c.code.toList().joinToString(" "))
    Text(
        c.code, fontSize = 44.sp, fontWeight = FontWeight.Bold, letterSpacing = 8.sp,
        modifier = Modifier.semantics { contentDescription = spoken },
    )
    Selection(state, actions)
}

@Composable
private fun ColumnScope.Incoming(p: Phase.Incoming, c: Connection, state: AppState, options: Options, actions: Actions) = Page(
    buttons = {
        PrimaryButton(stringResource(R.string.accept), actions::accept)
        SecondaryButton(stringResource(R.string.reject), actions::reject)
    },
) {
    Heading(stringResource(R.string.incoming_title, Texts.peer(c)), Texts.summary(p.files))
    (c as? Connection.Connected)?.let { Text(stringResource(R.string.code_label, it.code), color = MaterialTheme.colorScheme.onSurfaceVariant) }
    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        itemsIndexed(p.files) { index, file ->
            if (!options.chooseEach) FileRow(file)
            else FileRow(file, Texts.folder(state.destinations[index] ?: options.folder)) {
                val change = stringResource(R.string.change_folder_of, file.name)
                TextButton({ actions.pickFolderFor(index) }, Modifier.semantics { contentDescription = change }) { Text(stringResource(R.string.change)) }
            }
        }
    }
}

@Composable
private fun ColumnScope.Busy(title: String, detail: String, actions: Actions) = Page(
    buttons = { SecondaryButton(stringResource(R.string.cancel), actions::cancel) },
) {
    Phones(1f)
    Heading(title, detail)
    LinearProgressIndicator(Modifier.fillMaxWidth())
}

@Composable
private fun ColumnScope.Transferring(p: Phase.Transferring, c: Connection, actions: Actions, hide: (() -> Unit)? = null) = Page(
    buttons = {
        hide?.let { PrimaryButton(stringResource(R.string.keep_in_background), it) }
        SecondaryButton(stringResource(R.string.cancel), actions::cancel)
    },
) {
    val fraction = if (p.totalBytes == 0L) 1f else p.bytes.toFloat() / p.totalBytes
    val shown by animateFloatAsState(fraction, label = "progress")
    Heading(
        stringResource(if (p.outgoing) R.string.sending_title else R.string.receiving_title, Texts.peer(c)),
        stringResource(R.string.file_progress, p.fileNumber, p.fileCount),
    )
    Text(Texts.percent(fraction), fontSize = if (LocalCompact.current) 48.sp else 72.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
    LinearProgressIndicator({ shown }, Modifier.fillMaxWidth().height(12.dp))
    Text(p.fileName, maxLines = 1, overflow = TextOverflow.MiddleEllipsis, fontWeight = FontWeight.Medium)
    Text(stringResource(R.string.bytes_progress, Texts.size(p.bytes), Texts.size(p.totalBytes)), color = MaterialTheme.colorScheme.onSurfaceVariant)
    val pace = listOfNotNull(
        if (p.overWifi) "Wi-Fi Direct" else "Bluetooth",
        p.bytesPerSecond.takeIf { it > 0 }?.let { stringResource(R.string.speed, Texts.size(it)) },
        Texts.remaining(p),
    )
    Text(pace.joinToString(" · "), color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun ColumnScope.Finished(p: Phase.Finished, saved: List<Folder?>, actions: Actions) {
    val (title, detail) = Texts.result(p, saved)
    // Files spread over several folders have no single place to open.
    val canOpen = !p.outgoing && p.result == Result.Success && (saved.size < 2 || null in saved)
    Page(
        buttons = {
            if (canOpen) PrimaryButton(stringResource(if (saved.singleOrNull() != null) R.string.open_folder else R.string.view_downloads), actions::openDownloads)
            val leave = stringResource(if (LocalCompact.current) R.string.close else R.string.continue_button)
            if (canOpen) SecondaryButton(leave, actions::dismiss) else PrimaryButton(leave, actions::dismiss)
        },
    ) {
        if (p.result == Result.Success) Phones(1f)
        Heading(title, detail)
    }
}

@Composable
private fun ColumnScope.Setup(missing: Missing, actions: Actions) {
    val (title, detail, button) = when (missing) {
        Missing.NFC_HARDWARE -> Triple(R.string.setup_no_nfc_title, R.string.setup_no_nfc_detail, null)
        Missing.PERMISSIONS -> Triple(
            R.string.setup_permissions_title,
            if (Build.VERSION.SDK_INT < 33) R.string.setup_location_permission_detail else R.string.setup_permissions_detail,
            R.string.setup_permissions_button,
        )
        Missing.NFC_OFF -> Triple(R.string.setup_nfc_title, R.string.setup_nfc_detail, R.string.setup_nfc_button)
        Missing.BLUETOOTH_OFF -> Triple(R.string.setup_bluetooth_title, R.string.setup_bluetooth_detail, R.string.setup_bluetooth_title)
        Missing.LOCATION_OFF -> Triple(R.string.setup_location_title, R.string.setup_location_detail, R.string.setup_location_button)
    }
    Page(buttons = { button?.let { PrimaryButton(stringResource(it)) { actions.fix(missing) } } }) {
        Phones(0f)
        Heading(stringResource(title), stringResource(detail))
    }
}

/** The first screen and the settings: the same choices with a different heading. */
@Composable
private fun ColumnScope.OptionsPage(title: String, detail: String?, button: String, options: Options, actions: Actions, done: () -> Unit) = Page(
    buttons = { PrimaryButton(button, done) },
) {
    Heading(title, detail)
    var name by rememberSaveable { mutableStateOf(options.name) }
    OutlinedTextField(
        name, { name = it.take(MAX_NAME); actions.setName(name) }, Modifier.fillMaxWidth(),
        label = { Text(stringResource(R.string.name_label)) }, singleLine = true,
    )
    Column {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 16.dp)) {
                Text(stringResource(R.string.folder_label), fontWeight = FontWeight.Medium)
                Text(Texts.folder(options.folder), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            TextButton(actions::pickFolder) { Text(stringResource(R.string.change)) }
        }
        if (options.folder != null) TextButton(actions::useDownloads) { Text(stringResource(R.string.use_downloads)) }
    }
    SwitchRow(stringResource(R.string.choose_each), stringResource(R.string.choose_each_detail), options.chooseEach, actions::setChooseEach)
}

// --- Building blocks ---

private const val MAX_NAME = 60

@Composable
private fun ColumnScope.Page(buttons: @Composable ColumnScope.() -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.weight(1f, fill = !LocalCompact.current).widthIn(max = 480.dp).fillMaxWidth().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically), content = content,
    )
    Column(
        Modifier.widthIn(max = 480.dp).fillMaxWidth().padding(top = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally, content = buttons,
    )
}

@Composable
private fun Heading(title: String, detail: String?) = Column(
    Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
    verticalArrangement = Arrangement.spacedBy(8.dp),
) {
    Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
    detail?.let { Text(it, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant) }
}

/** Two phones getting closer. [closeness] fixes the distance (1 = together); null animates them. */
@Composable
private fun Phones(closeness: Float?) {
    if (LocalCompact.current) return
    val moving by rememberInfiniteTransition(label = "phones").animateFloat(
        0f, 1f, infiniteRepeatable(tween(1600, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "distance",
    )
    val near = closeness ?: moving
    val first = MaterialTheme.colorScheme.primaryContainer
    val second = MaterialTheme.colorScheme.tertiary
    val line = MaterialTheme.colorScheme.onBackground
    Canvas(Modifier.fillMaxWidth().height(180.dp)) {
        val phone = Size(84.dp.toPx(), 156.dp.toPx())
        val corner = CornerRadius(16.dp.toPx())
        val spread = 74.dp.toPx() - near * 48.dp.toPx()
        val stroke = Stroke(3.dp.toPx())
        for ((side, color) in listOf(-1 to first, 1 to second)) {
            val at = Offset(center.x + side * spread - phone.width / 2, center.y - phone.height / 2 + side * 8.dp.toPx())
            drawRoundRect(color, at, phone, corner)
            drawRoundRect(line, at, phone, corner, style = stroke)
            drawCircle(line, 5.dp.toPx(), at + Offset(phone.width / 2 + side * 22.dp.toPx(), 18.dp.toPx()))
        }
    }
}

@Composable
private fun Selection(state: AppState, actions: Actions) {
    if (state.selected.isNotEmpty()) {
        Text(Texts.summary(state.selected.map { it.info }), fontWeight = FontWeight.SemiBold)
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 220.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(state.selected) { file ->
                FileRow(file.info) {
                    val remove = stringResource(R.string.remove_file, file.info.name)
                    TextButton({ actions.unselect(file) }, Modifier.semantics { contentDescription = remove }) { Text(stringResource(R.string.remove)) }
                }
            }
        }
    }
    if (LocalCompact.current) return
    SwitchRow(stringResource(R.string.bluetooth_only), stringResource(R.string.bluetooth_only_detail), state.bluetoothOnly, actions::setBluetoothOnly)
}

@Composable
private fun SwitchRow(title: String, detail: String, value: Boolean, onChange: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().toggleable(value, role = Role.Switch, onValueChange = onChange).padding(vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f).padding(end = 16.dp)) {
        Text(title, fontWeight = FontWeight.Medium)
        Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Switch(value, null)
}

@Composable
private fun FileRow(file: FileInfo, folder: String? = null, trailing: @Composable () -> Unit = {}) = Row(
    Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(12.dp)).heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f)) {
        Text(file.name, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
        Text(listOfNotNull(Texts.size(file.size), folder).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    trailing()
}

@Composable
private fun NoticeBar(text: String, dismiss: () -> Unit) = Row(
    Modifier.widthIn(max = 480.dp).fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp)).padding(start = 16.dp)
        .semantics { liveRegion = LiveRegionMode.Polite },
    verticalAlignment = Alignment.CenterVertically,
) {
    Text(text, Modifier.weight(1f).padding(vertical = 12.dp), color = MaterialTheme.colorScheme.onSurface)
    TextButton(dismiss) { Text(stringResource(R.string.close)) }
}

@Composable
private fun PickButton(state: AppState, actions: Actions) =
    if (state.selected.isEmpty()) PrimaryButton(stringResource(R.string.pick_files), actions::pick) else SecondaryButton(stringResource(R.string.add_more), actions::pick)

@Composable
private fun PrimaryButton(text: String, onClick: () -> Unit) = Button(onClick, Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text(text, fontSize = 17.sp) }

@Composable
private fun SecondaryButton(text: String, onClick: () -> Unit) = OutlinedButton(onClick, Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text(text, fontSize = 17.sp) }
