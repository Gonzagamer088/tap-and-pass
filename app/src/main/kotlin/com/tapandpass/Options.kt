package com.tapandpass

import android.content.Context
import android.net.Uri
import androidx.core.content.edit
import androidx.core.net.toUri
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** A folder the person chose with Android's picker. */
data class Folder(val uri: Uri, val name: String)

data class Options(
    /** The first screen has already been completed. */
    val welcomed: Boolean = false,
    /** What the other phone shows. */
    val name: String = "",
    /** Where received files go; null is Download/TapAndPass. */
    val folder: Folder? = null,
    /** Lets the person change the folder of each file before accepting it. */
    val chooseEach: Boolean = false,
)

/** What the person chose in the settings, kept between launches. */
class OptionsStore(context: Context, private val phoneName: String) {
    private val prefs = context.getSharedPreferences("options", Context.MODE_PRIVATE)
    private val mutableState = MutableStateFlow(load())
    val state = mutableState.asStateFlow()

    val deviceName get() = state.value.name.ifBlank { phoneName }

    fun setWelcomed() = save(state.value.copy(welcomed = true))
    fun setName(value: String) = save(state.value.copy(name = value))
    fun setFolder(value: Folder?) = save(state.value.copy(folder = value))
    fun setChooseEach(value: Boolean) = save(state.value.copy(chooseEach = value))

    private fun load() = Options(
        welcomed = prefs.getBoolean(WELCOMED, false),
        name = prefs.getString(NAME, null)?.ifBlank { null } ?: phoneName,
        folder = prefs.getString(FOLDER, null)?.let { Folder(it.toUri(), prefs.getString(FOLDER_NAME, null).orEmpty()) },
        chooseEach = prefs.getBoolean(CHOOSE_EACH, false),
    )

    private fun save(o: Options) {
        mutableState.value = o
        prefs.edit {
            putBoolean(WELCOMED, o.welcomed)
            putString(NAME, o.name.takeIf { it != phoneName })
            putString(FOLDER, o.folder?.uri?.toString())
            putString(FOLDER_NAME, o.folder?.name)
            putBoolean(CHOOSE_EACH, o.chooseEach)
        }
    }

    private companion object {
        const val WELCOMED = "welcomed"
        const val NAME = "name"
        const val FOLDER = "folder"
        const val FOLDER_NAME = "folderName"
        const val CHOOSE_EACH = "chooseEach"
    }
}
