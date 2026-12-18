package dev.rowbridge

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Start/stop screen. The work happens in BridgeService, so the bridge keeps running in the background. */
class MainActivity : Activity() {
    private val requiredPermissions = arrayOf(
        Manifest.permission.BLUETOOTH_SCAN,
        Manifest.permission.BLUETOOTH_CONNECT,
        Manifest.permission.BLUETOOTH_ADVERTISE,
    )
    private val optionalPermissions = arrayOf(Manifest.permission.POST_NOTIFICATIONS)

    private val uiHandler = Handler(Looper.getMainLooper())
    private lateinit var statusView: TextView
    private lateinit var powerFactorLabel: TextView
    private lateinit var calibrateButton: Button

    private val refreshStatus = object : Runnable {
        override fun run() {
            statusView.text = BridgeStatus.summary()
            powerFactorLabel.text = PowerFactor.label()
            calibrateButton.text = if (BridgeStatus.calibrating) "Stop calibrating" else "Calibrate with heart rate"
            uiHandler.postDelayed(this, REFRESH_INTERVAL_MS)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        statusView = TextView(this).apply { textSize = 18f; setPadding(0, 48, 0, 0) }
        val content =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                // Android 15+ draws apps edge to edge: keep the content clear of the status bar.
                setOnApplyWindowInsetsListener { view, insets ->
                    val bars = insets.getInsets(WindowInsets.Type.systemBars())
                    view.setPadding(48, bars.top + 48, 48, bars.bottom + 48)
                    insets
                }
                addView(button("Start bridge") { startBridge() })
                addView(button("Stop bridge") { stopService(Intent(this@MainActivity, BridgeService::class.java)) })
                addView(button("New session (reset totals)") { sendToBridge(BridgeService.ACTION_NEW_SESSION) })
                addView(button("Console: start workout") { sendToBridge(BridgeService.ACTION_START_WORKOUT) })
                addView(button("Console: stop workout") { sendToBridge(BridgeService.ACTION_STOP_WORKOUT) })
                addView(powerFactorRow())
                addView(riderRow())
                calibrateButton = button("Calibrate with heart rate") { toggleCalibration() }
                addView(calibrateButton)
                addView(button("Clear calibration") { sendToBridge(BridgeService.ACTION_CLEAR_CALIBRATION) })
                addView(statusView)
            }
        setContentView(ScrollView(this).apply { addView(content) })
        startBridge() // opening the app is the start signal; Stop is there to end the session
    }

    override fun onResume() {
        super.onResume()
        uiHandler.post(refreshStatus)
    }

    override fun onPause() {
        uiHandler.removeCallbacks(refreshStatus)
        super.onPause()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (missingPermissions().isEmpty()) startBridge()
    }

    private fun startBridge() {
        if (missingPermissions().isNotEmpty()) {
            requestPermissions(requiredPermissions + optionalPermissions, PERMISSION_REQUEST)
            return
        }
        startForegroundService(Intent(this, BridgeService::class.java))
    }

    /** "−  Power factor ×1.50  +": changes apply to the running bridge straight away. */
    private fun powerFactorRow(): LinearLayout {
        PowerFactor.load(this)
        val label = TextView(this).apply {
            powerFactorLabel = this
            text = PowerFactor.label()
            textSize = 18f
            gravity = android.view.Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        fun stepButton(text: String, steps: Int) = Button(this).apply {
            this.text = text
            minHeight = 144
            setOnClickListener {
                PowerFactor.change(this@MainActivity, steps)
                label.text = PowerFactor.label()
            }
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(0, 24, 0, 0)
            addView(stepButton("−", -1))
            addView(label)
            addView(stepButton("+", 1))
        }
    }

    /** Age, weight and sex for the heart rate formula. Saved on the phone as they are typed. */
    private fun riderRow(): LinearLayout {
        var rider = RiderProfile.load(this)
        fun field(hint: String, value: String, type: Int, onChange: (String) -> Unit) = EditText(this).apply {
            this.hint = hint
            setText(value)
            inputType = type
            textSize = 18f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) = onChange(s.toString())
            })
        }
        val sex = Button(this).apply {
            text = if (rider.female) "Female" else "Male"
            minHeight = 144
            setOnClickListener {
                rider = rider.copy(female = !rider.female).also { it.save(this@MainActivity) }
                text = if (rider.female) "Female" else "Male"
            }
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 24, 0, 0)
            addView(field("Age", rider.ageYears.takeIf { it > 0 }?.toString() ?: "", InputType.TYPE_CLASS_NUMBER) {
                rider = rider.copy(ageYears = it.toIntOrNull() ?: 0).also { r -> r.save(this@MainActivity) }
            })
            addView(field("Weight kg", rider.weightKg.takeIf { it > 0 }?.let { "%.0f".format(it) } ?: "",
                InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL) {
                rider = rider.copy(weightKg = it.replace(',', '.').toDoubleOrNull() ?: 0.0).also { r -> r.save(this@MainActivity) }
            })
            addView(sex)
        }
    }

    private fun toggleCalibration() =
        sendToBridge(if (BridgeStatus.calibrating) BridgeService.ACTION_CALIBRATE_STOP else BridgeService.ACTION_CALIBRATE_START)

    /** Commands only go to a bridge that is already running, so a button never starts one by surprise. */
    private fun sendToBridge(action: String) {
        if (BridgeStatus.running) BridgeService.send(this, action)
    }

    private fun missingPermissions(): List<String> =
        requiredPermissions.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }

    private fun button(label: String, onClick: () -> Unit) =
        Button(this).apply {
            text = label
            minHeight = 144
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT,
            )
            setOnClickListener { onClick() }
        }

    private companion object {
        const val PERMISSION_REQUEST = 1
        const val REFRESH_INTERVAL_MS = 500L
    }
}
