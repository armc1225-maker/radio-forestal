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
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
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
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

class MainActivity : Activity(), RadioEngine.Listener {

    private lateinit var nickEdit: EditText
    private lateinit var channelEdit: EditText
    private lateinit var secretEdit: EditText
    private lateinit var connectBtn: Button
    private lateinit var disconnectBtn: Button
    private lateinit var setupPanel: LinearLayout
    private lateinit var livePanel: LinearLayout
    private lateinit var statusText: TextView
    private lateinit var peersText: TextView
    private lateinit var tabChat: TextView
    private lateinit var tabRadar: TextView
    private lateinit var chatArea: LinearLayout
    private lateinit var radarArea: LinearLayout
    private lateinit var chatList: ListView
    private lateinit var messageEdit: EditText
    private lateinit var radarView: RadarView
    private lateinit var radarList: TextView
    private lateinit var ptt: TextView

    private var shown: List<ChatMsg> = emptyList()
    private var radarTab = false

    // brújula
    private var heading = 0f
    private var hasHeading = false
    private var headingUp = true
    private var radarDots: List<RadarView.Dot> = emptyList()
    private var sensorManager: SensorManager? = null

    private val timeFmt = SimpleDateFormat("HH:mm", Locale.getDefault())
    private val dateTimeFmt = SimpleDateFormat("dd/MM HH:mm", Locale.getDefault())

    private fun whenText(t: Long): String {
        val a = java.util.Calendar.getInstance()
        val b = java.util.Calendar.getInstance().apply { timeInMillis = t }
        val sameDay = a.get(java.util.Calendar.YEAR) == b.get(java.util.Calendar.YEAR) &&
            a.get(java.util.Calendar.DAY_OF_YEAR) == b.get(java.util.Calendar.DAY_OF_YEAR)
        return if (sameDay) timeFmt.format(Date(t)) else dateTimeFmt.format(Date(t))
    }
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

    private fun lp(w: Int, h: Int, weight: Float = 0f) = LinearLayout.LayoutParams(w, h, weight)

    @SuppressLint("ClickableViewAccessibility")
    private fun buildUi() {
        val match = ViewGroup.LayoutParams.MATCH_PARENT
        val wrap = ViewGroup.LayoutParams.WRAP_CONTENT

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
        }, lp(0, wrap, 1f))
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
        secretEdit = styledEdit("Clave secreta (opcional, cifra todo)", prefs.getString("secret", "") ?: "")
        setupPanel.addView(nickEdit)
        setupPanel.addView(channelEdit)
        setupPanel.addView(secretEdit)
        connectBtn = Button(this).apply {
            text = "Conectar"
            setOnClickListener { onConnectClicked() }
        }
        setupPanel.addView(connectBtn, lp(match, wrap).apply { topMargin = dp(8) })
        setupPanel.addView(TextView(this).apply {
            text = "Activa Bluetooth, Wi-Fi y la ubicación del teléfono (no necesitan internet). " +
                "Todos deben usar el mismo canal. Tu posición se comparte con el grupo para el radar."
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

        // pestañas
        val tabs = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        tabChat = TextView(this).apply {
            text = "Chat"
            gravity = Gravity.CENTER
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setPadding(0, dp(8), 0, dp(8))
            setOnClickListener { showTab(false) }
        }
        tabRadar = TextView(this).apply {
            text = "Radar"
            gravity = Gravity.CENTER
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setPadding(0, dp(8), 0, dp(8))
            setOnClickListener { showTab(true) }
        }
        tabs.addView(tabChat, lp(0, wrap, 1f).apply { rightMargin = dp(4) })
        tabs.addView(tabRadar, lp(0, wrap, 1f).apply { leftMargin = dp(4) })
        livePanel.addView(tabs, lp(match, wrap).apply { topMargin = dp(8) })

        // ---- area de chat
        chatArea = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        chatList = ListView(this).apply {
            divider = null
            dividerHeight = dp(6)
            adapter = chatAdapter
            setOnItemClickListener { _, _, pos, _ ->
                val m = shown.getOrNull(pos)
                if (m != null && m.kind == "L") openMap(m)
            }
        }
        chatArea.addView(chatList, lp(match, 0, 1f).apply { topMargin = dp(6) })

        val chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (q in quickMessages) {
            chips.addView(TextView(this).apply {
                text = q
                textSize = 13f
                setTextColor(Color.WHITE)
                background = roundBg(Color.parseColor("#2E5E43"), 16)
                setPadding(dp(12), dp(8), dp(12), dp(8))
                setOnClickListener { RadioEngine.sendMessage("Q", q) }
            }, lp(wrap, wrap).apply { rightMargin = dp(6) })
        }
        chatArea.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(chips)
        }, lp(match, wrap).apply { topMargin = dp(6) })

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
        composer.addView(messageEdit, lp(0, wrap, 1f))
        composer.addView(Button(this).apply {
            text = "Enviar"
            textSize = 12f
            setOnClickListener { sendTyped() }
        })
        composer.addView(Button(this).apply {
            text = "📍"
            setOnClickListener { shareLocation() }
        })
        chatArea.addView(composer, lp(match, wrap).apply { topMargin = dp(6) })
        livePanel.addView(chatArea, lp(match, 0, 1f))

        // ---- area de radar
        radarArea = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        radarView = RadarView(this).apply {
            setOnClickListener {
                headingUp = !headingUp
                Toast.makeText(
                    this@MainActivity,
                    if (headingUp) "Radar: arriba es hacia donde miras" else "Radar: el norte arriba",
                    Toast.LENGTH_SHORT
                ).show()
                pushRadar()
            }
        }
        radarArea.addView(radarView, lp(match, 0, 1f).apply { topMargin = dp(6) })
        radarList = TextView(this).apply {
            textSize = 13f
            setTextColor(Color.parseColor("#C8E6C9"))
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        radarArea.addView(ScrollView(this).apply { addView(radarList) }, lp(match, dp(92)))
        radarArea.addView(TextView(this).apply {
            text = "Toca el radar para cambiar entre norte arriba y hacia donde miras."
            textSize = 11f
            setTextColor(Color.parseColor("#81C784"))
            gravity = Gravity.CENTER
        })
        livePanel.addView(radarArea, lp(match, 0, 1f))

        // ---- boton de hablar (siempre visible)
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
        livePanel.addView(ptt, lp(match, dp(88)).apply { topMargin = dp(8) })

        root.addView(livePanel, lp(match, 0, 1f))
        setContentView(root)
        showTab(false)
    }

    private fun showTab(radar: Boolean) {
        radarTab = radar
        chatArea.visibility = if (radar) View.GONE else View.VISIBLE
        radarArea.visibility = if (radar) View.VISIBLE else View.GONE
        tabChat.background = roundBg(Color.parseColor(if (radar) "#1B3D2B" else "#2E7D32"), 10)
        tabRadar.background = roundBg(Color.parseColor(if (radar) "#2E7D32" else "#1B3D2B"), 10)
        if (radar) pushRadar()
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
        layoutParams = lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = dp(8) }
    }

    // ------------------------------------------------------------ lista de mensajes

    private fun describe(m: ChatMsg): String {
        val head = (if (m.mine) "Tú" else m.sender) + " · " + whenText(m.time)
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

    // ------------------------------------------------------------ radar y brújula

    private fun cardinal(b: Float): String {
        val names = arrayOf("N", "NE", "E", "SE", "S", "SO", "O", "NO")
        return names[((b + 22.5f) / 45f).toInt() % 8]
    }

    private fun fmtDist(m: Float): String =
        if (m < 1000f) "${m.toInt()} m" else String.format(Locale.US, "%.1f km", m / 1000f)

    private fun pushRadar() {
        radarView.update(radarDots, if (hasHeading) heading else null, headingUp && hasHeading, RadioEngine.myLocation != null)
    }

    private fun refreshRadarData() {
        val entries = RadioEngine.radarEntries()
        radarDots = entries.map { RadarView.Dot(it.nick, it.distance, it.bearing, it.ageSec > 60) }
        radarList.text = when {
            !RadioEngine.running -> ""
            RadioEngine.myLocation == null -> "Esperando tu GPS. Sal a cielo abierto y activa la ubicación del teléfono."
            entries.isEmpty() -> "Nadie ha compartido su ubicación todavía. Se comparte sola cada pocos segundos."
            else -> entries.joinToString("\n") {
                "• ${it.nick}: ${fmtDist(it.distance)} al ${cardinal(it.bearing)}" +
                    (if (it.ageSec > 60) " (sin señal hace ${it.ageSec / 60} min)" else " · hace ${it.ageSec} s") +
                    (if (it.accuracy > 0) " · GPS ±${it.accuracy} m" else "")
            }
        }
        pushRadar()
    }

    private val sensorListener = object : SensorEventListener {
        override fun onSensorChanged(e: SensorEvent) {
            try {
                val values = if (e.values.size > 4) e.values.copyOf(4) else e.values
                val r = FloatArray(9)
                SensorManager.getRotationMatrixFromVector(r, values)
                val o = FloatArray(3)
                SensorManager.getOrientation(r, o)
                var az = o[0]
                if (abs(o[1]) > 0.8f) {
                    // telefono casi vertical: usar hacia donde apunta la cámara trasera
                    val r2 = FloatArray(9)
                    SensorManager.remapCoordinateSystem(r, SensorManager.AXIS_X, SensorManager.AXIS_Z, r2)
                    SensorManager.getOrientation(r2, o)
                    az = o[0]
                }
                var deg = Math.toDegrees(az.toDouble()).toFloat()
                val my = RadioEngine.myLocation
                if (my != null) {
                    // de norte magnético a norte verdadero
                    deg += GeomagneticField(
                        my.latitude.toFloat(), my.longitude.toFloat(), my.altitude.toFloat(), System.currentTimeMillis()
                    ).declination
                }
                deg = (deg + 360f) % 360f
                if (!hasHeading) {
                    heading = deg
                    hasHeading = true
                } else {
                    var diff = deg - heading
                    if (diff > 180f) diff -= 360f
                    if (diff < -180f) diff += 360f
                    heading = (heading + 0.25f * diff + 360f) % 360f
                }
                if (radarTab) pushRadar()
            } catch (ex: Exception) {
                // sin brújula utilizable
            }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }

    // ------------------------------------------------------------ compartir ubicacion en el chat

    @SuppressLint("MissingPermission")
    private fun shareLocation() {
        if (!RadioEngine.running) return
        if (!hasLocation()) {
            requestPermissions(
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                REQ_LOCATION
            )
            return
        }
        val mine = RadioEngine.myLocation
        if (mine != null && System.currentTimeMillis() - mine.time < 120_000) {
            sendLocation(mine)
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

    private fun granted(p: String) = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    private fun hasLocation() =
        granted(Manifest.permission.ACCESS_FINE_LOCATION) || granted(Manifest.permission.ACCESS_COARSE_LOCATION)

    /** Permisos sin los cuales la radio no puede arrancar. */
    private fun blockers(): List<String> {
        val l = mutableListOf<String>()
        if (!granted(Manifest.permission.RECORD_AUDIO)) l += Manifest.permission.RECORD_AUDIO
        if (Build.VERSION.SDK_INT >= 31) {
            for (p in listOf(
                Manifest.permission.BLUETOOTH_ADVERTISE,
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.BLUETOOTH_SCAN
            )) if (!granted(p)) l += p
        }
        if (Build.VERSION.SDK_INT >= 33 && !granted(Manifest.permission.NEARBY_WIFI_DEVICES)) {
            l += Manifest.permission.NEARBY_WIFI_DEVICES
        }
        if (!hasLocation()) l += Manifest.permission.ACCESS_FINE_LOCATION
        return l
    }

    private fun toRequest(): List<String> {
        val l = blockers().toMutableList()
        if (!hasLocation()) l += Manifest.permission.ACCESS_COARSE_LOCATION
        if (Build.VERSION.SDK_INT >= 33 && !granted(Manifest.permission.POST_NOTIFICATIONS)) {
            l += Manifest.permission.POST_NOTIFICATIONS
        }
        return l
    }

    private fun onConnectClicked() {
        if (RadioEngine.running) {
            startService(Intent(this, RadioService::class.java).setAction(RadioService.ACTION_STOP))
            return
        }
        if (blockers().isNotEmpty()) {
            requestPermissions(toRequest().toTypedArray(), REQ_RADIO)
            return
        }
        startRadio()
    }

    private fun startRadio() {
        val nick = nickEdit.text.toString().trim().ifEmpty { "Radio" }
        val channel = channelEdit.text.toString().trim().ifEmpty { "forestal" }
        val secret = secretEdit.text.toString().trim()
        prefs.edit().putString("nick", nick).putString("channel", channel).putString("secret", secret).apply()
        val i = Intent(this, RadioService::class.java)
            .putExtra(RadioService.EXTRA_NICK, nick)
            .putExtra(RadioService.EXTRA_CHANNEL, channel)
            .putExtra(RadioService.EXTRA_SECRET, secret)
        ContextCompat.startForegroundService(this, i)
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, perms, results)
        if (code == REQ_LOCATION) {
            if (hasLocation()) {
                shareLocation()
            } else {
                Toast.makeText(this, "Sin permiso de ubicación no se puede compartir el GPS", Toast.LENGTH_LONG).show()
            }
            return
        }
        if (blockers().isEmpty()) {
            startRadio()
        } else {
            Toast.makeText(
                this,
                "Faltan permisos (micrófono, Bluetooth, ubicación, dispositivos cercanos). Concédelos en Ajustes.",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    // ------------------------------------------------------------ ciclo de vida e interfaz

    private val tick = object : Runnable {
        override fun run() {
            onUpdate()
            handler.postDelayed(this, 2000)
        }
    }

    override fun onStart() {
        super.onStart()
        RadioEngine.listener = this
        onUpdate()
        handler.postDelayed(tick, 2000)
        val sm = getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        sensorManager = sm
        val rot = sm?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        if (sm != null && rot != null) {
            sm.registerListener(sensorListener, rot, SensorManager.SENSOR_DELAY_UI)
        }
    }

    override fun onStop() {
        handler.removeCallbacks(tick)
        sensorManager?.unregisterListener(sensorListener)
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

        // radar
        refreshRadarData()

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
