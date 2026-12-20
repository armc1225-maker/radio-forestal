package gt.forestal.radio

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat

class MainActivity : Activity(), RadioEngine.Listener {

    private lateinit var nickEdit: EditText
    private lateinit var channelEdit: EditText
    private lateinit var connectBtn: Button
    private lateinit var statusText: TextView
    private lateinit var peersText: TextView
    private lateinit var ptt: TextView

    private val prefs by lazy { getSharedPreferences("radio", Context.MODE_PRIVATE) }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0F2A1D"))
            setPadding(dp(20), dp(36), dp(20), dp(20))
        }

        root.addView(TextView(this).apply {
            text = "Radio Forestal"
            textSize = 26f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
        })
        root.addView(TextView(this).apply {
            text = "Funciona sin internet · Bluetooth y Wi-Fi Direct"
            textSize = 13f
            setTextColor(Color.parseColor("#A5D6A7"))
            setPadding(0, dp(2), 0, dp(14))
        })

        nickEdit = styledEdit("Tu nombre", prefs.getString("nick", "") ?: "")
        channelEdit = styledEdit("Canal (código del grupo)", prefs.getString("channel", "forestal") ?: "forestal")
        root.addView(nickEdit)
        root.addView(channelEdit)

        connectBtn = Button(this).apply {
            text = "Conectar"
            setOnClickListener { onConnectClicked() }
        }
        root.addView(connectBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(8) })

        statusText = TextView(this).apply {
            textSize = 15f
            setTextColor(Color.WHITE)
            setPadding(0, dp(14), 0, dp(4))
        }
        peersText = TextView(this).apply {
            textSize = 13f
            setTextColor(Color.parseColor("#C8E6C9"))
        }
        root.addView(statusText)
        root.addView(peersText)

        ptt = TextView(this).apply {
            gravity = Gravity.CENTER
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setOnTouchListener { v, ev ->
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        v.parent.requestDisallowInterceptTouchEvent(true)
                        RadioEngine.startTransmit()
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> RadioEngine.stopTransmit()
                }
                true
            }
        }
        val size = dp(230)
        root.addView(ptt, LinearLayout.LayoutParams(size, size).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = dp(28)
        })

        root.addView(TextView(this).apply {
            text = "Activa Bluetooth y Wi-Fi (no necesitan internet). " +
                "Todos deben usar el mismo canal."
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#81C784"))
            setPadding(0, dp(24), 0, 0)
        })

        setContentView(root)
    }

    private fun styledEdit(hintText: String, value: String) = EditText(this).apply {
        hint = hintText
        setText(value)
        setTextColor(Color.WHITE)
        setHintTextColor(Color.parseColor("#78909C"))
        setSingleLine(true)
        inputType = InputType.TYPE_CLASS_TEXT
        setBackgroundColor(Color.parseColor("#1B3D2B"))
        setPadding(dp(14), dp(12), dp(14), dp(12))
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(8) }
    }

    // ------------------------------------------------------------ permisos y conexion

    private fun requiredPermissions(): List<String> {
        val l = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 31) {
            l += Manifest.permission.BLUETOOTH_ADVERTISE
            l += Manifest.permission.BLUETOOTH_CONNECT
            l += Manifest.permission.BLUETOOTH_SCAN
        }
        if (Build.VERSION.SDK_INT <= 32) l += Manifest.permission.ACCESS_FINE_LOCATION
        if (Build.VERSION.SDK_INT >= 33) l += Manifest.permission.NEARBY_WIFI_DEVICES
        return l
    }

    private fun missingPermissions(): List<String> {
        val all = requiredPermissions().toMutableList()
        if (Build.VERSION.SDK_INT >= 33) all += Manifest.permission.POST_NOTIFICATIONS
        return all.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
    }

    private fun onConnectClicked() {
        if (RadioEngine.running) {
            startService(Intent(this, RadioService::class.java).setAction(RadioService.ACTION_STOP))
            return
        }
        val missing = missingPermissions()
        if (missing.isNotEmpty()) {
            requestPermissions(missing.toTypedArray(), 100)
            return
        }
        startRadio()
    }

    private fun startRadio() {
        val nick = nickEdit.text.toString().trim().ifEmpty { "Radio" }
        val channel = channelEdit.text.toString().trim().ifEmpty { "forestal" }
        prefs.edit().putString("nick", nick).putString("channel", channel).apply()
        val i = Intent(this, RadioService::class.java)
            .putExtra(RadioService.EXTRA_NICK, nick)
            .putExtra(RadioService.EXTRA_CHANNEL, channel)
        ContextCompat.startForegroundService(this, i)
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, perms, results)
        val stillMissing = requiredPermissions().filter {
            checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
        }
        if (stillMissing.isEmpty()) {
            startRadio()
        } else {
            Toast.makeText(
                this,
                "Faltan permisos (micrófono, Bluetooth, dispositivos cercanos). Concédelos en Ajustes.",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    // ------------------------------------------------------------ interfaz

    override fun onStart() {
        super.onStart()
        RadioEngine.listener = this
        onUpdate()
    }

    override fun onStop() {
        RadioEngine.listener = null
        super.onStop()
    }

    override fun onUpdate() {
        val run = RadioEngine.running
        connectBtn.text = if (run) "Desconectar" else "Conectar"
        nickEdit.isEnabled = !run
        channelEdit.isEnabled = !run
        statusText.text = RadioEngine.status

        val p = RadioEngine.peerNames()
        peersText.text = when {
            !run -> ""
            p.isEmpty() -> "Nadie conectado todavía"
            else -> "Conectados (${p.size}): " + p.joinToString(", ")
        }

        val talking = RadioEngine.talkingName
        val color: Int
        val label: String
        when {
            RadioEngine.transmitting -> {
                color = Color.parseColor("#C62828"); label = "TRANSMITIENDO…"
            }
            talking != null -> {
                color = Color.parseColor("#1565C0"); label = "$talking\nestá hablando…"
            }
            run -> {
                color = Color.parseColor("#2E7D32"); label = "MANTÉN\nPARA HABLAR"
            }
            else -> {
                color = Color.parseColor("#455A64"); label = "Conéctate\nprimero"
            }
        }
        ptt.text = label
        ptt.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color)
        }
        ptt.isEnabled = run
    }
}
