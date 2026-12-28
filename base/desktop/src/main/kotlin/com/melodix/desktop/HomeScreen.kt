package com.melodix.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.myspoti.api.HomeFeed
import app.myspoti.api.MediaCard
import app.myspoti.api.Track
import app.myspoti.api.best
import app.myspoti.spotify.SpotifyApi
import kotlinx.coroutines.launch


internal var homeFeed: HomeFeed? = null


@Composable
internal fun HomeScreen(api: SpotifyApi, onOpen: (DesktopRoute) -> Unit, onOpenLyrics: (Track) -> Unit) {
    var feed by remember { mutableStateOf(homeFeed) }
    var loadError by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(api) {
        try {
            feed = api.home.feed().also { homeFeed = it }
        } catch (e: Exception) {
            loadError = e.message ?: "Impossible de charger l’accueil"
        }
    }
    val scope = rememberCoroutineScope()

    fun playCard(card: MediaCard) {
        scope.launch {
            runCatching {
                when (card.kind.name) {
                    "TRACK" -> api.player.play(card.uri)
                    else -> api.player.play(card.uri)
                }
            }
        }
    }

    fun openCard(card: MediaCard) {
        onOpen(routeFor(card.uri, card.title))
    }

    when {
        feed == null && loadError != null -> MessageBox(loadError!!)
        feed == null -> MessageBox("Chargement de l’accueil…")
        else -> {
            val f = feed!!
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp)) {
                Text(f.greeting, color = TextPrimary, fontSize = 32.sp, fontWeight = FontWeight.Bold)
                f.shelves.forEach { shelf ->
                    if (shelf.title != null) {
                        Spacer(Modifier.height(24.dp))
                        Text(shelf.title!!, color = TextPrimary, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        shelf.items.forEach { card -> MediaCardTile(card) { openCard(card) } }
                    }
                }
            }
        }
    }
}


@Composable
internal fun MediaCardTile(card: MediaCard, onClick: () -> Unit) {
    Column(
        Modifier.width(150.dp).clip(RoundedCornerShape(10.dp)).background(Panel)
            .clickable { onClick() }.padding(12.dp),
    ) {
        CardImage(card.images.best(300)?.url, Modifier.fillMaxWidth().height(126.dp).clip(RoundedCornerShape(8.dp)))
        Spacer(Modifier.height(8.dp))
        Text(card.title, color = TextPrimary, fontSize = 14.sp, maxLines = 2)
        card.subtitle?.let {
            Spacer(Modifier.height(2.dp))
            Text(it, color = TextSecondary, fontSize = 12.sp, maxLines = 1)
        }
    }
}
