package dev.rowbridge

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.PowerManager
import android.util.Log

/**
 * Keeps the bridge running with the screen off: console frame -> rowing session -> FTMS Rower Data
 * -> every subscribed app. One session spans reconnects and pauses; while the rower is away, apps
 * keep getting the session totals with zero effort, so they stay paired.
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
    private var strapHeartRate = 0
    private var strapHeartRateAtMs = 0L
    private val wakeLock by lazy {
        getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "RowBridge:bridge")
    }

    override fun onCreate() {
        super.onCreate()
        startForeground(NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        wakeLock.acquire(MAX_SESSION_MS) // keeps the CPU on with the screen off; released on Stop
        BridgeStatus.running = true
        PowerFactor.load(this)
        thread.start()
        handler = Handler(thread.looper)
        console = ConsoleLink(this, handler, this)
        virtualRower = VirtualRower(this, handler, onStatus = ::showAppStatus, onControl = ::onAppControl)
        handler.post {
            virtualRower.start()
            console.start()
            handler.postDelayed(keepAppsFed, KEEP_APPS_FED_INTERVAL_MS)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START_WORKOUT -> handler.post { console.startWorkout(); log("Sent start workout to the console") }
            ACTION_STOP_WORKOUT -> handler.post { console.stopWorkout(); log("Sent stop workout to the console") }
            ACTION_NEW_SESSION -> handler.post { startNewSession() }
            ACTION_CALIBRATE_START -> handler.post { startCalibration() }
            ACTION_CALIBRATE_STOP -> handler.post { stopCalibration() }
            ACTION_CLEAR_CALIBRATION -> handler.post { PowerFactor.clearCalibration(this); log("Calibration cleared") }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        handler.post {
            handler.removeCallbacks(keepAppsFed)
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

    override fun onConsoleStatus(message: String) {
        BridgeStatus.rower = message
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
        publish(state)
        calibrate(state)
        if (state.elapsedS != lastLoggedSecond) {
            lastLoggedSecond = state.elapsedS
            val factor = PowerFactor.current(state.resistance)
            val sent = state.withPowerFactor(factor)
            log(
                "${describe(sent).replace('\n', ' ')} (console ${state.powerW} W ×%.2f, level ${state.resistance}, HR %s) -> ${virtualRower.subscriberCount} app(s)"
                    .format(factor, currentHeartRate(state) ?: "-"),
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
        val state = consoleState.withPowerFactor(PowerFactor.current(consoleState.resistance))
        virtualRower.publish(Ftms.encodeRowerData(state))
        BridgeStatus.rowing = describe(state)
    }

    /** Heart rate calibration: reads the strap and works out a power factor per resistance level. */
    private fun startCalibration() {
        val rider = RiderProfile.load(this)
        BridgeStatus.calibrating = true
        if (!rider.isComplete) {
            BridgeStatus.calibration = "Enter age and weight first, then tap Calibrate again."
            BridgeStatus.calibrating = false
            return
        }
        calibrator = LevelCalibrator(rider)
        BridgeStatus.calibration = "Row steadily to start calibrating"
        if (heartRateLink == null) {
            heartRateLink = HeartRateLink(
                this, handler,
                onStatus = { BridgeStatus.heartRate = it; log(it) },
                onHeartRate = { strapHeartRate = it; strapHeartRateAtMs = System.currentTimeMillis() },
                onDebug = ::log,
            ).also { it.start() }
        }
        log("Calibration started")
    }

    private fun stopCalibration() {
        calibrator = null
        heartRateLink?.stop()
        heartRateLink = null
        BridgeStatus.calibrating = false
        BridgeStatus.calibration = ""
        BridgeStatus.heartRate = ""
        log("Calibration stopped")
    }

    private fun calibrate(state: RowingState) {
        val calibrator = calibrator ?: return
        val progress = calibrator.feed(System.nanoTime() / 1e9, state.resistance, state.powerW, currentHeartRate(state))
        BridgeStatus.calibration = describe(progress)
        if (progress is CalibrationProgress.Done) {
            PowerFactor.saveCalibrated(this, progress.level, progress.factor)
            log(describe(progress))
        }
    }

    /** The strap's latest reading if it is fresh, otherwise whatever the console reports. */
    private fun currentHeartRate(state: RowingState): Int? =
        strapHeartRate.takeIf { System.currentTimeMillis() - strapHeartRateAtMs < HEART_RATE_FRESH_MS }
            ?: state.heartRateBpm

    /** While the rower is asleep or reconnecting, keep sending the totals with no effort. */
    private val keepAppsFed: Runnable = object : Runnable {
        override fun run() {
            if (System.currentTimeMillis() - lastFrameAtMs > KEEP_APPS_FED_INTERVAL_MS) publish(session.latest.paused())
            handler.postDelayed(this, KEEP_APPS_FED_INTERVAL_MS)
        }
    }

    /** MyWhoosh's FTMS commands. Only Reset changes anything: it starts a fresh session on the bridge. */
    private fun onAppControl(opCode: Int) {
        log("App sent FTMS command 0x%02x".format(opCode))
        if (opCode == Ftms.RESET) startNewSession()
    }

    private fun startNewSession() {
        session = RowingSession()
        publish(session.latest)
        log("New session started")
    }

    private fun showAppStatus(message: String) {
        BridgeStatus.app = message
        log(message)
    }

    private fun log(message: String) = Log.i(TAG, message)

    private fun notification(): Notification {
        val notifications = getSystemService(NotificationManager::class.java)
        notifications.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Rower bridge", NotificationManager.IMPORTANCE_LOW),
        )
        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("RowBridge is running")
            .setContentText("Passing the rower's data on to MyWhoosh")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentIntent(openApp)
            .setOngoing(true)
            .build()
    }

    companion object {
        const val ACTION_START_WORKOUT = "dev.rowbridge.START_WORKOUT"
        const val ACTION_STOP_WORKOUT = "dev.rowbridge.STOP_WORKOUT"
        const val ACTION_NEW_SESSION = "dev.rowbridge.NEW_SESSION"
        const val ACTION_CALIBRATE_START = "dev.rowbridge.CALIBRATE_START"
        const val ACTION_CALIBRATE_STOP = "dev.rowbridge.CALIBRATE_STOP"
        const val ACTION_CLEAR_CALIBRATION = "dev.rowbridge.CLEAR_CALIBRATION"

        /** Send one of the ACTION_ constants to the running bridge. */
        fun send(context: Context, action: String) =
            context.startService(Intent(context, BridgeService::class.java).setAction(action))

        private const val TAG = "RowBridge"
        private const val CHANNEL_ID = "bridge"
        private const val NOTIFICATION_ID = 1
        private const val KEEP_APPS_FED_INTERVAL_MS = 1_000L
        private const val WORKOUT_START_RETRY_MS = 10_000L
        private const val HEART_RATE_FRESH_MS = 3_000L
        private const val MAX_SESSION_MS = 4 * 60 * 60 * 1_000L // safety cap if Stop is never tapped
    }
}
