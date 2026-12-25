package app.expressiveclock.ui.sheets

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import app.expressiveclock.core.Alarm
import app.expressiveclock.data.WeekStart
import app.expressiveclock.data.order
import kotlinx.coroutines.launch
import java.time.LocalTime

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AlarmEditSheet(
    initial: Alarm,
    weekStart: WeekStart,
    onDismiss: () -> Unit,
    onSave: (Alarm) -> Unit,
    onDelete: ((Long) -> Unit)?,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val is24Hour = android.text.format.DateFormat.is24HourFormat(context)

    var hour by rememberSaveable(initial.id) { mutableStateOf(initial.time.hour) }
    var minute by rememberSaveable(initial.id) { mutableStateOf(initial.time.minute) }
    var pm by rememberSaveable(initial.id) { mutableStateOf(initial.time.hour >= 12) }
    var editingHour by rememberSaveable(initial.id) { mutableStateOf(true) }
    var label by rememberSaveable(initial.id) { mutableStateOf(initial.label) }
    var days by remember(initial.id) { mutableStateOf(initial.days) }
    var vibrationPattern by rememberSaveable(initial.id) { mutableStateOf(initial.vibrationPattern) }
    var soundUri by rememberSaveable(initial.id) { mutableStateOf(initial.soundUri) }

    var showRingtoneSheet by remember { mutableStateOf(false) }

    val audioFilePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { picked: Uri? ->
        if (picked != null) {
            val persisted = CustomSoundStorage.persistIfExternal(context, picked)
            if (persisted != null) {
                soundUri = persisted.toString()
            }
        }
    }

    val soundLabel = remember(soundUri) {
        when {
            soundUri == null -> "Default"
            soundUri == SILENT -> "None"
            else -> CustomSoundStorage.getSoundTitle(context, soundUri)
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = AlarmSheetShape,
        containerColor = androidx.compose.material3.MaterialTheme.colorScheme.surface,
    ) {
        AlarmPickerSheetContent(
            title = "Edit Alarm",
            hour = hour,
            minute = minute,
            is24Hour = is24Hour,
            pm = pm,
            editingHour = editingHour,
            label = label,
            days = days,
            weekOrder = weekStart.order(systemFirstDay()),
            vibrationPattern = vibrationPattern,
            soundLabel = soundLabel,
            showDelete = onDelete != null,
            onHourChange = { hour = it },
            onMinuteChange = { minute = it },
            onPmChange = { pm = it },
            onEditingHourChange = { editingHour = it },
            onLabelChange = { label = it },
            onToggleDay = { day -> days = if (day in days) days - day else days + day },
            onVibrationPatternChange = { vibrationPattern = it },
            onSoundClick = { showRingtoneSheet = true },
            onCancel = {
                scope.launch {
                    sheetState.hide()
                }.invokeOnCompletion {
                    onDismiss()
                }
            },
            onSave = {
                val saveHour = if (is24Hour) hour else if (pm) (hour % 12) + 12 else hour % 12
                val updated = initial.copy(
                    time = LocalTime.of(saveHour, minute),
                    label = label.trim(),
                    days = days,
                    enabled = true,
                    vibrate = vibrationPattern.isEnabled,
                    soundUri = soundUri,
                    vibrationPattern = vibrationPattern,
                )
                scope.launch {
                    sheetState.hide()
                }.invokeOnCompletion {
                    onSave(updated)
                }
            },
            onDelete = {
                scope.launch {
                    sheetState.hide()
                }.invokeOnCompletion {
                    onDelete?.invoke(initial.id)
                    onDismiss()
                }
            },
        )
        if (showRingtoneSheet) {
            RingtonePickerSheet(
                currentSoundUri = soundUri,
                currentSoundLabel = soundLabel,
                onSelectSoundUri = { soundUri = it },
                onPickDeviceAudio = { audioFilePicker.launch(arrayOf("audio/*")) },
                onDismiss = { showRingtoneSheet = false },
            )
        }
    }
}