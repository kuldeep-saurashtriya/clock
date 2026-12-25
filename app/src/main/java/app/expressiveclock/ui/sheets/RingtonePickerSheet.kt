package app.expressiveclock.ui.sheets

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.expressiveclock.ui.elasticClickable
import kotlinx.coroutines.launch

private val RingtoneCardShape = RoundedCornerShape(22.dp)

private enum class RingtoneSubPage(val title: String) {
    CLASSIC("Classic"),
    NATURE("Nature"),
}

private data class SystemRingtoneItem(
    val title: String,
    val uri: String,
    val isNature: Boolean,
)

private val NATURE_TONE_KEYWORDS = setOf(
    "night sky",
    "twinkling stars",
    "sunrise",
    "sunset",
    "meditation",
    "far away",
    "verdant lotus pond",
    "lotus by moonlight",
    "shimmer",
    "first rays",
    "waking city",
    "forest morning",
    "blanket of snow",
    "tranquil",
    "rain",
    "ocean",
    "river",
    "wind",
    "birds",
    "morning",
    "nature",
    "brook",
    "campfire",
    "meadow",
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RingtonePickerSheet(
    currentSoundUri: String?,
    currentSoundLabel: String,
    onSelectSoundUri: (String?) -> Unit,
    onPickDeviceAudio: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val previewPlayer = remember { RingtonePreviewPlayer() }
    val allSystemTones = remember(context) { loadAllSystemRingtones(context) }
    val classicTones = remember(allSystemTones) { allSystemTones.filter { !it.isNature } }
    val natureTones = remember(allSystemTones) { allSystemTones.filter { it.isNature } }

    var activeSubPage by remember { mutableStateOf<RingtoneSubPage?>(null) }

    val isDefault = currentSoundUri == null
    val isNone = currentSoundUri == SILENT
    val isCustomFile = currentSoundUri != null &&
            currentSoundUri != SILENT &&
            currentSoundUri.startsWith("file://")
    val isClassicSelected = currentSoundUri != null && classicTones.any { it.uri == currentSoundUri }
    val isNatureSelected = currentSoundUri != null && natureTones.any { it.uri == currentSoundUri }

    DisposableEffect(Unit) {
        onDispose { previewPlayer.stop() }
    }

    ModalBottomSheet(
        onDismissRequest = {
            previewPlayer.stop()
            onDismiss()
        },
        sheetState = sheetState,
        shape = AlarmSheetShape,
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        val subPage = activeSubPage
        if (subPage != null) {
            val list = if (subPage == RingtoneSubPage.NATURE) natureTones else classicTones
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 22.dp, vertical = 6.dp)
                    .padding(bottom = 18.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(
                        onClick = {
                            previewPlayer.stop()
                            activeSubPage = null
                        },
                    ) {
                        Icon(
                            Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back",
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    Spacer(Modifier.width(4.dp))
                    Text(
                        subPage.title,
                        style = MaterialTheme.typography.titleLargeEmphasized,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }

                Spacer(Modifier.height(10.dp))

                if (list.isEmpty()) {
                    Text(
                        "No ${subPage.title.lowercase()} ringtones found.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 20.dp),
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 460.dp)
                            .clip(RingtoneCardShape)
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                            .border(
                                1.dp,
                                MaterialTheme.colorScheme.outlineVariant.copy(alpha = .25f),
                                RingtoneCardShape,
                            ),
                    ) {
                        itemsIndexed(list, key = { _, item -> item.uri }) { index, item ->
                            RingtoneRadioRow(
                                label = item.title,
                                selected = currentSoundUri == item.uri,
                                onClick = {
                                    onSelectSoundUri(item.uri)
                                    previewPlayer.play(context, Uri.parse(item.uri))
                                },
                            )
                            if (index < list.lastIndex) {
                                HorizontalDivider(
                                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .30f),
                                    modifier = Modifier.padding(horizontal = 16.dp),
                                )
                            }
                        }
                    }
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 22.dp, vertical = 6.dp)
                    .padding(bottom = 18.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(
                        onClick = {
                            previewPlayer.stop()
                            scope.launch { sheetState.hide() }.invokeOnCompletion {
                                onDismiss()
                            }
                        },
                    ) {
                        Icon(
                            Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back",
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    Spacer(Modifier.width(4.dp))
                    Text(
                        "Ringtone",
                        style = MaterialTheme.typography.titleLargeEmphasized,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }

                Spacer(Modifier.height(10.dp))

                // Top card: Default & None
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RingtoneCardShape)
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        .border(
                            1.dp,
                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = .25f),
                            RingtoneCardShape,
                        ),
                ) {
                    RingtoneRadioRow(
                        label = "Default",
                        selected = isDefault,
                        onClick = {
                            onSelectSoundUri(null)
                            val defaultUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
                            if (defaultUri != null) previewPlayer.play(context, defaultUri)
                        },
                    )
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .30f),
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                    RingtoneRadioRow(
                        label = "None",
                        selected = isNone,
                        onClick = {
                            previewPlayer.stop()
                            onSelectSoundUri(SILENT)
                        },
                    )
                }

                Spacer(Modifier.height(18.dp))

                Text(
                    "System",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 12.dp, bottom = 8.dp),
                )

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RingtoneCardShape)
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        .border(
                            1.dp,
                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = .25f),
                            RingtoneCardShape,
                        ),
                ) {
                    RingtoneNavRow(
                        label = "Classic",
                        trailing = if (isClassicSelected) currentSoundLabel else null,
                        onClick = {
                            previewPlayer.stop()
                            activeSubPage = RingtoneSubPage.CLASSIC
                        },
                    )
                    if (natureTones.isNotEmpty()) {
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .30f),
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
                        RingtoneNavRow(
                            label = "Nature",
                            trailing = if (isNatureSelected) currentSoundLabel else null,
                            onClick = {
                                previewPlayer.stop()
                                activeSubPage = RingtoneSubPage.NATURE
                            },
                        )
                    }
                }

                Spacer(Modifier.height(18.dp))

                Text(
                    "Custom",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 12.dp, bottom = 8.dp),
                )

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RingtoneCardShape)
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        .border(
                            1.dp,
                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = .25f),
                            RingtoneCardShape,
                        ),
                ) {
                    RingtoneNavRow(
                        label = "On this device",
                        trailing = if (isCustomFile) currentSoundLabel else null,
                        onClick = {
                            previewPlayer.stop()
                            onPickDeviceAudio()
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun RingtoneRadioRow(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(58.dp)
            .elasticClickable(onClick = onClick)
            .padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        RadioButton(
            selected = selected,
            onClick = null,
            colors = RadioButtonDefaults.colors(
                selectedColor = MaterialTheme.colorScheme.primary,
                unselectedColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = .55f),
            ),
        )
    }
}

@Composable
private fun RingtoneNavRow(
    label: String,
    trailing: String?,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(60.dp)
            .elasticClickable(onClick = onClick)
            .padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.width(12.dp))
        Text(
            trailing.orEmpty(),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            "›",
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun loadAllSystemRingtones(context: Context): List<SystemRingtoneItem> {
    return runCatching {
        val rm = RingtoneManager(context).apply {
            setType(RingtoneManager.TYPE_ALARM or RingtoneManager.TYPE_RINGTONE)
        }
        val seenTitles = HashSet<String>()
        val items = mutableListOf<SystemRingtoneItem>()
        rm.cursor?.use { cursor ->
            while (cursor.moveToNext()) {
                val title = cursor.getString(RingtoneManager.TITLE_COLUMN_INDEX)
                    ?.trim()
                    ?.takeIf { it.isNotBlank() }
                    ?: continue
                val key = title.lowercase()
                if (!seenTitles.add(key)) continue
                val uri = rm.getRingtoneUri(cursor.position)?.toString() ?: continue
                val isNature = NATURE_TONE_KEYWORDS.any { kw -> key == kw || key.contains(kw) }
                items.add(SystemRingtoneItem(title = title, uri = uri, isNature = isNature))
            }
        }
        items.sortedWith(
            compareByDescending<SystemRingtoneItem> { it.title.startsWith("OnePlus", ignoreCase = true) }
                .thenBy { it.title.lowercase() }
        )
    }.getOrDefault(emptyList())
}

private class RingtonePreviewPlayer {
    private var player: MediaPlayer? = null

    fun play(context: Context, uri: Uri) {
        stop()
        runCatching {
            player = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                if (uri.scheme == "file" && uri.path != null) {
                    setDataSource(uri.path!!)
                } else {
                    setDataSource(context, uri)
                }
                isLooping = false
                setOnCompletionListener { stop() }
                prepare()
                start()
            }
        }.onFailure { stop() }
    }

    fun stop() {
        runCatching { player?.stop() }
        runCatching { player?.release() }
        player = null
    }
}