package com.nuvio.tv.ui.rust

import android.app.AlertDialog
import android.content.Context
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.nuvio.tv.domain.model.Addon

private fun askText(context: Context, title: String, onText: (String) -> Unit) {
    val input = EditText(context).apply {
        setSingleLine()
        imeOptions = EditorInfo.IME_ACTION_DONE
    }
    val dialog = AlertDialog.Builder(context).setTitle(title).setView(input).create()
    input.setOnEditorActionListener { _, _, _ ->
        val text = input.text.toString().trim()
        dialog.dismiss()
        if (text.isNotEmpty()) onText(text)
        true
    }
    dialog.show()
    input.requestFocus()
}

@Composable
fun RustAddons(
    addons: List<Addon>,
    installing: Boolean,
    error: String?,
    onInstall: (String) -> Unit,
    onRemove: (String) -> Unit,
    onClassic: () -> Unit
) {
    val context = LocalContext.current
    var selected by remember { mutableStateOf<Addon?>(null) }
    BackHandler(enabled = selected != null) { selected = null }
    val addon = selected
    val items: List<Pair<String, () -> Unit>> = if (addon != null) {
        listOf(
            "Vazgeç" to { selected = null },
            "Kaldır: ${addon.displayName}" to { onRemove(addon.baseUrl); selected = null }
        )
    } else {
        val add: Pair<String, () -> Unit> = "+  Adresle eklenti ekle" to { askText(context, "Manifest adresi", onInstall) }
        val classic: Pair<String, () -> Unit> = "Telefondan yönet ve diğer seçenekler" to onClassic
        listOf(add, classic) + addons.map { a -> a.displayName to { selected = a } }
    }
    val status = when {
        installing -> "Ekleniyor…"
        error != null -> error
        else -> "${addons.size} eklenti kurulu"
    }
    RustPage(null, "Eklentiler", status, items, Modifier.fillMaxSize())
}

@Composable
fun RustSettings(items: List<Pair<String, () -> Unit>>) {
    RustPage(null, "Ayarlar", "", items, Modifier.fillMaxSize())
}
