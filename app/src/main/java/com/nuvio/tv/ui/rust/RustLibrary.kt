package com.nuvio.tv.ui.rust

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.nuvio.tv.R
import com.nuvio.tv.domain.model.*
import com.nuvio.tv.ui.util.localizedContentType

@Composable
fun RustLibrary(
    entries: List<LibraryEntry>,
    loading: Boolean,
    onOpen: (String, String, String?) -> Unit,
    onClassic: () -> Unit
) {
    val context = LocalContext.current
    val libTitle = context.getString(R.string.library_title)
    if (entries.isEmpty()) {
        RustPage(
            null,
            libTitle,
            context.getString(if (loading) R.string.library_syncing_library else R.string.library_empty_title),
            listOf(context.getString(R.string.library_manage_lists) to onClassic),
            Modifier.fillMaxSize()
        )
        return
    }
    val rows = entries.groupBy { it.type.lowercase() }.map { (type, list) ->
        val typeName = localizedContentType(type)
        CatalogRow(
            addonId = "library", addonName = libTitle, addonBaseUrl = "", catalogId = type,
            catalogName = "$libTitle: $typeName",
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
        onHold = { _, _ -> onClassic() },
        onResume = {},
        onRestart = {},
        onRemove = { _, _, _, _ -> },
        modifier = Modifier.fillMaxSize()
    )
}
