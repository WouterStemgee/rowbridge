package dev.rowbridge

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.PowerManager
import android.util.Log

/**
 * Keeps the bridge running with the screen off: console frame -> rowing session -> FTMS Rower Data
 * -> every subscribed app. One session spans reconnects and pauses; while the rower is away, apps
 * keep getting the session totals with zero effort, so they stay paired. Publishes its state to
 * [BridgeStatus] for the screen and keeps a live notification.
 * Logs to tag "RowBridge" (`adb logcat -s RowBridge`).
 */
class BridgeService : Service(), ConsoleLink.Listener {
    private val thread = HandlerThread("RowBridge")
    private lateinit var handler: Handler
    private lateinit var console: ConsoleLink
    private lateinit var virtualRower: VirtualRower
    private var session = RowingSession()
    private var lastFrameAtMs = 0L
    private var lastFrame = ByteArray(0) // raw frames are logged when they change, to study the console
    private var lastLoggedSecond = -1
    private var lastWorkoutStartMs = 0L
    private var calibrator: LevelCalibrator? = null
    private var heartRateLink: HeartRateLink? = null
    private var strapHeartRateAtMs = 0L
    private var lastNotificationText = ""
    private var resistanceRequestedAtMs = 0L
    private val notifications by lazy { getSystemService(NotificationManager::class.java) }
    private val wakeLock by lazy {
        getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "RowBridge:bridge")
    }

    override fun onCreate() {
        super.onCreate()
        startForeground(NOTIFICATION_ID, notification(BridgeState()), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        wakeLock.acquire(MAX_SESSION_MS) // keeps the CPU on with the screen off; released on Stop
        PowerFactor.load(this)
        thread.start()
        handler = Handler(thread.looper)
        console = ConsoleLink(this, handler, this)
        virtualRower = VirtualRower(this, handler, onStatus = ::log, onControl = ::onAppControl)
        BridgeStatus.update { BridgeState(running = true, phoneName = virtualRower.phoneName) }
        handler.post {
            virtualRower.start()
            console.start()
            handler.postDelayed(everySecond, TICK_MS)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> stopSelf()
            ACTION_START_WORKOUT -> handler.post { console.startWorkout(); log("Sent start workout to the console") }
            ACTION_STOP_WORKOUT -> handler.post { console.stopWorkout(); log("Sent stop workout to the console") }
            ACTION_NEW_SESSION -> handler.post { startNewSession() }
            ACTION_CALIBRATE_START -> handler.post { startCalibration() }
            ACTION_CALIBRATE_STOP -> handler.post { stopCalibration() }
            ACTION_SET_RESISTANCE -> {
                val level = intent.getIntExtra(EXTRA_LEVEL, 0)
                if (level > 0) handler.post { setResistance(level, by = "the app") }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        handler.post {
            handler.removeCallbacks(everySecond)
            console.stop()
            heartRateLink?.stop()
            virtualRower.stop()
        }
        thread.quitSafely()
        if (wakeLock.isHeld) wakeLock.release()
        BridgeStatus.reset()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onConsoleStatus(link: RowerLink?, message: String) {
        if (link != null) BridgeStatus.update { it.copy(rower = link, rowerName = console.deviceName) }
        log(message)
    }

    override fun onConsoleConnected() = session.consoleRestarted()

    override fun onConsoleFrame(frame: ByteArray) {
        lastFrameAtMs = System.currentTimeMillis()
        if (!frame.contentEquals(lastFrame)) log("raw ${frame.joinToString(" ") { "%02x".format(it) }}")
        lastFrame = frame
        val reading = DomyosProtocol.parseStatusFrame(frame)
        if (!reading.workoutRunning) startConsoleWorkout()
        val state = session.update(reading)
        if (BridgeStatus.current.requestedResistance == reading.resistance) {
            log("Console is now at resistance level ${reading.resistance}")
            BridgeStatus.update { it.copy(requestedResistance = null) }
        }
        publish(state)
        calibrate(state)
        if (state.elapsedS != lastLoggedSecond) {
            lastLoggedSecond = state.elapsedS
            val current = BridgeStatus.current
            log(
                "${describe(current.rowing ?: state)} (console ${state.powerW} W ×%.2f, level ${state.resistance}, HR %s) -> ${virtualRower.subscriberCount} app(s)"
                    .format(current.powerFactor, current.heartRate ?: "-"),
            )
        }
    }

    /**
     * A console that is not running a workout counts no strokes (it happens after a reconnect, and the
     * user would otherwise have to press QUIT). Start one, retrying now and then until it runs.
     */
    private fun startConsoleWorkout() {
        val now = System.currentTimeMillis()
        if (now - lastWorkoutStartMs < WORKOUT_START_RETRY_MS) return
        lastWorkoutStartMs = now
        console.startWorkout()
        log("Console was not running a workout; started one")
    }

    private fun publish(consoleState: RowingState) {
        val factor = PowerFactor.current(consoleState.resistance)
        val state = consoleState.withPowerFactor(factor)
        virtualRower.publish(Ftms.encodeRowerData(state))
        BridgeStatus.update {
            it.copy(rowing = state, consoleWatts = consoleState.powerW, powerFactor = factor, appsReceiving = virtualRower.subscriberCount)
        }
    }

    /** Once a second: keep apps fed while the rower is away, refresh link state and the notification. */
    private val everySecond: Runnable = object : Runnable {
        override fun run() {
            if (System.currentTimeMillis() - lastFrameAtMs > TICK_MS) publish(session.latest.paused())
            if (System.currentTimeMillis() - strapHeartRateAtMs > HEART_RATE_FRESH_MS) {
                BridgeStatus.update { if (it.strapHeartRate == null) it else it.copy(strapHeartRate = null) }
            }
            BridgeStatus.update {
                it.copy(
                    appsReceiving = virtualRower.subscriberCount,
                    advertising = virtualRower.advertising,
                    advertisingProblem = virtualRower.advertisingProblem,
                )
            }
            val requested = BridgeStatus.current.requestedResistance
            if (requested != null && System.currentTimeMillis() - resistanceRequestedAtMs > RESISTANCE_TIMEOUT_MS) {
                log("Console did not change to resistance level $requested")
                BridgeStatus.update { it.copy(requestedResistance = null) }
            }
            refreshNotification()
            handler.postDelayed(this, TICK_MS)
        }
    }

    /**
     * A training app's FTMS command. Logged raw, so we can learn what each app sends. Reset starts a
     * fresh session; a resistance target sets the console's level; a power target is shown as a goal
     * (a rower's power comes from the rider, the brake can't hold it).
     */
    private fun onAppControl(request: ByteArray) {
        val command = Ftms.parseControlPoint(request)
        val raw = request.joinToString(" ") { "%02x".format(it) }
        val description = command?.let(Ftms::describe) ?: "Malformed command"
        log("App command: $description [$raw]")
        BridgeStatus.update { it.copy(lastAppCommand = "$description ($raw)") }
        when (command) {
            Ftms.AppCommand.Reset -> {
                startNewSession()
                BridgeStatus.update { it.copy(targetPowerW = null) }
            }
            is Ftms.AppCommand.TargetResistance -> setResistance(Math.round(command.level).toInt(), by = "the training app")
            is Ftms.AppCommand.TargetPower -> BridgeStatus.update { it.copy(targetPowerW = command.watts.takeIf { w -> w > 0 }) }
            else -> Unit
        }
    }

    private fun setResistance(level: Int, by: String) {
        val clamped = level.coerceIn(DomyosProtocol.MIN_RESISTANCE, DomyosProtocol.MAX_RESISTANCE)
        console.setResistance(clamped)
        resistanceRequestedAtMs = System.currentTimeMillis()
        BridgeStatus.update { it.copy(requestedResistance = clamped) }
        log("Asked the console for resistance level $clamped (requested by $by)")
    }

    private fun startNewSession() {
        session = RowingSession()
        publish(session.latest)
        log("New session started")
    }

    /** Heart rate calibration: reads the strap and works out a power factor per resistance level. */
    private fun startCalibration() {
        val rider = RiderProfile.load(this)
        if (!rider.isComplete) {
            BridgeStatus.update { it.copy(calibrationProblem = "Enter your age and weight first.") }
            return
        }
        calibrator = LevelCalibrator(rider)
        BridgeStatus.update {
            it.copy(
                calibrating = true, calibrationProblem = null,
                calibration = CalibrationProgress.Waiting("Row steadily to start calibrating"),
            )
        }
        if (heartRateLink == null) {
            heartRateLink = HeartRateLink(
                this, handler,
                onStatus = { link, name, message ->
                    if (link != null) BridgeStatus.update { it.copy(strap = link, strapName = name ?: it.strapName) }
                    log(message)
                },
                onHeartRate = { bpm ->
                    strapHeartRateAtMs = System.currentTimeMillis()
                    BridgeStatus.update { it.copy(strapHeartRate = bpm) }
                },
                onDebug = ::log,
            ).also { it.start() }
        }
        log("Calibration started")
    }

    private fun stopCalibration() {
        calibrator = null
        heartRateLink?.stop()
        heartRateLink = null
        BridgeStatus.update {
            it.copy(
                calibrating = false, calibration = null, calibrationProblem = null,
                strap = StrapLink.OFF, strapName = null, strapHeartRate = null,
            )
        }
        log("Calibration stopped")
    }

    private fun calibrate(state: RowingState) {
        val calibrator = calibrator ?: return
        val progress = calibrator.feed(System.nanoTime() / 1e9, state.resistance, state.powerW, BridgeStatus.current.heartRate)
        BridgeStatus.update { it.copy(calibration = progress) }
        if (progress is CalibrationProgress.Done && progress != lastCalibrationResult) {
            lastCalibrationResult = progress
            PowerFactor.saveCalibrated(this, progress.level, progress.factor)
            log(describe(progress))
        }
    }

    private var lastCalibrationResult: CalibrationProgress.Done? = null

    private fun log(message: String) = Log.i(TAG, message)

    private fun refreshNotification() {
        val state = BridgeStatus.current
        val text = notificationTitle(state) + notificationText(state)
        if (text == lastNotificationText) return
        lastNotificationText = text
        notifications.notify(NOTIFICATION_ID, notification(state))
    }

    private fun notificationTitle(state: BridgeState): String {
        val rowing = state.rowing
        return when {
            state.isRowing && rowing != null -> "Rowing · ${rowing.powerW} W · ${formatPace(rowing.paceSPer500m)} /500m"
            state.rower == RowerLink.ASLEEP -> "Rower asleep · row to wake it"
            state.rower == RowerLink.CONNECTED -> "Rower connected · ready"
            else -> "Looking for the rower"
        }
    }

    private fun notificationText(state: BridgeState): String {
        val app = if (state.appsReceiving > 0) "Training app receiving" else "Pair “${state.phoneName}” in your training app"
        val rowing = state.rowing ?: return app
        val (distance, unit) = formatDistance(rowing.distanceM)
        return "${formatDuration(rowing.elapsedS)} · $distance $unit · $app"
    }

    private fun notification(state: BridgeState): Notification {
        notifications.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Rower bridge", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Shown while RowBridge passes the rower's data on"
                setShowBadge(false)
            },
        )
        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, BridgeService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle(notificationTitle(state))
            .setContentText(notificationText(state))
            .setSmallIcon(R.drawable.ic_notification)
            .setContentIntent(openApp)
            .addAction(Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_notification), "Stop", stop).build())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    companion object {
        const val ACTION_STOP = "dev.rowbridge.STOP"
        const val ACTION_START_WORKOUT = "dev.rowbridge.START_WORKOUT"
        const val ACTION_STOP_WORKOUT = "dev.rowbridge.STOP_WORKOUT"
        const val ACTION_NEW_SESSION = "dev.rowbridge.NEW_SESSION"
        const val ACTION_CALIBRATE_START = "dev.rowbridge.CALIBRATE_START"
        const val ACTION_CALIBRATE_STOP = "dev.rowbridge.CALIBRATE_STOP"
        const val ACTION_SET_RESISTANCE = "dev.rowbridge.SET_RESISTANCE"
        const val EXTRA_LEVEL = "level"

        fun start(context: Context) = context.startForegroundService(Intent(context, BridgeService::class.java))

        fun stop(context: Context) = context.stopService(Intent(context, BridgeService::class.java))

        /** Send one of the ACTION_ constants to the running bridge; ignored when it isn't running. */
        fun send(context: Context, action: String, level: Int? = null) {
            if (!BridgeStatus.current.running) return
            val intent = Intent(context, BridgeService::class.java).setAction(action)
            if (level != null) intent.putExtra(EXTRA_LEVEL, level)
            context.startService(intent)
        }

        private const val TAG = "RowBridge"
        private const val CHANNEL_ID = "bridge"
        private const val NOTIFICATION_ID = 1
        private const val TICK_MS = 1_000L
        private const val WORKOUT_START_RETRY_MS = 10_000L
        private const val HEART_RATE_FRESH_MS = 3_000L
        private const val RESISTANCE_TIMEOUT_MS = 5_000L
        private const val MAX_SESSION_MS = 4 * 60 * 60 * 1_000L // safety cap if Stop is never tapped
    }
}
