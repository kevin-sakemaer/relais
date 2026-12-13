package fr.sakemaer.relais.features.media.presentation

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.R
import fr.sakemaer.relais.features.location.domain.model.ContactLocationPoint
import fr.sakemaer.relais.features.location.domain.model.ContactLocationTrackBuilder
import fr.sakemaer.relais.features.location.presentation.LocationFullScreenMapDialog
import fr.sakemaer.relais.features.media.domain.model.SharedMediaFilter
import fr.sakemaer.relais.features.media.domain.model.SharedMediaFilterPolicy
import fr.sakemaer.relais.features.media.domain.repository.AttachmentContentReader
import fr.sakemaer.relais.features.messaging.domain.MessageAttachmentPolicy
import fr.sakemaer.relais.features.messaging.domain.model.MessageContentKind
import fr.sakemaer.relais.features.messaging.domain.model.MessageModel
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SharedMediaScreen(
    contactName: String,
    mediaMessages: List<MessageModel>,
    attachmentReader: AttachmentContentReader,
    onBack: () -> Unit,
    useTrailingCloseButton: Boolean = false,
    onClosePanel: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val voicePlayer = remember(attachmentReader, context) { VoiceNotePlayerController(context, attachmentReader, scope) }
    var selectedFilter by remember { mutableStateOf(SharedMediaFilter.ALL) }
    var lightboxMsg by remember { mutableStateOf<MessageModel?>(null) }
    var videoMsg by remember { mutableStateOf<MessageModel?>(null) }
    var mapPoint by remember { mutableStateOf<ContactLocationPoint?>(null) }

    DisposableEffect(voicePlayer) {
        onDispose { voicePlayer.stop() }
    }

    val filtered = remember(mediaMessages, selectedFilter) {
        mediaMessages.filter {
            SharedMediaFilterPolicy.matches(it.messageKind.name, it.attachmentName, it.attachmentMime, selectedFilter)
        }
    }
    val dateFmt = remember { SimpleDateFormat("d MMM, HH:mm", Locale.getDefault()) }

    fun saveToDevice(msg: MessageModel) {
        scope.launch {
            val isVisual = MessageAttachmentPolicy.isDisplayableImage(
                msg.messageKind,
                msg.attachmentName,
                msg.attachmentMime,
            ) || msg.messageKind == MessageContentKind.VIDEO
            val ok = attachmentReader.saveToDevice(
                attachmentPath = msg.attachmentPath,
                fileName = msg.attachmentName,
                mimeType = msg.attachmentMime,
                isImageOrVideo = isVisual,
            )
            val res = if (ok) R.string.media_saved else R.string.media_save_failed
            Toast.makeText(context, context.getString(res), Toast.LENGTH_SHORT).show()
        }
    }

    RelaisImageLightboxHost(
        activeMessage = lightboxMsg,
        attachmentReader = attachmentReader,
        onSaveToDevice = { saveToDevice(it) },
        onDismiss = { lightboxMsg = null },
    ) {
        Scaffold(
            topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(stringResource(R.string.shared_media_title))
                        Text(
                            text = contactName,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
                navigationIcon = {
                    if (!useTrailingCloseButton) {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_close))
                        }
                    }
                },
                actions = {
                    if (useTrailingCloseButton) {
                        IconButton(onClick = onBack) {
                            Icon(Icons.Default.Close, contentDescription = stringResource(R.string.action_close))
                        }
                    } else if (onClosePanel != null) {
                        IconButton(onClick = onClosePanel) {
                            Icon(Icons.Default.Close, contentDescription = stringResource(R.string.action_close))
                        }
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(SharedMediaFilter.entries, key = { it.name }) { filter ->
                    val count = remember(mediaMessages, filter) {
                        mediaMessages.count {
                            SharedMediaFilterPolicy.matches(it.messageKind.name, it.attachmentName, it.attachmentMime, filter)
                        }
                    }
                    val baseLabel = stringResource(filterLabelRes(filter))
                    FilterChip(
                        selected = selectedFilter == filter,
                        onClick = { selectedFilter = filter },
                        label = { Text(if (count > 0) "$baseLabel ($count)" else baseLabel) },
                    )
                }
            }

            if (filtered.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize().padding(32.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.shared_media_empty_filter),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else if (selectedFilter == SharedMediaFilter.PHOTOS || selectedFilter == SharedMediaFilter.VIDEOS) {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(filtered, key = { it.messageHash }) { msg ->
                        MediaGridTile(
                            msg = msg,
                            attachmentReader = attachmentReader,
                            onClick = {
                                if (msg.messageKind == MessageContentKind.VIDEO) videoMsg = msg else lightboxMsg = msg
                            },
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(vertical = 4.dp),
                ) {
                    items(filtered, key = { it.messageHash }) { msg ->
                        MediaListRow(
                            msg = msg,
                            attachmentReader = attachmentReader,
                            dateLabel = dateFmt.format(Date(msg.timestampMs)),
                            isPlaying = voicePlayer.playingMessageHash == msg.messageHash,
                            onOpen = {
                                if (MessageAttachmentPolicy.isDisplayableImage(msg.messageKind, msg.attachmentName, msg.attachmentMime)) {
                                    lightboxMsg = msg
                                } else when (msg.messageKind) {
                                    MessageContentKind.VIDEO -> videoMsg = msg
                                    MessageContentKind.AUDIO -> if (msg.attachmentPath.isNotBlank()) {
                                        voicePlayer.togglePlay(msg.messageHash, msg.attachmentPath, msg.attachmentMime, msg.attachmentName)
                                    }
                                    MessageContentKind.FILE -> scope.launch {
                                        attachmentReader.openAttachment(msg.attachmentPath, msg.attachmentName, msg.attachmentMime)
                                    }
                                    MessageContentKind.LOCATION -> {
                                        mapPoint = ContactLocationTrackBuilder.parseMetadataJson(
                                            msg.metadataJson,
                                            msg.timestampMs,
                                            System.currentTimeMillis(),
                                        )
                                    }
                                    else -> Unit
                                }
                            },
                            onSave = if (msg.attachmentPath.isNotBlank() && msg.messageKind != MessageContentKind.AUDIO) {
                                { saveToDevice(msg) }
                            } else null,
                        )
                    }
                }
            }
        }
        }
    }

    videoMsg?.let { vidMsg ->
        VideoPlayerDialog(
            attachmentPath = vidMsg.attachmentPath,
            attachmentReader = attachmentReader,
            fileName = vidMsg.attachmentName,
            onSaveToDevice = { saveToDevice(vidMsg) },
            onDismiss = { videoMsg = null },
        )
    }
    mapPoint?.let { pt ->
        LocationFullScreenMapDialog(
            label = contactName,
            latitude = pt.latitude,
            longitude = pt.longitude,
            isLive = pt.isLive,
            onDismiss = { mapPoint = null },
        )
    }
}
