package com.nuvio.tv.ui.rust

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import com.nuvio.tv.domain.model.*

@Composable
fun RustLibrary(
    entries: List<LibraryEntry>,
    loading: Boolean,
    onOpen: (String, String, String?) -> Unit,
    onClassic: () -> Unit
) {
    if (entries.isEmpty()) {
        RustPage(
            null, "Kitaplık", if (loading) "Yükleniyor…" else "Kitaplık boş",
            listOf("Diğer kitaplık seçenekleri" to onClassic), Modifier.fillMaxSize()
        )
        return
    }
    val rows = entries.groupBy { it.type.lowercase() }.map { (type, list) ->
        CatalogRow(
            addonId = "library", addonName = "Kitaplık", addonBaseUrl = "", catalogId = type,
            catalogName = when (type) { "movie" -> "Filmler"; "series" -> "Diziler"; else -> type },
            type = ContentType.fromString(type), rawType = type,
            items = list.map { e ->
                MetaPreview(
                    id = e.id, type = ContentType.fromString(type), rawType = type, name = e.name,
                    poster = e.poster, posterShape = e.posterShape, background = e.background,
                    logo = e.logo, description = e.description, releaseInfo = e.releaseInfo,
                    imdbRating = e.imdbRating, genres = e.genres
                )
            }
        )
    }
    RustHome(
        rows = rows,
        watching = emptyList(),
        onOpen = { id, type, _ -> onOpen(id, type, entries.firstOrNull { it.id == id }?.addonBaseUrl) },
        // afişe uzun basınca Nuvio'nun tam kitaplık ekranı açılır
        onHold = { _, _ -> onClassic() },
        onResume = {},
        onRestart = {},
        onRemove = { _, _, _, _ -> },
        modifier = Modifier.fillMaxSize()
    )
}
