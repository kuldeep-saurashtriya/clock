package app.expressiveclock.alarm

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.getSystemService
import app.expressiveclock.R
import app.expressiveclock.core.AlarmVibration
import app.expressiveclock.data.ClockStore
import app.expressiveclock.data.SILENT
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The ringer.
 */
class AlarmService : Service() {

    private var player: MediaPlayer? = null
    private var vibrator: Vibrator? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var silenceJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Notifications.ensureChannels(this)
        when (intent?.action) {
            ACTION_START -> startRinging(intent.getLongExtra(AlarmReceiver.EXTRA_ID, -1L))
            ACTION_START_TIMER -> startTimerChime()
            else -> stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun acquireWakeLock(timeoutMinutes: Int) {
        releaseWakeLock()
        val pm = getSystemService<PowerManager>() ?: return
        val timeoutMs = ((timeoutMinutes.takeIf { it > 0 } ?: 60) * 60_000L) + 10_000L
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ExpressiveClock:AlarmRing").apply {
            setReferenceCounted(false)
            acquire(timeoutMs)
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
        wakeLock = null
    }

    private fun startRinging(id: Long) {
        scope.launch {
            val store = ClockStore(this@AlarmService)
            val alarm = store.alarmsNow().firstOrNull { it.id == id }
            val settings = store.settingsNow()
            val label = alarm?.label?.ifBlank { null } ?: "Alarm"

            acquireWakeLock(settings.alarms.silenceAfterMinutes)
            foreground(ringingNotification(this@AlarmService, id, label))
            val soundUri = alarm?.soundUri
            if (soundUri != SILENT) {
                play(soundUri?.let(Uri::parse) ?: defaultAlarmUri())
            }
            val vibration = alarm?.vibrationPattern
                ?: if (alarm?.vibrate == false) AlarmVibration.NONE else AlarmVibration.DEFAULT
            if (vibration.isEnabled) {
                startAlarmVibration(vibration)
            }

            silenceJob = launch {
                val minutes = settings.alarms.silenceAfterMinutes
                if (minutes <= 0) return@launch
                delay(minutes * 60_000L)
                stopSelf()
            }
        }
    }

    private fun startTimerChime() {
        scope.launch {
            val settings = ClockStore(this@AlarmService).settingsNow()
            acquireWakeLock(settings.alarms.silenceAfterMinutes)
            foreground(timerNotification(this@AlarmService))
            val soundUri = settings.timers.soundUri
            if (soundUri != SILENT) {
                play(soundUri?.let(Uri::parse) ?: defaultAlarmUri())
            }
            if (settings.timers.vibrate) vibrate(TIMER_PATTERN)
            silenceJob = launch {
                val minutes = settings.alarms.silenceAfterMinutes
                if (minutes <= 0) return@launch
                delay(minutes * 60_000L)
                stopSelf()
            }
        }
    }

    private fun foreground(n: android.app.Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(Notifications.ID_RINGING, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else {
            startForeground(Notifications.ID_RINGING, n)
        }
    }

    private fun play(uri: Uri) {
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
                    setDataSource(this@AlarmService, uri)
                }
                isLooping = true
                prepare()
                start()
            }
        }.onFailure { e ->
            Log.e(TAG, "Failed to play $uri: ${e.message}", e)
            runCatching {
                player = MediaPlayer.create(this, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM))
                    ?.apply { isLooping = true; start() }
            }
        }
    }

    private fun startAlarmVibration(pattern: AlarmVibration) {
        cancelOplusVibration(this)
        val v = resolveVibrator(this)
        vibrator = v
        v?.cancel()
        if (!pattern.isEnabled) return

        // 1. Trigger native O-Haptics prebaked ringtone waveform (4..8 -> firmware 41..45)
        val ringtoneType = pattern.oplusRingtoneType
        if (ringtoneType != null && tryOplusVibrate(this, ringtoneType, loop = true)) {
            return
        }

        // 2. Fallback for Default or non-OnePlus devices
        vibrator = triggerWaveform(this, pattern, repeatIndex = 0)
    }

    private fun vibrate(pattern: LongArray) {
        val v = resolveVibrator(this) ?: return
        vibrator = v
        if (!v.hasVibrator()) return
        v.cancel()
        triggerEffect(v, VibrationEffect.createWaveform(pattern, 0))
    }

    override fun onDestroy() {
        silenceJob?.cancel()
        runCatching { player?.stop() }
        player?.release()
        player = null
        cancelOplusVibration(this)
        vibrator?.cancel()
        releaseWakeLock()
        scope.cancel()
        NotificationManagerCompat.from(this).cancel(Notifications.ID_RINGING)
        super.onDestroy()
    }

    private fun defaultAlarmUri(): Uri =
        RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)

    companion object {
        private const val TAG = "AlarmService"
        private const val OPLUS_LINEARMOTOR_SERVICE = "linearmotor"

        const val ACTION_START = "app.expressiveclock.RING"
        const val ACTION_START_TIMER = "app.expressiveclock.RING_TIMER"

        private val TIMER_PATTERN = longArrayOf(0, 300, 200, 300, 900)

        @Volatile
        private var lastOplusEffect: Any? = null

        fun stop(context: Context) {
            context.stopService(Intent(context, AlarmService::class.java))
        }

        private fun resolveVibrator(context: Context): Vibrator? =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                context.getSystemService<VibratorManager>()?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService<Vibrator>()
            }

        private fun alarmAudioAttributes(): AudioAttributes =
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()

        private fun triggerEffect(v: Vibrator, effect: VibrationEffect) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val attrs = VibrationAttributes.Builder()
                    .setUsage(VibrationAttributes.USAGE_ALARM)
                    .build()
                v.vibrate(effect, attrs)
            } else {
                @Suppress("DEPRECATION")
                v.vibrate(effect, alarmAudioAttributes())
            }
        }

        private fun triggerWaveform(
            context: Context,
            pattern: AlarmVibration,
            repeatIndex: Int,
        ): Vibrator? {
            val v = resolveVibrator(context) ?: return null
            v.cancel()
            if (!pattern.isEnabled || !v.hasVibrator() || pattern.timings.isEmpty()) return v

            val effect = if (v.hasAmplitudeControl() && pattern.amplitudes.size == pattern.timings.size) {
                VibrationEffect.createWaveform(pattern.timings, pattern.amplitudes, repeatIndex)
            } else {
                VibrationEffect.createWaveform(pattern.timings, repeatIndex)
            }
            triggerEffect(v, effect)
            return v
        }

        private fun invokeBuilderIfPresent(
            builderClass: Class<*>,
            builder: Any,
            methodName: String,
            paramType: Class<*>,
            value: Any,
        ) {
            runCatching {
                builderClass.getMethod(methodName, paramType).invoke(builder, value)
            }
        }

        private fun tryOplusVibrate(context: Context, ringtoneType: Int, loop: Boolean): Boolean {
            return runCatching {
                val lmv = context.applicationContext.getSystemService(OPLUS_LINEARMOTOR_SERVICE)
                    ?: return false

                val effectClass = Class.forName("com.oplus.os.WaveformEffect")
                val builderClass = Class.forName("com.oplus.os.WaveformEffect\$Builder")
                val builder = builderClass.getDeclaredConstructor().newInstance()

                // Match stock OnePlus Clock parameters:
                // effectType=-1, effectStrength=-1, ringtoneVibrateType=4..8,
                // isRingtoneCustomized=false, strengthSettingEnabled=true, asynchronous=false, usageHint=4
                builderClass.getMethod("setRingtoneVibrateType", Int::class.javaPrimitiveType)
                    .invoke(builder, ringtoneType)

                invokeBuilderIfPresent(builderClass, builder, "setEffectLoop", Boolean::class.javaPrimitiveType!!, loop)
                invokeBuilderIfPresent(builderClass, builder, "setIsRingtoneCustomized", Boolean::class.javaPrimitiveType!!, false)
                invokeBuilderIfPresent(builderClass, builder, "setStrengthSettingEnabled", Boolean::class.javaPrimitiveType!!, true)
                invokeBuilderIfPresent(builderClass, builder, "setAsynchronous", Boolean::class.javaPrimitiveType!!, false)
                invokeBuilderIfPresent(builderClass, builder, "setUsageHint", Int::class.javaPrimitiveType!!, AudioAttributes.USAGE_ALARM)

                val effect = builderClass.getMethod("build").invoke(builder) ?: return false
                lmv.javaClass.getMethod("vibrate", effectClass).invoke(lmv, effect)

                lastOplusEffect = effect
                Log.d(TAG, "Triggered native Oplus ringtoneVibrateType=$ringtoneType loop=$loop")
                true
            }.onFailure { e ->
                Log.w(TAG, "Oplus LinearmotorVibrator failed for ringtoneType=$ringtoneType: ${e.message}", e)
            }.getOrDefault(false)
        }

        private fun cancelOplusVibration(context: Context) {
            val prev = lastOplusEffect
            lastOplusEffect = null
            if (prev == null) return
            runCatching {
                val lmv = context.applicationContext.getSystemService(OPLUS_LINEARMOTOR_SERVICE) ?: return
                val effectClass = Class.forName("com.oplus.os.WaveformEffect")
                lmv.javaClass.getMethod("cancelVibrate", effectClass).invoke(lmv, prev)
            }
        }

        fun cancelPreviewVibration(context: Context) {
            cancelOplusVibration(context)
            runCatching { resolveVibrator(context)?.cancel() }
        }

        fun previewVibration(context: Context, pattern: AlarmVibration) {
            cancelPreviewVibration(context)
            if (!pattern.isEnabled) return

            val ringtoneType = pattern.oplusRingtoneType
            if (ringtoneType != null && tryOplusVibrate(context, ringtoneType, loop = false)) {
                return
            }

            runCatching {
                triggerWaveform(context, pattern, repeatIndex = -1)
            }.onFailure { e ->
                Log.w(TAG, "Preview vibration failed for ${pattern.name}: ${e.message}", e)
            }
        }

        private fun ringingNotification(context: Context, id: Long, label: String) =
            NotificationCompat.Builder(context, Notifications.CHANNEL_ALARM)
                .setSmallIcon(R.drawable.ic_stat_alarm)
                .setContentTitle(label)
                .setContentText("Alarm")
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setOngoing(true)
                .setAutoCancel(false)
                .setContentIntent(Notifications.openApp(context, Notifications.TAB_ALARMS))
                .addAction(0, "Snooze", Notifications.broadcast(context, ClockActionReceiver.ACTION_SNOOZE, 10, id))
                .addAction(0, "Dismiss", Notifications.broadcast(context, ClockActionReceiver.ACTION_DISMISS, 11, id))
                .build()

        private fun timerNotification(context: Context) =
            NotificationCompat.Builder(context, Notifications.CHANNEL_ALARM)
                .setSmallIcon(R.drawable.ic_stat_timer)
                .setContentTitle("Timer")
                .setContentText("Time's up")
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setOngoing(true)
                .setContentIntent(Notifications.openApp(context, Notifications.TAB_TIMERS))
                .addAction(0, "Stop", Notifications.broadcast(context, ClockActionReceiver.ACTION_TIMER_CANCEL, 24))
                .build()
    }
}