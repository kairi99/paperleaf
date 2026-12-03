// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.home

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.kairi99.scanner.PaperleafApp
import io.github.kairi99.scanner.render.PageUnavailableException
import io.github.kairi99.scanner.storage.StoredPage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.ZoneId
import java.util.Locale

/** Home's list. Reads the one store on [Dispatchers.IO]; the main thread only gets the result. */
class HomeViewModel(private val app: PaperleafApp) : ViewModel() {
    /** Null until the first load finishes, so the empty state is not flashed before the list is known. */
    var state by mutableStateOf<HomeState?>(null); private set
    private var job: Job? = null

    /** Reloads the list. [locale] is the app's chosen language (from the activity context). The old list stays until the new one is ready. */
    fun refresh(locale: Locale) {
        job?.cancel()
        job = viewModelScope.launch {
            state = withContext(Dispatchers.IO) { buildHomeState(app.store.list(), System.currentTimeMillis(), locale, ZoneId.systemDefault()) }
        }
    }

    /** The first page as shown (straightened, filtered), or null when it can't be made. The renderer limits how many run at once. */
    suspend fun thumbnail(docId: String, page: StoredPage): ImageBitmap? =
        try { app.renderer.preview(docId, page, 256).asImageBitmap() } catch (e: PageUnavailableException) { null }
}
