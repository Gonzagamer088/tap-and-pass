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
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.imageResource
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
import com.tapandpass.Notice
import com.tapandpass.Options
import com.tapandpass.R
import com.tapandpass.core.FailReason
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
    fun copyText(text: String)
    fun openLink(link: String)
    fun copyReport()
    fun shareApp()
}

@Composable
fun AppScreen(state: AppState, missing: Missing?, actions: Actions, options: Options = Options(welcomed = true)) {
    var settings by rememberSaveable { mutableStateOf(false) }
    var gettingApp by rememberSaveable { mutableStateOf(false) }
    var step by rememberSaveable { mutableIntStateOf(0) }
    val view = LocalView.current
    val connected = state.connection is Connection.Connected
    LaunchedEffect(connected) {
        if (connected) view.performHapticFeedback(if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.LONG_PRESS)
    }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.safeDrawingPadding().padding(horizontal = 24.dp, vertical = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            state.notice?.let { NoticeBar(it, actions) }
            val c = state.connection
            when (val p = state.phase) {
                is Phase.Finished -> Finished(p, state, actions)
                is Phase.Incoming -> Incoming(p, c, state, options, actions)
                is Phase.Offering -> Busy(stringResource(R.string.waiting_title), stringResource(R.string.waiting_detail, Texts.peer(c)), actions)
                is Phase.Preparing -> Busy(stringResource(R.string.preparing_title), stringResource(R.string.preparing_detail), actions)
                is Phase.Transferring -> Transferring(p, c, actions)
                else -> when {
                    c is Connection.Connected -> Connected(state, c, actions)
                    c == Connection.Waiting && !options.welcomed && missing != Missing.NFC_HARDWARE -> Welcome(step, { step = it }, missing, options, actions)
                    c == Connection.Waiting && settings -> {
                        BackHandler { settings = false }
                        Settings(options, actions) { settings = false }
                    }
                    c == Connection.Waiting && gettingApp -> {
                        BackHandler { gettingApp = false }
                        GetApp(actions) { gettingApp = false }
                    }
                    missing != null -> Setup(missing, actions)
                    else -> {
                        if (c == Connection.Waiting) TextButton({ settings = true }, Modifier.align(Alignment.End)) { Text(stringResource(R.string.settings)) }
                        Home(state, actions) { gettingApp = true }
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
                        is Phase.Finished -> Finished(p, state, actions)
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
                            state.notice != null -> Page({
                                PrimaryButton(stringResource(R.string.close), close)
                                if (state.notice == Notice.ConnectFailed) CopyButton(stringResource(R.string.copy_report), actions::copyReport)
                            }) { Heading(Texts.notice(state.notice), stringResource(R.string.retry_detail)) }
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
private fun ColumnScope.Home(state: AppState, actions: Actions, getApp: () -> Unit) = Page(
    buttons = {
        PickButton(state, actions)
        if (state.connection == Connection.Waiting) TextButton(getApp) { Text(stringResource(R.string.get_app)) }
    },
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
    val onlyText = p.files.all { it.isText }
    Heading(stringResource(if (onlyText) R.string.incoming_text_title else R.string.incoming_title, Texts.peer(c)), if (onlyText) null else Texts.summary(p.files))
    (c as? Connection.Connected)?.let { Text(stringResource(R.string.code_label, it.code), color = MaterialTheme.colorScheme.onSurfaceVariant) }
    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        itemsIndexed(p.files) { index, file ->
            if (!options.chooseEach || file.isText) FileRow(file)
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
private fun ColumnScope.Finished(p: Phase.Finished, state: AppState, actions: Actions) {
    val saved = state.saved
    val texts = if (p.outgoing) emptyList() else state.texts
    val link = texts.singleOrNull()?.let(Texts::link)
    val failed = (p.result as? Result.Failed)?.reason
    val (title, detail) = Texts.result(p, saved)
    // Files spread over several folders have no single place to open.
    val canOpen = !p.outgoing && p.result == Result.Success && !p.files.all { it.isText } && (saved.size < 2 || null in saved)
    Page(
        buttons = {
            if (canOpen) PrimaryButton(stringResource(if (saved.singleOrNull() != null) R.string.open_folder else R.string.view_downloads), actions::openDownloads)
            if (link != null) PrimaryButton(stringResource(R.string.open_link)) { actions.openLink(link) }
            if (texts.isNotEmpty()) CopyButton(stringResource(R.string.copy)) { actions.copyText(texts.joinToString("\n\n")) }
            if (failed in REPORTABLE) CopyButton(stringResource(R.string.copy_report), actions::copyReport)
            val leave = stringResource(if (LocalCompact.current) R.string.close else R.string.continue_button)
            if (canOpen || texts.isNotEmpty()) SecondaryButton(leave, actions::dismiss) else PrimaryButton(leave, actions::dismiss)
        },
    ) {
        if (p.result == Result.Success) Phones(1f)
        Heading(title, detail)
        texts.forEach {
            SelectionContainer {
                Text(it, Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(12.dp)).padding(16.dp))
            }
        }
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

/** First launch: one choice per step, and permissions last. */
@Composable
private fun ColumnScope.Welcome(step: Int, go: (Int) -> Unit, missing: Missing?, options: Options, actions: Actions) {
    BackHandler(step > 0) { go(step - 1) }
    Column(Modifier.widthIn(max = 480.dp).fillMaxWidth()) {
        Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.step, step + 1, STEPS), Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (step > 0) TextButton({ go(step - 1) }) { Text(stringResource(R.string.back)) }
        }
        LinearProgressIndicator({ (step + 1f) / STEPS }, Modifier.fillMaxWidth())
    }
    if (step == STEPS - 1) {
        if (missing != null) Setup(missing, actions)
        else Page({ PrimaryButton(stringResource(R.string.done), actions::finishWelcome) }) {
            Phones(null)
            Heading(stringResource(R.string.ready_title), stringResource(R.string.home_detail))
        }
        return
    }
    Page({ PrimaryButton(stringResource(R.string.continue_button)) { go(step + 1) } }) {
        when (step) {
            0 -> {
                Heading(stringResource(R.string.welcome_title, stringResource(R.string.app_name)), stringResource(R.string.welcome_detail))
                NameField(options, actions)
            }
            1 -> {
                Heading(stringResource(R.string.folder_label), stringResource(R.string.folder_detail))
                FolderChoice(Texts.folder(options.folder), null, options, actions)
            }
            else -> {
                Heading(stringResource(R.string.each_title), stringResource(R.string.each_detail))
                Column(Modifier.selectableGroup()) {
                    RadioRow(stringResource(R.string.each_same), !options.chooseEach) { actions.setChooseEach(false) }
                    RadioRow(stringResource(R.string.choose_each), options.chooseEach) { actions.setChooseEach(true) }
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.Settings(options: Options, actions: Actions, done: () -> Unit) = Page(
    buttons = { PrimaryButton(stringResource(R.string.done), done) },
) {
    Heading(stringResource(R.string.settings), null)
    NameField(options, actions)
    FolderChoice(stringResource(R.string.folder_label), Texts.folder(options.folder), options, actions)
    SwitchRow(stringResource(R.string.choose_each), stringResource(R.string.choose_each_detail), options.chooseEach, actions::setChooseEach)
    Text(stringResource(R.string.report_detail), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    CopyButton(stringResource(R.string.copy_report), actions::copyReport)
}

/** For the phone that does not have the app yet. */
@Composable
private fun ColumnScope.GetApp(actions: Actions, done: () -> Unit) = Page(
    buttons = {
        PrimaryButton(stringResource(R.string.done), done)
        SecondaryButton(stringResource(R.string.share_link), actions::shareApp)
    },
) {
    Heading(stringResource(R.string.get_app_title), stringResource(R.string.get_app_detail))
    // Always dark on white, also in the dark theme: many cameras cannot read it the other way around.
    Image(
        ImageBitmap.imageResource(R.drawable.download_code), stringResource(R.string.get_app_code),
        Modifier.align(Alignment.CenterHorizontally).background(Color.White, RoundedCornerShape(16.dp)).padding(8.dp).size(256.dp),
        filterQuality = FilterQuality.None,
    )
}

@Composable
private fun NameField(options: Options, actions: Actions) {
    var name by rememberSaveable { mutableStateOf(options.name) }
    OutlinedTextField(
        name, { name = it.take(MAX_NAME); actions.setName(name) }, Modifier.fillMaxWidth(),
        label = { Text(stringResource(R.string.name_label)) }, singleLine = true,
    )
}

@Composable
private fun FolderChoice(title: String, detail: String?, options: Options, actions: Actions) = Column {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 16.dp)) {
            Text(title, fontWeight = FontWeight.Medium)
            detail?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        TextButton(actions::pickFolder) { Text(stringResource(R.string.change)) }
    }
    if (options.folder != null) TextButton(actions::useDownloads) { Text(stringResource(R.string.use_downloads)) }
}

// --- Building blocks ---

private const val MAX_NAME = 60
private const val STEPS = 4
/** Failures that the person cannot solve just by reading the message. */
private val REPORTABLE = setOf(FailReason.STORAGE, FailReason.CORRUPT, FailReason.WIFI_LOST, FailReason.PROTOCOL)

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
        if (!state.selected.all { it.info.isText }) Text(Texts.summary(state.selected.map { it.info }), fontWeight = FontWeight.SemiBold)
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 220.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(state.selected) { file ->
                FileRow(file.info) {
                    val remove = stringResource(R.string.remove_file, Texts.name(file.info))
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
        Text(Texts.name(file), maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
        Text(listOfNotNull(Texts.size(file.size), folder).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    trailing()
}

@Composable
private fun NoticeBar(notice: Notice, actions: Actions) = Column(
    Modifier.widthIn(max = 480.dp).fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp)).padding(start = 16.dp)
        .semantics { liveRegion = LiveRegionMode.Polite },
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(Texts.notice(notice), Modifier.weight(1f).padding(vertical = 12.dp), color = MaterialTheme.colorScheme.onSurface)
        TextButton(actions::clearNotice) { Text(stringResource(R.string.close)) }
    }
    if (notice == Notice.ConnectFailed) {
        var copied by remember { mutableStateOf(false) }
        TextButton({ actions.copyReport(); copied = true }, Modifier.align(Alignment.End)) { Text(stringResource(if (copied) R.string.copied else R.string.copy_report)) }
    }
}

@Composable
private fun RadioRow(title: String, selected: Boolean, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton, onClick = onClick).heightIn(min = 56.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    RadioButton(selected, null)
    Text(title, Modifier.padding(start = 16.dp))
}

@Composable
private fun CopyButton(text: String, onClick: () -> Unit) {
    var copied by remember { mutableStateOf(false) }
    SecondaryButton(if (copied) stringResource(R.string.copied) else text) { onClick(); copied = true }
}

@Composable
private fun PickButton(state: AppState, actions: Actions) =
    if (state.selected.isEmpty()) PrimaryButton(stringResource(R.string.pick_files), actions::pick) else SecondaryButton(stringResource(R.string.add_more), actions::pick)

@Composable
private fun PrimaryButton(text: String, onClick: () -> Unit) = Button(onClick, Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text(text, fontSize = 17.sp) }

@Composable
private fun SecondaryButton(text: String, onClick: () -> Unit) = OutlinedButton(onClick, Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text(text, fontSize = 17.sp) }
