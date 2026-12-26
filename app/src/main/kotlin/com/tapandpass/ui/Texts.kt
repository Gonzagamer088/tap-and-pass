package com.tapandpass.ui

import android.text.format.Formatter
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.tapandpass.Connection
import com.tapandpass.Folder
import com.tapandpass.Notice
import com.tapandpass.R
import com.tapandpass.core.FailReason
import com.tapandpass.core.FileInfo
import com.tapandpass.core.Phase
import com.tapandpass.core.Result
import com.tapandpass.storage.DownloadsSink
import java.text.NumberFormat

/** Texts that depend on the state. All of them come from the strings.xml files in res. */
internal object Texts {
    /** Size using the units and digits of the phone's language. */
    @Composable
    fun size(bytes: Long): String = Formatter.formatShortFileSize(LocalContext.current, bytes)

    @Composable
    fun percent(fraction: Float): String =
        NumberFormat.getPercentInstance(LocalConfiguration.current.locales[0]).format((fraction * 100).toInt() / 100.0)

    @Composable
    fun summary(files: List<FileInfo>): String =
        if (files.all { it.isText }) stringResource(R.string.text_item) else pluralStringResource(R.plurals.files_summary, files.size, files.size, size(files.sumOf { it.size }))

    @Composable
    fun name(file: FileInfo): String = if (file.isText) stringResource(R.string.text_item) else file.name

    /** The first web address in a received text. */
    fun link(text: String): String? = Regex("https?://\\S+", RegexOption.IGNORE_CASE).find(text)?.value

    @Composable
    fun peer(c: Connection): String =
        (c as? Connection.Connected)?.peerName?.ifBlank { null } ?: stringResource(R.string.other_phone)

    @Composable
    fun remaining(p: Phase.Transferring): String? {
        if (p.bytesPerSecond <= 0) return null
        val s = (p.totalBytes - p.bytes) / p.bytesPerSecond
        return when {
            s < 60 -> stringResource(R.string.remaining_soon)
            s < 3600 -> stringResource(R.string.remaining_minutes, ((s + 59) / 60).toInt())
            else -> stringResource(R.string.remaining_hours, (s / 3600).toInt())
        }
    }

    @Composable
    fun notice(n: Notice): String = when (n) {
        Notice.AlreadyConnected -> stringResource(R.string.notice_already_connected)
        is Notice.TooManyFiles -> stringResource(R.string.notice_too_many, n.max)
        Notice.ConnectFailed -> stringResource(R.string.notice_connect_failed)
        Notice.Disconnected -> stringResource(R.string.notice_disconnected)
        Notice.NotConnected -> stringResource(R.string.notice_not_connected)
        Notice.DifferentVersion -> stringResource(R.string.notice_version)
        is Notice.Unreadable -> pluralStringResource(R.plurals.notice_unreadable, n.count, n.count)
        Notice.NoScreen -> stringResource(R.string.notice_no_screen)
        Notice.NoPicker -> stringResource(R.string.notice_no_picker)
    }

    @Composable
    fun folder(f: Folder?): String = f?.name ?: stringResource(R.string.downloads_folder, DownloadsSink.FOLDER)

    @Composable
    fun result(p: Phase.Finished, saved: List<Folder?>): Pair<String, String?> = when (val r = p.result) {
        Result.Success ->
            if (p.outgoing) stringResource(R.string.sent_title) to summary(p.files)
            else if (p.files.all { it.isText }) stringResource(R.string.received_title) to null
            else stringResource(R.string.received_title) to
                summary(p.files) + "\n" + if (saved.all { it == null }) stringResource(R.string.received_detail, DownloadsSink.FOLDER)
                else stringResource(R.string.saved_in, saved.map { folder(it) }.joinToString())
        Result.Rejected -> pair(R.string.rejected_title, R.string.rejected_detail)
        is Result.Failed -> when (r.reason) {
            FailReason.CANCELLED -> pair(R.string.cancelled_title, if (r.byPeer) R.string.cancelled_by_peer else R.string.cancelled_by_you)
            FailReason.NO_SPACE -> pair(R.string.no_space_title, R.string.no_space_detail)
            FailReason.STORAGE -> pair(R.string.storage_title, R.string.storage_detail)
            FailReason.CORRUPT -> pair(R.string.corrupt_title, R.string.corrupt_detail)
            FailReason.SOURCE -> pair(R.string.source_title, R.string.source_detail)
            FailReason.WIFI_LOST ->
                stringResource(R.string.lost_title) to stringResource(R.string.lost_detail, stringResource(R.string.bluetooth_only))
            FailReason.BUSY -> pair(R.string.busy_title, R.string.busy_detail)
            FailReason.PROTOCOL -> pair(R.string.protocol_title, R.string.protocol_detail)
        }
    }

    @Composable
    private fun pair(@StringRes title: Int, @StringRes detail: Int) = stringResource(title) to stringResource(detail)
}
