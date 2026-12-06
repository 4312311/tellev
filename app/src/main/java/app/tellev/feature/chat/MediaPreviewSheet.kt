package app.tellev.feature.chat

import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.HourglassEmpty
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.tellev.R
import app.tellev.core.media.MEDIA_TYPE_VIDEO
import app.tellev.core.media.MediaGenStatus
import app.tellev.core.media.MediaRecord
import coil.compose.AsyncImage
import java.io.File

/**
 * Chat toolbar entry sheet: per-message media preview (with pending/failed filter and retry)
 * plus a cross-session gallery with multi-select delete. Plugin's media preview modal +
 * gallery tabs, rewritten as a Material 3 bottom sheet. Done items open the fullscreen
 * [MediaLightbox] on tap (image zoom / video playback + declare + copy prompt); gallery
 * selection happens through the checkboxes only.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MediaPreviewSheet(
    records: List<MediaRecord>,
    dataRoot: File,
    videoDefaultSound: Boolean = false,
    onDismiss: () -> Unit,
    onRetry: (String) -> Unit,
    onLoadGallery: ((List<MediaRecord>) -> Unit) -> Unit,
    onDeleteMedia: (List<MediaRecord>) -> Unit,
) {
    var tab by remember { mutableStateOf(0) } // 0 = preview, 1 = gallery
    var pendingOnly by remember { mutableStateOf(false) }
    var gallery by remember { mutableStateOf<List<MediaRecord>>(emptyList()) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var lightbox by remember { mutableStateOf<MediaRecord?>(null) }

    LaunchedEffect(tab) { if (tab == 1) onLoadGallery { gallery = it } }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(horizontal = 16.dp)) {
            FilterChip(selected = tab == 0, onClick = { tab = 0 }, label = { Text(stringResource(R.string.mediagen_preview)) })
            FilterChip(selected = tab == 1, onClick = { tab = 1 }, label = { Text(stringResource(R.string.mediagen_gallery)) })
            if (tab == 0) {
                FilterChip(
                    selected = pendingOnly,
                    onClick = { pendingOnly = !pendingOnly },
                    label = { Text(stringResource(R.string.mediagen_preview_only_pending)) },
                )
            }
        }
        if (tab == 0) {
            val visible = records
                .sortedByDescending { it.createdAtMillis }
                .filter { !pendingOnly || it.status == MediaGenStatus.QUEUED || it.status == MediaGenStatus.GENERATING || it.status == MediaGenStatus.ERROR || it.status == MediaGenStatus.IDLE }
            if (visible.isEmpty()) {
                SheetHint(stringResource(R.string.mediagen_gallery_empty))
            } else {
                LazyColumn(modifier = Modifier.fillMaxWidth().height(420.dp)) {
                    items(visible, key = { it.id }) { record ->
                        MediaPreviewRow(
                            record = record,
                            dataRoot = dataRoot,
                            onRetry = onRetry,
                            onOpen = { lightbox = record },
                        )
                    }
                }
            }
        } else {
            val done = gallery.filter { it.status == MediaGenStatus.DONE }
            if (done.isEmpty()) {
                SheetHint(stringResource(R.string.mediagen_gallery_empty))
            } else {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 16.dp),
                ) {
                    TextButton(onClick = {
                        selected = if (selected.size == done.size) emptySet() else done.map { it.id }.toSet()
                    }) { Text(stringResource(R.string.mediagen_select_all)) }
                    Spacer(Modifier.weight(1f))
                    TextButton(
                        enabled = selected.isNotEmpty(),
                        onClick = {
                            onDeleteMedia(done.filter { it.id in selected })
                            selected = emptySet()
                        },
                    ) { Text(stringResource(R.string.mediagen_delete_selected)) }
                }
                LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    modifier = Modifier.fillMaxWidth().height(420.dp),
                ) {
                    items(done, key = { it.id }) { record ->
                        val isSelected = record.id in selected
                        Column(modifier = Modifier.padding(4.dp)) {
                            // Tap previews (lightbox); the checkbox is the only selection input.
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(110.dp)
                                    .clickable { lightbox = record },
                            ) {
                                GalleryThumb(record = record, dataRoot = dataRoot, modifier = Modifier.fillMaxSize())
                                if (record.mediaType == MEDIA_TYPE_VIDEO) {
                                    Icon(
                                        Icons.Filled.PlayArrow,
                                        contentDescription = null,
                                        tint = Color.White.copy(alpha = 0.9f),
                                        modifier = Modifier.align(Alignment.Center).size(32.dp),
                                    )
                                }
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(checked = isSelected, onCheckedChange = {
                                    selected = if (it) selected + record.id else selected - record.id
                                })
                                Text(
                                    text = record.prefixName?.takeIf { it.isNotBlank() }
                                        ?: "${record.sessionId.take(8)}…",
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }

    lightbox?.let { record ->
        MediaLightbox(
            record = record,
            dataRoot = dataRoot,
            defaultSound = videoDefaultSound,
            onDismiss = { lightbox = null },
        )
    }
}

/** Gallery cell thumbnail: the poster frame for videos, the file itself for images. */
@Composable
private fun GalleryThumb(record: MediaRecord, dataRoot: File, modifier: Modifier = Modifier) {
    val file = remember(record.relativePath, record.posterPath) {
        val rel = record.posterPath?.takeIf { it.isNotBlank() && record.mediaType == MEDIA_TYPE_VIDEO }
            ?: record.relativePath
        rel?.let { dataRoot.resolve(it).takeIf { f -> f.isFile } }
    }
    if (file == null) {
        Box(modifier, contentAlignment = Alignment.Center) {
            Text(
                stringResource(R.string.mediagen_media_slot_pending),
                style = MaterialTheme.typography.labelSmall,
            )
        }
    } else {
        AsyncImage(
            model = file,
            contentDescription = record.rawPrompt,
            contentScale = ContentScale.Crop,
            modifier = modifier,
        )
    }
}

@Composable
private fun SheetHint(text: String) {
    Column(modifier = Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun MediaPreviewRow(
    record: MediaRecord,
    dataRoot: File,
    onRetry: (String) -> Unit,
    onOpen: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Icon(
            imageVector = when (record.status) {
                MediaGenStatus.DONE -> Icons.Filled.CheckCircle
                MediaGenStatus.ERROR -> Icons.Filled.ErrorOutline
                else -> Icons.Filled.HourglassEmpty
            },
            contentDescription = null,
            tint = when (record.status) {
                MediaGenStatus.DONE -> MaterialTheme.colorScheme.primary
                MediaGenStatus.ERROR -> MaterialTheme.colorScheme.error
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(8.dp))
        Column(modifier = Modifier.weight(1f)) {
            val prompt = record.finalPrompt.ifBlank { record.rawPrompt }
            Text(prompt, style = MaterialTheme.typography.bodySmall, maxLines = 2)
            record.error?.let {
                Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error, maxLines = 1)
            }
            if (record.status == MediaGenStatus.DONE) {
                Box(modifier = Modifier.padding(top = 4.dp).clickable(onClick = onOpen)) {
                    GalleryThumb(
                        record = record,
                        dataRoot = dataRoot,
                        modifier = Modifier.fillMaxWidth().height(120.dp),
                    )
                    if (record.mediaType == MEDIA_TYPE_VIDEO) {
                        Icon(
                            Icons.Filled.PlayArrow,
                            contentDescription = null,
                            tint = Color.White.copy(alpha = 0.9f),
                            modifier = Modifier.align(Alignment.Center).size(32.dp),
                        )
                    }
                }
            }
        }
        if (record.status != MediaGenStatus.DONE) {
            TextButton(onClick = { onRetry(record.id) }) {
                Text(stringResource(R.string.mediagen_retry))
            }
        }
    }
}
