package com.music.spotui.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.myspoti.engine.R
import com.music.spotui.ui.theme.AppAccent

/** A picker whose playlists could not be read says so and offers another go. */
@Composable
internal fun PlaylistsFailed(onRetry: () -> Unit) {
    Column(Modifier.padding(20.dp, 12.dp)) {
        Text(stringResource(R.string.playlists_load_failed), color = Color.Gray, fontSize = 14.sp)
        Text(stringResource(R.string.playlists_retry), color = AppAccent, fontSize = 15.sp, modifier = Modifier.clickable(onClick = onRetry).padding(vertical = 10.dp))
    }
}
