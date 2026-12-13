package com.nuvio.tv.ui.rust

import android.app.AlertDialog
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.nuvio.tv.domain.model.CatalogRow

/** Yazı girişi TV'nin kendi klavyesiyle, sonuçlar Rust ekranında. */
@Composable
fun RustSearch(
    submitted: String,
    searching: Boolean,
    rows: List<CatalogRow>,
    onSearch: (String) -> Unit,
    onOpen: (String, String, String) -> Unit
) {
    val context = LocalContext.current
    var editing by remember { mutableStateOf(false) }
    val ask: () -> Unit = {
        val input = EditText(context).apply {
            setSingleLine()
            setText(submitted)
            imeOptions = EditorInfo.IME_ACTION_SEARCH
        }
        val dialog = AlertDialog.Builder(context).setTitle("Film veya dizi ara").setView(input).create()
        input.setOnEditorActionListener { _, _, _ ->
            val text = input.text.toString().trim()
            if (text.length >= 2) {
                editing = false
                onSearch(text)
                dialog.dismiss()
            }
            true
        }
        dialog.setOnDismissListener { editing = false }
        editing = true
        dialog.show()
        input.requestFocus()
    }
    val found = rows.any { it.items.isNotEmpty() }
    var showResults by rememberSaveable { mutableStateOf(true) }
    BackHandler(enabled = found && showResults) { showResults = false }

    if (found && showResults && !editing) {
        RustHome(
            rows = rows,
            watching = emptyList(),
            onOpen = onOpen,
            onHold = { _, _ -> },
            onResume = {},
            onRestart = {},
            onRemove = { _, _, _, _ -> },
            modifier = Modifier.fillMaxSize()
        )
    } else {
        val again = "🔍  Yaz ve ara" to { showResults = true; ask() }
        val back = if (found) listOf("Sonuçlara dön: $submitted" to { showResults = true }) else emptyList()
        val status = when {
            searching -> "Aranıyor…"
            submitted.isNotEmpty() && !found -> "\"$submitted\" için sonuç yok"
            else -> "Tamam tuşuna bas ve yaz"
        }
        RustPage(backdrop = null, title = "Ara", body = status, items = listOf(again) + back, modifier = Modifier.fillMaxSize())
    }
}
