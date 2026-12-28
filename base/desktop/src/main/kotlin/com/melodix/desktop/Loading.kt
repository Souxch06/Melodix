package com.melodix.desktop

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.myspoti.api.Page
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** One thing read from the account: [value] stays null while it loads, and [failed] says it will not come. */
internal class Load<T> {
    var value by mutableStateOf<T?>(null)
    var failed by mutableStateOf(false)
    var attempt by mutableIntStateOf(0)
}

@Composable
internal fun <T> rememberLoad(vararg keys: Any?, read: suspend () -> T): Load<T> {
    val load = remember(*keys) { Load<T>() }
    LaunchedEffect(load, load.attempt) {
        load.failed = false
        try {
            load.value = read()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            load.failed = true
        }
    }
    return load
}

/** [read]'s answer, or null when it fails: for what a page can do without. */
internal suspend fun <T> orNull(read: suspend () -> T): T? = try {
    read()
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    null
}

/** A long list, one page at a time: [more] adds the next one. */
internal class PageLoader<T>(private val fetch: suspend (offset: Int) -> Page<out T>) {
    var items by mutableStateOf<List<T>>(emptyList())
    var total by mutableIntStateOf(0)
        private set
    var offset by mutableIntStateOf(0)
        private set
    var done by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set
    private var loading = false

    suspend fun more() {
        if (loading || done) return
        loading = true
        failed = false
        try {
            val page = fetch(offset)
            items = items + page.items
            total = page.total
            val next = page.nextOffset
            if (next == null || next <= offset) done = true else offset = next
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failed = true
        } finally {
            loading = false
        }
    }
}

/** The pages of a list, the next one asked for as [state] comes near the end. */
@Composable
internal fun <T> rememberPages(state: LazyListState, vararg keys: Any?, fetch: suspend (offset: Int) -> Page<out T>): PageLoader<T> {
    val pages = remember(*keys) { PageLoader(fetch) }
    LaunchedEffect(state, pages) {
        snapshotFlow {
            val info = state.layoutInfo
            // Not laid out yet (the page's head is still loading): the first rows are enough.
            val near = if (info.totalItemsCount == 0) pages.offset == 0 else (info.visibleItemsInfo.lastOrNull()?.index ?: 0) >= info.totalItemsCount - 10
            near to pages.offset
        }.collect { (near, _) -> if (near) pages.more() }
    }
    return pages
}

/** What ends a paged list: the rows still to come, "Réessayer", or [empty] when there is nothing at all. */
internal fun LazyListScope.pageEnd(pages: PageLoader<*>, empty: String) {
    when {
        pages.failed -> item { val scope = LocalNav.current.scope; Failed { scope.launch { pages.more() } } }
        !pages.done -> skeletonRows(if (pages.items.isEmpty()) 8 else 2)
        pages.items.isEmpty() -> item { Note(empty) }
    }
}

@Composable
internal fun Note(text: String) {
    Text(text, color = TextSecondary, fontSize = 15.sp, modifier = Modifier.padding(horizontal = Gutter, vertical = 24.dp))
}

@Composable
internal fun Failed(message: String = "Impossible de charger cette page. Vérifiez votre connexion.", onRetry: () -> Unit) {
    Column(Modifier.padding(horizontal = Gutter, vertical = 24.dp)) {
        Text(message, color = TextSecondary, fontSize = 15.sp)
        Spacer(Modifier.height(12.dp))
        Chip("Réessayer", false, onRetry)
    }
}

/** A page still loading ([Load.value] null): its way back, then grey rows or "Réessayer". */
@Composable
internal fun LoadingPage(load: Load<*>, onBack: () -> Unit) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PagePadding, userScrollEnabled = false) {
        item { BackHead("", null, onBack) }
        if (load.failed) item { Failed { load.attempt++ } } else skeletonRows(8)
    }
}

/** The grey shape of something on its way, breathing. */
@Composable
internal fun Skeleton(modifier: Modifier, shape: Shape = RoundedCornerShape(8.dp)) {
    val pulse by rememberInfiniteTransition().animateFloat(0.45f, 1f, infiniteRepeatable(tween(900), RepeatMode.Reverse))
    Box(modifier.graphicsLayer { alpha = pulse }.background(Panel2, shape))
}

internal fun LazyListScope.skeletonRows(count: Int) = items(count) {
    Row(Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Skeleton(Modifier.size(52.dp))
        Column(Modifier.padding(start = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Skeleton(Modifier.width((180 + it % 3 * 50).dp).height(14.dp))
            Skeleton(Modifier.width(120.dp).height(11.dp))
        }
    }
}
