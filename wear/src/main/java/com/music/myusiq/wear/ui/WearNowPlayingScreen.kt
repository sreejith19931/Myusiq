package com.music.myusiq.wear.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.ScalingLazyColumnDefaults
import androidx.wear.compose.foundation.lazy.ScalingLazyListAnchorType
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.IconButton
import androidx.wear.compose.material3.IconButtonDefaults
import androidx.wear.compose.material3.LinearProgressIndicator
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import com.music.myusiq.wear.R
import com.music.myusiq.wear.controller.WearMediaController

@Composable
fun WearNowPlayingScreen(
    controller: WearMediaController,
    onOpenQueue: () -> Unit,
) {
    val isPlaying by controller.isPlaying.collectAsState()
    val title by controller.currentTitle.collectAsState()
    val artist by controller.currentArtist.collectAsState()
    val phoneReachable by controller.phoneReachable.collectAsState()
    val noPhone = phoneReachable == false
    val accentColor by controller.accentColor.collectAsState()
    val artwork by controller.artwork.collectAsState()
    val positionMs by controller.positionMs.collectAsState()
    val durationMs by controller.durationMs.collectAsState()

    // Progress advances locally (interpolated in the controller) after each
    // state push from the phone; never negative or over 100%.
    val progress = if (durationMs > 0) {
        (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    } else 0f

    val playPauseColors = if (accentColor != null) {
        val container = accentColor!!
        val content = if (container.luminance() > 0.5f) Color.Black else Color.White
        IconButtonDefaults.filledIconButtonColors(
            containerColor = container,
            contentColor = content,
        )
    } else {
        IconButtonDefaults.filledTonalIconButtonColors()
    }

    val prevNextColors = if (accentColor != null) {
        val container = accentColor!!.copy(alpha = 0.35f)
        IconButtonDefaults.filledTonalIconButtonColors(
            containerColor = container,
            contentColor = Color.White
        )
    } else {
        IconButtonDefaults.filledTonalIconButtonColors()
    }

    val queueColors = if (accentColor != null) {
        val container = accentColor!!.copy(alpha = 0.25f)
        ButtonDefaults.filledTonalButtonColors(
            containerColor = container,
            contentColor = Color.White
        )
    } else {
        ButtonDefaults.buttonColors()
    }

    // A round watch is about 192 dp tall, so the volume row and the Queue pill
    // do not fit under the cover. The column scrolls and each item moves and
    // scales inward near the bezel, so nothing is cut by the circle. The first
    // screen still holds the title, the cover and the three main buttons.
    val columnState = rememberScalingLazyListState()

    ScreenScaffold(scrollState = columnState) { contentPadding ->
        ScalingLazyColumn(
            state = columnState,
            contentPadding = contentPadding,
            scalingParams = ScalingLazyColumnDefaults.scalingParams(),
            // Start at the title, not centered, so the first screen shows the
            // title, the cover and the three main buttons.
            anchorType = ScalingLazyListAnchorType.ItemStart,
            autoCentering = null
        ) {
            item {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                )
            }

            item {
                Text(
                    // When no phone answers, the second line says what to do
                    // instead of leaving an empty player on screen.
                    text = if (noPhone) stringResource(R.string.open_phone_hint) else artist,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                )
            }

            if (artwork != null) {
                item {
                    Image(
                        bitmap = artwork!!.asImageBitmap(),
                        contentDescription = stringResource(R.string.cd_album_artwork),
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(72.dp)
                            .clip(RoundedCornerShape(16.dp))
                    )
                }
            }

            if (durationMs > 0) {
                item {
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp)
                    )
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = { controller.skipToPrevious() },
                        colors = prevNextColors,
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(
                            painter = painterResource(id = R.drawable.ic_prev),
                            contentDescription = stringResource(R.string.cd_previous),
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    IconButton(
                        onClick = { controller.playPause() },
                        colors = playPauseColors,
                        modifier = Modifier.size(52.dp)
                    ) {
                        Icon(
                            painter = painterResource(id = if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play),
                            contentDescription = stringResource(R.string.cd_play_or_pause),
                            modifier = Modifier.size(26.dp)
                        )
                    }

                    IconButton(
                        onClick = { controller.skipToNext() },
                        colors = prevNextColors,
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(
                            painter = painterResource(id = R.drawable.ic_next),
                            contentDescription = stringResource(R.string.cd_next),
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }

            // Reached by a swipe up: the volume row and the Queue pill.
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = { controller.adjustVolume(-1) },
                        colors = prevNextColors,
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            painter = painterResource(id = R.drawable.ic_volume_low),
                            contentDescription = stringResource(R.string.cd_volume_down),
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    Button(
                        onClick = { if (noPhone) controller.retry() else onOpenQueue() },
                        colors = queueColors,
                        modifier = Modifier
                            .height(34.dp)
                            .padding(horizontal = 8.dp)
                    ) {
                        Text(
                            text = stringResource(if (noPhone) R.string.retry_phone else R.string.queue),
                            style = MaterialTheme.typography.labelSmall
                        )
                    }

                    IconButton(
                        onClick = { controller.adjustVolume(1) },
                        colors = prevNextColors,
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            painter = painterResource(id = R.drawable.ic_volume_up),
                            contentDescription = stringResource(R.string.cd_volume_up),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}
