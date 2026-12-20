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
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity(), RadioEngine.Listener {

    private lateinit var nickEdit: EditText
    private lateinit var channelEdit: EditText
    private lateinit var connectBtn: Button
    private lateinit var disconnectBtn: Button
    private lateinit var setupPanel: LinearLayout
    private lateinit var livePanel: LinearLayout
    private lateinit var statusText: TextView
    private lateinit var peersText: TextView
    private lateinit var chatList: ListView
    private lateinit var messageEdit: EditText
    private lateinit var ptt: TextView

    private var shown: List<ChatMsg> = emptyList()
    private val timeFmt = SimpleDateFormat("HH:mm", Locale.getDefault())
    private val handler = Handler(Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences("radio", Context.MODE_PRIVATE) }

    private val quickMessages = listOf(
        "✅ Todo bien",
        "🚶 En camino",
        "📍 Llegué al punto",
        "⏳ Espera",
        "⚠️ Peligro",
        "🆘 Necesito apoyo"
    )

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
    }

    // ------------------------------------------------------------ construccion de la pantalla

    private fun roundBg(color: Int, radiusDp: Int) = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = dp(radiusDp).toFloat()
        setColor(color)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0F2A1D"))
            setPadding(dp(16), dp(28), dp(16), dp(12))
        }

        // encabezado
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(TextView(this).apply {
            text = "Radio Forestal"
            textSize = 22f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        disconnectBtn = Button(this).apply {
            text = "Desconectar"
            textSize = 12f
            setOnClickListener { onConnectClicked() }
        }
        header.addView(disconnectBtn)
        root.addView(header)

        // panel de inicio
        setupPanel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        setupPanel.addView(TextView(this).apply {
            text = "Funciona sin internet · Bluetooth y Wi-Fi Direct"
            textSize = 13f
            setTextColor(Color.parseColor("#A5D6A7"))
            setPadding(0, dp(2), 0, dp(10))
        })
        nickEdit = styledEdit("Tu nombre", prefs.getString("nick", "") ?: "")
        channelEdit = styledEdit("Canal (código del grupo)", prefs.getString("channel", "forestal") ?: "forestal")
        setupPanel.addView(nickEdit)
        setupPanel.addView(channelEdit)
        connectBtn = Button(this).apply {
            text = "Conectar"
            setOnClickListener { onConnectClicked() }
        }
        setupPanel.addView(connectBtn, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(8) })
        setupPanel.addView(TextView(this).apply {
            text = "Activa Bluetooth, Wi-Fi y la ubicación del teléfono (no necesitan internet). " +
                "Todos deben usar el mismo canal."
            textSize = 12f
            setTextColor(Color.parseColor("#81C784"))
            setPadding(0, dp(16), 0, 0)
        })
        root.addView(setupPanel)

        statusText = TextView(this).apply {
            textSize = 14f
            setTextColor(Color.WHITE)
            setPadding(0, dp(8), 0, dp(2))
        }
        peersText = TextView(this).apply {
            textSize = 12f
            setTextColor(Color.parseColor("#C8E6C9"))
        }
        root.addView(statusText)
        root.addView(peersText)

        // panel en vivo
        livePanel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        chatList = ListView(this).apply {
            divider = null
            dividerHeight = dp(6)
            adapter = chatAdapter
            setOnItemClickListener { _, _, pos, _ ->
                val m = shown.getOrNull(pos)
                if (m != null && m.kind == "L") openMap(m)
            }
        }
        livePanel.addView(chatList, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ).apply { topMargin = dp(6) })

        // mensajes rapidos
        val chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (q in quickMessages) {
            chips.addView(TextView(this).apply {
                text = q
                textSize = 13f
                setTextColor(Color.WHITE)
                background = roundBg(Color.parseColor("#2E5E43"), 16)
                setPadding(dp(12), dp(8), dp(12), dp(8))
                setOnClickListener { RadioEngine.sendMessage("Q", q) }
            }, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { rightMargin = dp(6) })
        }
        livePanel.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(chips)
        }, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(6) })

        // escribir mensaje
        val composer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        messageEdit = EditText(this).apply {
            hint = "Escribe un mensaje"
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#78909C"))
            setSingleLine(true)
            imeOptions = EditorInfo.IME_ACTION_SEND
            setBackgroundColor(Color.parseColor("#1B3D2B"))
            setPadding(dp(12), dp(10), dp(12), dp(10))
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEND) {
                    sendTyped()
                    true
                } else {
                    false
                }
            }
        }
        composer.addView(messageEdit, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        composer.addView(Button(this).apply {
            text = "Enviar"
            textSize = 12f
            setOnClickListener { sendTyped() }
        })
        composer.addView(Button(this).apply {
            text = "📍"
            setOnClickListener { shareLocation() }
        })
        livePanel.addView(composer, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(6) })

        // boton de hablar
        ptt = TextView(this).apply {
            gravity = Gravity.CENTER
            textSize = 17f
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
        livePanel.addView(ptt, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(96)
        ).apply { topMargin = dp(8) })

        root.addView(livePanel, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ))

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
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(8) }
    }

    // ------------------------------------------------------------ lista de mensajes

    private fun describe(m: ChatMsg): String {
        val head = (if (m.mine) "Tú" else m.sender) + " · " + timeFmt.format(Date(m.time))
        val text = if (m.kind == "L") {
            val p = m.body.split(",")
            if (p.size >= 2) {
                "📍 Ubicación: ${p[0]}, ${p[1]}" +
                    (if (p.size >= 3) " (±${p[2]} m)" else "") + "\nToca para abrir en el mapa"
            } else {
                "📍 Ubicación"
            }
        } else {
            m.body
        }
        return head + "\n" + text
    }

    private fun isUrgent(m: ChatMsg) =
        m.kind == "Q" && (m.body.startsWith("🆘") || m.body.startsWith("⚠"))

    private val chatAdapter = object : BaseAdapter() {
        override fun getCount() = shown.size
        override fun getItem(position: Int) = shown[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val m = shown[position]
            val tv = (convertView as? TextView) ?: TextView(this@MainActivity).apply {
                textSize = 14f
                setTextColor(Color.WHITE)
                setPadding(dp(12), dp(8), dp(12), dp(8))
            }
            tv.text = describe(m)
            val color = when {
                isUrgent(m) -> "#B71C1C"
                m.mine -> "#2E7D32"
                else -> "#27463A"
            }
            tv.background = roundBg(Color.parseColor(color), 12)
            return tv
        }
    }

    private fun openMap(m: ChatMsg) {
        val p = m.body.split(",")
        if (p.size < 2) return
        val label = Uri.encode(m.sender)
        val uri = Uri.parse("geo:${p[0]},${p[1]}?q=${p[0]},${p[1]}($label)")
        try {
            startActivity(Intent(Intent.ACTION_VIEW, uri))
        } catch (e: Exception) {
            Toast.makeText(this, "No hay una app de mapas para abrirla. Coordenadas: ${p[0]}, ${p[1]}", Toast.LENGTH_LONG).show()
        }
    }

    private fun sendTyped() {
        val text = messageEdit.text.toString()
        if (RadioEngine.sendMessage("T", text)) messageEdit.setText("")
    }

    // ------------------------------------------------------------ ubicacion

    @SuppressLint("MissingPermission")
    private fun shareLocation() {
        if (!RadioEngine.running) return
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION), REQ_LOCATION)
            return
        }
        val lm = getSystemService(Context.LOCATION_SERVICE) as LocationManager

        var last: Location? = null
        for (p in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
            try {
                val l = lm.getLastKnownLocation(p)
                val cur = last
                if (l != null && (cur == null || l.time > cur.time)) last = l
            } catch (e: Exception) {
            }
        }
        val lastKnown = last
        if (lastKnown != null && System.currentTimeMillis() - lastKnown.time < 120_000) {
            sendLocation(lastKnown)
            return
        }
        if (!lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
            if (lastKnown != null) {
                sendLocation(lastKnown)
            } else {
                Toast.makeText(this, "Activa la ubicación (GPS) del teléfono", Toast.LENGTH_LONG).show()
            }
            return
        }

        Toast.makeText(this, "Buscando GPS…", Toast.LENGTH_SHORT).show()
        var done = false
        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                if (done) return
                done = true
                lm.removeUpdates(this)
                sendLocation(location)
            }

            @Deprecated("Deprecated in Java")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
            override fun onProviderEnabled(provider: String) {}
            override fun onProviderDisabled(provider: String) {}
        }
        lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 0L, 0f, listener)
        handler.postDelayed({
            if (!done) {
                done = true
                lm.removeUpdates(listener)
                if (lastKnown != null) {
                    sendLocation(lastKnown)
                } else {
                    Toast.makeText(this, "No se pudo obtener el GPS. Intenta al aire libre.", Toast.LENGTH_LONG).show()
                }
            }
        }, 25_000)
    }

    private fun sendLocation(l: Location) {
        val body = String.format(Locale.US, "%.6f,%.6f,%d", l.latitude, l.longitude, l.accuracy.toInt())
        RadioEngine.sendMessage("L", body)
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
            requestPermissions(missing.toTypedArray(), REQ_RADIO)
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
        if (code == REQ_LOCATION) {
            if (results.isNotEmpty() && results[0] == PackageManager.PERMISSION_GRANTED) {
                shareLocation()
            } else {
                Toast.makeText(this, "Sin permiso de ubicación no se puede compartir el GPS", Toast.LENGTH_LONG).show()
            }
            return
        }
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
        setupPanel.visibility = if (run) View.GONE else View.VISIBLE
        livePanel.visibility = if (run) View.VISIBLE else View.GONE
        disconnectBtn.visibility = if (run) View.VISIBLE else View.GONE
        statusText.text = RadioEngine.status

        val p = RadioEngine.peerNames()
        peersText.text = when {
            !run -> ""
            p.isEmpty() -> "Nadie conectado todavía"
            else -> "Conectados (${p.size}): " + p.joinToString(", ")
        }

        // mensajes
        val list = RadioEngine.messagesSnapshot()
        if (list.size != shown.size || (list.isNotEmpty() && shown.isNotEmpty() && list.last().id != shown.last().id)) {
            shown = list
            chatAdapter.notifyDataSetChanged()
            if (shown.isNotEmpty()) chatList.setSelection(shown.size - 1)
        }

        // boton de hablar
        val talking = RadioEngine.talkingName
        val color: Int
        val label: String
        when {
            RadioEngine.transmitting -> {
                color = Color.parseColor("#C62828"); label = "TRANSMITIENDO…"
            }
            talking != null -> {
                color = Color.parseColor("#1565C0"); label = "$talking está hablando…"
            }
            else -> {
                color = Color.parseColor("#2E7D32"); label = "MANTÉN PARA HABLAR"
            }
        }
        ptt.text = label
        ptt.background = roundBg(color, 24)
        ptt.isEnabled = run
    }

    companion object {
        private const val REQ_RADIO = 100
        private const val REQ_LOCATION = 200
    }
}
