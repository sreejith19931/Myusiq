package com.music.myusiq.wear.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.TransformingLazyColumnDefaults
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import com.music.myusiq.wear.R
import com.music.myusiq.wear.controller.WearMediaController
import com.music.myusiq.wear.controller.WearQueuePosition

@Composable
fun WearQueueScreen(
    controller: WearMediaController,
    onBackToNowPlaying: () -> Unit
) {
    BackHandler {
        onBackToNowPlaying()
    }

    val queueItems by controller.queueItems.collectAsState()
    val currentIndex by controller.currentIndex.collectAsState()
    val queueStart by controller.queueStartIndex.collectAsState()
    val accentColor by controller.accentColor.collectAsState()
    val nowPlayingLabel = stringResource(R.string.now_playing)
    val columnState = rememberTransformingLazyColumnState()

    ScreenScaffold(scrollState = columnState) { contentPadding ->
        TransformingLazyColumn(
            state = columnState,
            contentPadding = contentPadding,
            flingBehavior = TransformingLazyColumnDefaults.snapFlingBehavior(columnState)
        ) {
            item {
                Button(
                    onClick = onBackToNowPlaying,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .padding(bottom = 6.dp)
                ) {
                    Text(text = stringResource(R.string.queue_back_to_player), style = MaterialTheme.typography.labelMedium)
                }
            }

            item {
                ListHeader {
                    Text(
                        // The phone sends the current track and its neighbours,
                        // not the whole queue, so this counts the rows shown.
                        text = stringResource(R.string.queue_header, queueItems.size),
                        style = MaterialTheme.typography.titleSmall
                    )
                }
            }

            if (queueItems.isEmpty()) {
                item {
                    Text(
                        text = stringResource(R.string.queue_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            } else {
                items(queueItems.size) { index ->
                    val mediaItem = queueItems[index]
                    val title = mediaItem.mediaMetadata.title?.toString().orEmpty()
                    val artist = mediaItem.mediaMetadata.artist?.toString().orEmpty()
                    // The rows start at the window offset; the phone reports the
                    // real queue position, so the two are compared absolute.
                    val isActive = WearQueuePosition.isActive(queueStart, index, currentIndex)
                    val activeColors = if (accentColor != null) {
                        androidx.wear.compose.material3.ButtonDefaults.filledTonalButtonColors(
                            containerColor = accentColor!!.copy(alpha = 0.45f),
                            contentColor = androidx.compose.ui.graphics.Color.White
                        )
                    } else {
                        androidx.wear.compose.material3.ButtonDefaults.filledTonalButtonColors()
                    }

                    Button(
                        onClick = {
                            controller.skipToQueueItem(index)
                            onBackToNowPlaying()
                        },
                        colors = if (isActive) activeColors else androidx.wear.compose.material3.ButtonDefaults.buttonColors(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .semantics { if (isActive) stateDescription = nowPlayingLabel }
                            .padding(vertical = 2.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            // An icon instead of the "▶" character: it scales
                            // with the font setting and TalkBack can name it.
                            if (isActive) {
                                Icon(
                                    painter = painterResource(id = R.drawable.ic_play),
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                            }
                            Text(
                                text = listOf(title, artist).filter { it.isNotBlank() }.joinToString(" - "),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }
            }

            // No second back button at the end: on a round screen it lands
            // under the bezel. The first item is always reachable.
        }
    }
}
