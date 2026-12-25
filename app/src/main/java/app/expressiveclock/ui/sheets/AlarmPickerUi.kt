package app.expressiveclock.ui.sheets

import android.os.Build
import android.view.HapticFeedbackConstants
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Label
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.Vibration
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.expressiveclock.alarm.AlarmService
import app.expressiveclock.core.AlarmVibration
import app.expressiveclock.ui.elasticClickable
import app.expressiveclock.ui.theme.ClockFace
import app.expressiveclock.ui.theme.Numerals
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.format.TextStyle as DayTextStyle
import java.time.temporal.WeekFields
import java.util.Locale
import kotlin.math.abs

/** Special sound URI value used when an alarm/timer is explicitly silent. */
internal const val SILENT = "silent"

/** Returns the locale/system-defined first day of the week. */
internal fun systemFirstDay(): DayOfWeek = WeekFields.of(Locale.getDefault()).firstDayOfWeek

internal val AlarmSheetShape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp)
private val AlarmCardShape = RoundedCornerShape(22.dp)
private val TickerItemHeight = 72.dp
private val TickerViewportHeight = 184.dp
private val TickerHighlightHeight = 58.dp
private val TickerFrameShape = RoundedCornerShape(26.dp)

/** Shared Material-card presentation used by both the create and edit alarm sheets. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AlarmPickerSheetContent(
    title: String,
    hour: Int,
    minute: Int,
    is24Hour: Boolean,
    pm: Boolean,
    editingHour: Boolean,
    label: String,
    days: Set<DayOfWeek>,
    weekOrder: List<DayOfWeek>,
    vibrationPattern: AlarmVibration,
    soundLabel: String,
    showDelete: Boolean,
    onHourChange: (Int) -> Unit,
    onMinuteChange: (Int) -> Unit,
    onPmChange: (Boolean) -> Unit,
    onEditingHourChange: (Boolean) -> Unit,
    onLabelChange: (String) -> Unit,
    onToggleDay: (DayOfWeek) -> Unit,
    onVibrationPatternChange: (AlarmVibration) -> Unit,
    onSoundClick: () -> Unit,
    onCancel: () -> Unit,
    onSave: () -> Unit,
    onDelete: () -> Unit,
) {
    var showVibrationPicker by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(AlarmSheetShape)
            .navigationBarsPadding()
            .padding(horizontal = 22.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(4.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            SheetHeaderButton(
                text = "Cancel",
                primary = false,
                onClick = onCancel,
            )
            Text(
                title,
                style = MaterialTheme.typography.titleLargeEmphasized,
                color = MaterialTheme.colorScheme.onSurface,
            )
            SheetHeaderButton(
                text = "Save",
                primary = true,
                onClick = onSave,
                icon = Icons.Rounded.Check,
            )
        }

        Spacer(Modifier.height(8.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(TickerFrameShape)
                .background(MaterialTheme.colorScheme.primary.copy(alpha = .055f))
                .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = .075f), TickerFrameShape)
                .padding(horizontal = 6.dp, vertical = 2.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AlarmWheel(
                    modifier = Modifier.weight(1f),
                    values = if (is24Hour) (0..23).toList() else (1..12).toList(),
                    selected = if (is24Hour) hour else hour12(hour),
                    format = { "%02d".format(it) },
                    onSelected = {
                        if (is24Hour) onHourChange(it) else {
                            val next = if (pm) {
                                if (it == 12) 12 else it + 12
                            } else {
                                if (it == 12) 0 else it
                            }
                            onHourChange(next)
                        }
                        onEditingHourChange(true)
                    },
                )
                AlarmWheel(
                    modifier = Modifier.weight(1f),
                    values = (0..59).toList(),
                    selected = minute,
                    format = { "%02d".format(it) },
                    onSelected = {
                        onMinuteChange(it)
                        onEditingHourChange(false)
                    },
                )
            }
        }

        if (!is24Hour) {
            Spacer(Modifier.height(2.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
            ) {
                MeridiemTextButton("AM", selected = !pm, onClick = { onPmChange(false); onEditingHourChange(true) })
                Spacer(Modifier.width(8.dp))
                MeridiemTextButton("PM", selected = pm, onClick = { onPmChange(true); onEditingHourChange(true) })
            }
        }

        Spacer(Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            weekOrder.forEach { day ->
                DayChip(
                    label = day.getDisplayName(DayTextStyle.NARROW, Locale.getDefault()),
                    selected = day in days,
                    modifier = Modifier.weight(1f),
                    onClick = { onToggleDay(day) },
                )
            }
        }

        Spacer(Modifier.height(8.dp))

        AlarmNameCard(label = label, onLabelChange = onLabelChange)

        Spacer(Modifier.height(8.dp))

        AlarmOptionsCard(
            soundLabel = soundLabel,
            vibrationLabel = vibrationPattern.label,
            onSoundClick = onSoundClick,
            onVibrationClick = { showVibrationPicker = true },
        )

        if (showDelete) {
            Spacer(Modifier.height(8.dp))
            DeleteAlarmCard(onDelete = onDelete)
        }

        Spacer(Modifier.height(2.dp))
    }

    if (showVibrationPicker) {
        VibrationPickerSheet(
            selected = vibrationPattern,
            onSelect = onVibrationPatternChange,
            onDismiss = { showVibrationPicker = false },
        )
    }
}

/** Compatibility overload so expanded/tablet callers using the old boolean toggle keep compiling. */
@Composable
fun AlarmPickerSheetContent(
    title: String,
    hour: Int,
    minute: Int,
    is24Hour: Boolean,
    pm: Boolean,
    editingHour: Boolean,
    label: String,
    days: Set<DayOfWeek>,
    weekOrder: List<DayOfWeek>,
    vibrate: Boolean,
    soundLabel: String,
    showDelete: Boolean,
    onHourChange: (Int) -> Unit,
    onMinuteChange: (Int) -> Unit,
    onPmChange: (Boolean) -> Unit,
    onEditingHourChange: (Boolean) -> Unit,
    onLabelChange: (String) -> Unit,
    onToggleDay: (DayOfWeek) -> Unit,
    onVibrateChange: (Boolean) -> Unit,
    onSoundClick: () -> Unit,
    onCancel: () -> Unit,
    onSave: () -> Unit,
    onDelete: () -> Unit,
) {
    AlarmPickerSheetContent(
        title = title,
        hour = hour,
        minute = minute,
        is24Hour = is24Hour,
        pm = pm,
        editingHour = editingHour,
        label = label,
        days = days,
        weekOrder = weekOrder,
        vibrationPattern = if (vibrate) AlarmVibration.DEFAULT else AlarmVibration.NONE,
        soundLabel = soundLabel,
        showDelete = showDelete,
        onHourChange = onHourChange,
        onMinuteChange = onMinuteChange,
        onPmChange = onPmChange,
        onEditingHourChange = onEditingHourChange,
        onLabelChange = onLabelChange,
        onToggleDay = onToggleDay,
        onVibrationPatternChange = { onVibrateChange(it.isEnabled) },
        onSoundClick = onSoundClick,
        onCancel = onCancel,
        onSave = onSave,
        onDelete = onDelete,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VibrationPickerSheet(
    selected: AlarmVibration,
    onSelect: (AlarmVibration) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()

    DisposableEffect(Unit) {
        onDispose {
            AlarmService.cancelPreviewVibration(context)
        }
    }

    ModalBottomSheet(
        onDismissRequest = {
            AlarmService.cancelPreviewVibration(context)
            onDismiss()
        },
        sheetState = sheetState,
        shape = AlarmSheetShape,
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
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
                        AlarmService.cancelPreviewVibration(context)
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
                    "Vibration",
                    style = MaterialTheme.typography.titleLargeEmphasized,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }

            Spacer(Modifier.height(10.dp))

            // Top card: No vibration
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(AlarmCardShape)
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = .25f), AlarmCardShape),
            ) {
                VibrationOptionRow(
                    label = AlarmVibration.NONE.label,
                    selected = selected == AlarmVibration.NONE,
                    onClick = {
                        AlarmService.cancelPreviewVibration(context)
                        onSelect(AlarmVibration.NONE)
                    },
                )
            }

            Spacer(Modifier.height(18.dp))

            Text(
                "Vibration effect",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 12.dp, bottom = 8.dp),
            )

            // Effects card: Default, Waltz, Syncopation, Heartbeat, Long, Volley
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(AlarmCardShape)
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = .25f), AlarmCardShape),
            ) {
                AlarmVibration.EFFECTS.forEachIndexed { index, option ->
                    VibrationOptionRow(
                        label = option.label,
                        selected = selected == option,
                        onClick = {
                            onSelect(option)
                            AlarmService.previewVibration(context, option)
                        },
                    )
                    if (index < AlarmVibration.EFFECTS.lastIndex) {
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .30f),
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun VibrationOptionRow(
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
private fun AlarmWheel(
    modifier: Modifier,
    values: List<Int>,
    selected: Int,
    format: (Int) -> String,
    onSelected: (Int) -> Unit,
) {
    if (values.isEmpty()) return

    val cycleCount = 1001
    val middleCycle = cycleCount / 2
    val selectedIndex = values.indexOf(selected).coerceAtLeast(0)
    val initialVirtualIndex = middleCycle * values.size + selectedIndex

    val state = rememberLazyListState(initialFirstVisibleItemIndex = initialVirtualIndex)
    val fling = rememberSnapFlingBehavior(state)
    val view = LocalView.current
    val isInitial = remember { mutableStateOf(true) }

    LaunchedEffect(state, values) {
        snapshotFlow {
            val viewportCenter =
                (state.layoutInfo.viewportStartOffset + state.layoutInfo.viewportEndOffset) / 2
            state.layoutInfo.visibleItemsInfo
                .minByOrNull { item ->
                    abs((item.offset + item.size / 2) - viewportCenter)
                }
                ?.index
        }
            .distinctUntilChanged()
            .collect { centeredIndex ->
                centeredIndex ?: return@collect
                val valueIndex = centeredIndex.floorMod(values.size)
                values[valueIndex].let(onSelected)
                if (isInitial.value) {
                    isInitial.value = false
                } else {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    } else {
                        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    }
                }
            }
    }

    LaunchedEffect(selected) {
        if (state.isScrollInProgress) return@LaunchedEffect

        val centeredIndex = state.layoutInfo.visibleItemsInfo
            .minByOrNull { item ->
                val viewportCenter =
                    (state.layoutInfo.viewportStartOffset + state.layoutInfo.viewportEndOffset) / 2
                abs((item.offset + item.size / 2) - viewportCenter)
            }
            ?.index
            ?: return@LaunchedEffect

        val targetIndex = values.indexOf(selected)
        if (targetIndex < 0) return@LaunchedEffect

        val currentRemainder = centeredIndex.floorMod(values.size)
        var delta = targetIndex - currentRemainder
        val size = values.size
        if (delta > size / 2) delta -= size
        if (delta < -size / 2) delta += size

        if (delta != 0) {
            state.animateScrollToItem(centeredIndex + delta)
        }
    }

    Box(
        modifier = modifier.height(TickerViewportHeight),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(.82f)
                .height(TickerHighlightHeight)
                .clip(RoundedCornerShape(18.dp))
                .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = .92f))
                .align(Alignment.Center),
        )

        LazyColumn(
            state = state,
            flingBehavior = fling,
            contentPadding = PaddingValues(
                vertical = (TickerViewportHeight - TickerItemHeight) / 2,
            ),
            verticalArrangement = Arrangement.spacedBy(0.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            items(
                count = values.size * cycleCount,
                key = { it },
            ) { virtualIndex ->
                val value = values[virtualIndex.floorMod(values.size)]
                val centered = virtualIndex == state.firstVisibleItemIndex

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(TickerItemHeight),
                    contentAlignment = Alignment.Center,
                ) {
                    Numerals(
                        text = format(value),
                        capHeight = 48.dp,
                        color = if (centered) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = .52f)
                        },
                        width = ClockFace.CONDENSED,
                        weight = ClockFace.WEIGHT_ON,
                        tabular = true,
                        tracking = ClockFace.CONDENSED_TRACKING,
                        modifier = Modifier.align(Alignment.Center),
                    )
                }
            }
        }

        Box(
            Modifier
                .fillMaxWidth()
                .height(46.dp)
                .align(Alignment.TopCenter)
                .background(
                    Brush.verticalGradient(
                        0f to MaterialTheme.colorScheme.surface,
                        1f to MaterialTheme.colorScheme.surface.copy(alpha = 0f),
                    )
                ),
        )
        Box(
            Modifier
                .fillMaxWidth()
                .height(46.dp)
                .align(Alignment.BottomCenter)
                .background(
                    Brush.verticalGradient(
                        0f to MaterialTheme.colorScheme.surface.copy(alpha = 0f),
                        1f to MaterialTheme.colorScheme.surface,
                    )
                ),
        )
    }
}

private fun Int.floorMod(mod: Int): Int = ((this % mod) + mod) % mod

private fun hour12(hour: Int): Int = (hour % 12).let { if (it == 0) 12 else it }

@Composable
private fun DayChip(label: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val shapeRadius by animateDpAsState(
        targetValue = if (selected) 13.dp else 20.dp,
        animationSpec = spring(dampingRatio = .78f, stiffness = 520f),
        label = "dayChipRadius",
    )
    val fill by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh,
        animationSpec = tween(180),
        label = "dayChipFill",
    )
    val textColor by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
        animationSpec = tween(160),
        label = "dayChipText",
    )

    Box(
        modifier = modifier
            .height(46.dp)
            .clip(RoundedCornerShape(shapeRadius))
            .background(fill)
            .elasticClickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelLargeEmphasized,
            color = textColor,
        )
    }
}

@Composable
private fun MeridiemTextButton(text: String, selected: Boolean, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
        modifier = Modifier
            .height(34.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(
                if (selected) MaterialTheme.colorScheme.primaryContainer
                else MaterialTheme.colorScheme.surfaceContainerLow
            ),
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelLargeEmphasized,
            color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun AlarmNameCard(label: String, onLabelChange: (String) -> Unit) {
    var isDefaultUntouched by remember(label) { mutableStateOf(label == "Alarm") }
    var value by remember {
        mutableStateOf(TextFieldValue(text = label, selection = TextRange(label.length)))
    }

    LaunchedEffect(label) {
        if (value.text != label) {
            value = TextFieldValue(text = label, selection = TextRange(label.length))
            isDefaultUntouched = (label == "Alarm")
        }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(AlarmCardShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = .25f), AlarmCardShape)
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Outlined.Label,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(20.dp),
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    "Name",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                androidx.compose.foundation.text.BasicTextField(
                    value = value,
                    onValueChange = { newValue ->
                        if (isDefaultUntouched && value.text == "Alarm" && newValue.text != "Alarm") {
                            isDefaultUntouched = false
                        }
                        value = newValue
                        onLabelChange(value.text)
                    },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                    modifier = Modifier
                        .fillMaxWidth()
                        .onFocusChanged { focusState ->
                            if (focusState.isFocused && isDefaultUntouched && value.text == "Alarm") {
                                isDefaultUntouched = false
                                value = TextFieldValue("")
                                onLabelChange("")
                            }
                        },
                )
            }
        }
    }
}

@Composable
private fun AlarmOptionsCard(
    soundLabel: String,
    vibrationLabel: String,
    onSoundClick: () -> Unit,
    onVibrationClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(AlarmCardShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = .25f), AlarmCardShape),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(60.dp)
                .elasticClickable(onClick = onSoundClick)
                .padding(start = 16.dp, end = 16.dp, top = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OptionIconBubble(Icons.Outlined.MusicNote)
            Spacer(Modifier.width(12.dp))
            Text("Sound", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
            Spacer(Modifier.width(12.dp))
            Text(
                soundLabel,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
                textAlign = androidx.compose.ui.text.style.TextAlign.End,
            )
            Spacer(Modifier.width(8.dp))
            Text("›", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        HorizontalDivider(
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .30f),
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(60.dp)
                .elasticClickable(onClick = onVibrationClick)
                .padding(start = 16.dp, end = 16.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OptionIconBubble(Icons.Outlined.Vibration)
            Spacer(Modifier.width(12.dp))
            Text("Vibration", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
            Spacer(Modifier.width(12.dp))
            Text(
                vibrationLabel,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
                textAlign = androidx.compose.ui.text.style.TextAlign.End,
            )
            Spacer(Modifier.width(8.dp))
            Text("›", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun OptionIconBubble(icon: androidx.compose.ui.graphics.vector.ImageVector) {
    Box(
        Modifier
            .size(38.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.primaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun DeleteAlarmCard(onDelete: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(58.dp)
            .clip(AlarmCardShape)
            .background(MaterialTheme.colorScheme.errorContainer.copy(alpha = .70f))
            .elasticClickable(onClick = onDelete)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.Delete, contentDescription = "Delete alarm", tint = MaterialTheme.colorScheme.onErrorContainer)
        Spacer(Modifier.width(12.dp))
        Text("Delete Alarm", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onErrorContainer)
    }
}

@Composable
internal fun SheetHeaderButton(
    text: String,
    primary: Boolean,
    onClick: () -> Unit,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
) {
    Row(
        modifier = Modifier
            .height(46.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(
                if (primary) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.primaryContainer.copy(alpha = .70f)
            )
            .elasticClickable(onClick = onClick)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
        }
        Text(
            text,
            style = MaterialTheme.typography.labelLargeEmphasized,
            color = if (primary) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onPrimaryContainer,
        )
    }
}