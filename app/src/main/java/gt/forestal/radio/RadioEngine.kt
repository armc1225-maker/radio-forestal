package gt.forestal.radio

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.ToneGenerator
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.Vibrator
import com.google.android.gms.nearby.Nearby
import com.google.android.gms.nearby.connection.AdvertisingOptions
import com.google.android.gms.nearby.connection.ConnectionInfo
import com.google.android.gms.nearby.connection.ConnectionLifecycleCallback
import com.google.android.gms.nearby.connection.ConnectionResolution
import com.google.android.gms.nearby.connection.ConnectionsClient
import com.google.android.gms.nearby.connection.DiscoveredEndpointInfo
import com.google.android.gms.nearby.connection.DiscoveryOptions
import com.google.android.gms.nearby.connection.EndpointDiscoveryCallback
import com.google.android.gms.nearby.connection.Payload
import com.google.android.gms.nearby.connection.PayloadCallback
import com.google.android.gms.nearby.connection.PayloadTransferUpdate
import com.google.android.gms.nearby.connection.Strategy
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.random.Random

/**
 * Motor de la radio. Todo funciona sin internet:
 * Nearby Connections usa Bluetooth y Wi-Fi Direct entre los telefonos cercanos.
 * Cada telefono anuncia y busca a la vez en el mismo canal (codigo), se conectan
 * entre ellos en malla (P2P_CLUSTER) y la voz viaja en paquetes de 40 ms (mu-law 8 bits).
 */
object RadioEngine {

    interface Listener {
        fun onUpdate()
    }

    private const val SAMPLE_RATE = 16000
    private const val FRAME_SAMPLES = 640 // 40 ms a 16 kHz
    private const val TYPE_AUDIO: Byte = 1
    private const val TYPE_MSG: Byte = 2
    private const val SEP = '\u001F'
    private const val MSG_TTL = 5 // saltos maximos de reenvio en cadena
    private const val TYPE_POS: Byte = 3
    private const val POS_TTL = 3

    @Volatile var listener: Listener? = null

    @Volatile var running = false
        private set
    @Volatile var transmitting = false
        private set
    @Volatile var status = "Desconectado"
        private set
    @Volatile var talkingName: String? = null
        private set

    private val main = Handler(Looper.getMainLooper())

    private lateinit var client: ConnectionsClient
    private var serviceId = ""
    private var channel = ""
    private var myName = ""

    // endpointId -> nombre completo anunciado ("nick#1234")
    private val known = ConcurrentHashMap<String, String>()
    private val handshake = ConcurrentHashMap<String, String>()
    // endpointId -> nick visible, solo los ya conectados
    private val peers = ConcurrentHashMap<String, String>()

    private val playQueue = ArrayBlockingQueue<ShortArray>(100)
    private var playThread: Thread? = null
    private var tone: ToneGenerator? = null

    // ---- mensajes (texto, rapidos, ubicacion) con reenvio en cadena
    private var appCtx: Context? = null
    private var myNick = "Radio"
    private val messages = ArrayList<ChatMsg>()
    private val seen = object : LinkedHashMap<String, Boolean>(128, 0.75f, false) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?): Boolean =
            size > 500
    }

    private val clearTalking = Runnable {
        talkingName = null
        notifyUi()
    }

    fun peerNames(): List<String> = peers.values.toList().sorted()

    // ---------------------------------------------------------------- posiciones (radar)
    // Nearby no da distancia ni direccion: cada telefono comparte su GPS y el radar la calcula.

    private class Pos(
        val nick: String,
        val lat: Double,
        val lon: Double,
        val acc: Int,
        val senderTs: Long,
        val rxTime: Long
    )

    @Volatile var myLocation: Location? = null
        private set

    private val positions = ConcurrentHashMap<String, Pos>()
    private val seenPos = object : LinkedHashMap<String, Boolean>(128, 0.75f, false) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?): Boolean =
            size > 300
    }
    private var locationManager: LocationManager? = null
    private var lastGpsTime = 0L
    private var lastBeaconTime = 0L

    private val locationListener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            val now = System.currentTimeMillis()
            if (location.provider == LocationManager.GPS_PROVIDER) {
                lastGpsTime = now
            } else if (now - lastGpsTime < 20_000) {
                return // hay GPS reciente, ignorar la ubicación por red
            }
            myLocation = location
            maybeSendBeacon(false)
            notifyUi()
        }

        @Deprecated("Deprecated in Java")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}
    }

    @SuppressLint("MissingPermission")
    private fun startLocation(ctx: Context) {
        val ok = ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ctx.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!ok) return
        val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        locationManager = lm
        try {
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 3000L, 0f, locationListener, Looper.getMainLooper())
        } catch (e: Exception) {
        }
        try {
            lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 5000L, 0f, locationListener, Looper.getMainLooper())
        } catch (e: Exception) {
        }
        try {
            val last = lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)
            if (last != null && System.currentTimeMillis() - last.time < 60_000) myLocation = last
        } catch (e: Exception) {
        }
    }

    private fun stopLocation() {
        try {
            locationManager?.removeUpdates(locationListener)
        } catch (e: Exception) {
        }
        locationManager = null
    }

    private fun markSeenPos(id: String): Boolean = synchronized(seenPos) {
        if (seenPos.containsKey(id)) {
            false
        } else {
            seenPos[id] = true
            true
        }
    }

    private fun encodePosition(id: String, key: String, lat: Double, lon: Double, acc: Int, ts: Long, ttl: Int): ByteArray {
        val text = listOf(id, key, lat.toString(), lon.toString(), acc.toString(), ts.toString(), ttl.toString())
            .joinToString(SEP.toString())
        val raw = text.toByteArray(Charsets.UTF_8)
        val out = ByteArray(raw.size + 1)
        out[0] = TYPE_POS
        System.arraycopy(raw, 0, out, 1, raw.size)
        return out
    }

    private fun maybeSendBeacon(force: Boolean) {
        val loc = myLocation ?: return
        if (!running || peers.isEmpty()) return
        val now = System.currentTimeMillis()
        if (!force && now - lastBeaconTime < 5000) return
        lastBeaconTime = now
        val id = java.lang.Long.toHexString(Random.nextLong())
        markSeenPos(id)
        client.sendPayload(
            peers.keys.toList(),
            Payload.fromBytes(encodePosition(id, myName, loc.latitude, loc.longitude, loc.accuracy.toInt(), now, POS_TTL))
        )
    }

    private fun handlePosition(fromId: String, b: ByteArray) {
        val p = String(b, 1, b.size - 1, Charsets.UTF_8).split(SEP, limit = 7)
        if (p.size < 7) return
        val id = p[0]
        val key = p[1]
        val lat = p[2].toDoubleOrNull() ?: return
        val lon = p[3].toDoubleOrNull() ?: return
        val acc = p[4].toIntOrNull() ?: 0
        val ts = p[5].toLongOrNull() ?: 0L
        val ttl = p[6].toIntOrNull() ?: 0
        if (key == myName) return
        if (!markSeenPos(id)) return

        val old = positions[key]
        if (old == null || ts >= old.senderTs) {
            positions[key] = Pos(nickOf(key), lat, lon, acc, ts, System.currentTimeMillis())
            notifyUi()
        }
        if (ttl > 0) {
            val others = peers.keys.filter { it != fromId }
            if (others.isNotEmpty()) {
                client.sendPayload(others, Payload.fromBytes(encodePosition(id, key, lat, lon, acc, ts, ttl - 1)))
            }
        }
    }

    /** Compañeros con ubicación, ordenados del más cercano al más lejano. */
    fun radarEntries(): List<RadarEntry> {
        val me = myLocation ?: return emptyList()
        val now = System.currentTimeMillis()
        val out = ArrayList<RadarEntry>()
        val res = FloatArray(2)
        for ((key, p) in positions) {
            val age = (now - p.rxTime) / 1000
            if (age > 300) continue
            Location.distanceBetween(me.latitude, me.longitude, p.lat, p.lon, res)
            var bearing = res[1]
            if (bearing < 0f) bearing += 360f
            out.add(RadarEntry(key, p.nick, res[0], bearing, age, p.acc))
        }
        out.sortBy { it.distance }
        return out
    }

    // ---------------------------------------------------------------- mensajes

    fun messagesSnapshot(): List<ChatMsg> = synchronized(messages) { messages.toList() }

    private fun markSeen(id: String): Boolean = synchronized(seen) {
        if (seen.containsKey(id)) {
            false
        } else {
            seen[id] = true
            true
        }
    }

    private fun addMessage(m: ChatMsg) {
        synchronized(messages) {
            messages.add(m)
            if (messages.size > 200) messages.removeAt(0)
        }
        notifyUi()
    }

    private fun encodeMessage(id: String, sender: String, kind: String, ttl: Int, body: String): ByteArray {
        val text = listOf(id, sender, kind, ttl.toString(), body).joinToString(SEP.toString())
        val raw = text.toByteArray(Charsets.UTF_8)
        val out = ByteArray(raw.size + 1)
        out[0] = TYPE_MSG
        System.arraycopy(raw, 0, out, 1, raw.size)
        return out
    }

    /** kind: "T" texto, "Q" mensaje rapido, "L" ubicacion (body = "lat,lon,precision"). */
    fun sendMessage(kind: String, body: String): Boolean {
        if (!running) return false
        val clean = body.replace(SEP, ' ').trim()
        if (clean.isEmpty()) return false
        if (peers.isEmpty()) {
            setStatus("Nadie conectado todavía. El mensaje no se envió.")
            return false
        }
        val id = java.lang.Long.toHexString(Random.nextLong())
        markSeen(id)
        addMessage(ChatMsg(id, myNick, kind, clean, System.currentTimeMillis(), true))
        client.sendPayload(peers.keys.toList(), Payload.fromBytes(encodeMessage(id, myNick, kind, MSG_TTL, clean)))
        return true
    }

    private fun handleMessage(fromId: String, b: ByteArray) {
        val parts = String(b, 1, b.size - 1, Charsets.UTF_8).split(SEP, limit = 5)
        if (parts.size < 5) return
        val mid = parts[0]
        val sender = parts[1]
        val kind = parts[2]
        val ttl = parts[3].toIntOrNull() ?: 0
        val body = parts[4]
        if (!markSeen(mid)) return // ya lo vimos (llego por otro camino)

        addMessage(ChatMsg(mid, sender, kind, body, System.currentTimeMillis(), false))
        alertIncoming()

        // reenvio en cadena: a todos menos a quien nos lo mando
        if (ttl > 0) {
            val others = peers.keys.filter { it != fromId }
            if (others.isNotEmpty()) {
                client.sendPayload(others, Payload.fromBytes(encodeMessage(mid, sender, kind, ttl - 1, body)))
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun alertIncoming() {
        try {
            tone?.startTone(ToneGenerator.TONE_PROP_ACK, 150)
        } catch (e: Exception) {
        }
        try {
            (appCtx?.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator)?.vibrate(200)
        } catch (e: Exception) {
        }
    }

    // ---------------------------------------------------------------- inicio / fin

    fun start(ctx: Context, nick: String, channelCode: String) {
        if (running) return
        client = Nearby.getConnectionsClient(ctx.applicationContext)
        channel = channelCode.trim().lowercase().replace(" ", "").ifEmpty { "forestal" }
        serviceId = "gt.forestal.radio.$channel"
        val cleanNick = nick.trim().replace("#", "").ifEmpty { "Radio" }
        myName = cleanNick + "#" + (1000 + Random.nextInt(9000))
        running = true
        appCtx = ctx.applicationContext
        myNick = cleanNick
        synchronized(messages) { messages.clear() }
        synchronized(seen) { seen.clear() }
        synchronized(seenPos) { seenPos.clear() }
        positions.clear()
        startLocation(ctx.applicationContext)
        known.clear(); handshake.clear(); peers.clear()

        try {
            tone = ToneGenerator(AudioManager.STREAM_MUSIC, 70)
        } catch (e: Exception) {
            tone = null
        }

        startPlayback()

        val adv = AdvertisingOptions.Builder().setStrategy(Strategy.P2P_CLUSTER).build()
        client.startAdvertising(myName, serviceId, lifecycle, adv)
            .addOnFailureListener { setStatus("Error al anunciar: ${it.message}") }

        val dis = DiscoveryOptions.Builder().setStrategy(Strategy.P2P_CLUSTER).build()
        client.startDiscovery(serviceId, discovery, dis)
            .addOnFailureListener { setStatus("Error al buscar: ${it.message}") }

        updateStatus()
    }

    fun stop() {
        if (!running) return
        running = false
        transmitting = false
        try {
            client.stopAdvertising()
            client.stopDiscovery()
            client.stopAllEndpoints()
        } catch (e: Exception) {
            // nada que hacer
        }
        stopLocation()
        positions.clear()
        myLocation = null
        peers.clear(); known.clear(); handshake.clear()
        playThread?.interrupt()
        playThread = null
        playQueue.clear()
        main.removeCallbacksAndMessages(null)
        try {
            tone?.release()
        } catch (e: Exception) {
        }
        tone = null
        talkingName = null
        status = "Desconectado"
        notifyUi()
    }

    // ---------------------------------------------------------------- conexion

    private fun nickOf(fullName: String) = fullName.substringBeforeLast('#')

    private fun updateStatus() {
        status = when {
            !running -> "Desconectado"
            peers.isEmpty() -> "Canal «$channel» activo. Buscando compañeros…"
            else -> "Canal «$channel» · ${peers.size} conectado(s)"
        }
        notifyUi()
    }

    private fun setStatus(text: String) {
        status = text
        notifyUi()
    }

    private fun notifyUi() {
        main.post { listener?.onUpdate() }
    }

    // Solo el telefono con el nombre menor inicia la conexion, para evitar choques.
    private fun tryConnect(id: String) {
        if (!running) return
        val remote = known[id] ?: return
        if (peers.containsKey(id) || myName >= remote) return
        client.requestConnection(myName, id, lifecycle)
            .addOnFailureListener { scheduleRetry(id) }
    }

    private fun scheduleRetry(id: String) {
        main.postDelayed({ tryConnect(id) }, 2500)
    }

    private val discovery = object : EndpointDiscoveryCallback() {
        override fun onEndpointFound(id: String, info: DiscoveredEndpointInfo) {
            known[id] = info.endpointName
            tryConnect(id)
        }

        override fun onEndpointLost(id: String) {
            known.remove(id)
        }
    }

    private val lifecycle = object : ConnectionLifecycleCallback() {
        override fun onConnectionInitiated(id: String, info: ConnectionInfo) {
            handshake[id] = info.endpointName
            client.acceptConnection(id, payloadCallback)
        }

        override fun onConnectionResult(id: String, result: ConnectionResolution) {
            if (result.status.isSuccess) {
                peers[id] = nickOf(handshake[id] ?: known[id] ?: "?")
                updateStatus()
                maybeSendBeacon(true) // que el nuevo compañero vea mi posición enseguida
            } else {
                handshake.remove(id)
                scheduleRetry(id)
            }
        }

        override fun onDisconnected(id: String) {
            peers.remove(id)
            handshake.remove(id)
            updateStatus()
            if (known.containsKey(id)) scheduleRetry(id)
        }
    }

    // ---------------------------------------------------------------- recibir voz

    private val payloadCallback = object : PayloadCallback() {
        override fun onPayloadReceived(id: String, payload: Payload) {
            if (payload.type != Payload.Type.BYTES) return
            val b = payload.asBytes() ?: return
            if (b.size >= 2 && b[0] == TYPE_MSG) {
                handleMessage(id, b)
                return
            }
            if (b.size >= 2 && b[0] == TYPE_POS) {
                handlePosition(id, b)
                return
            }
            if (b.size < 2 || b[0] != TYPE_AUDIO || transmitting) return

            val pcm = ShortArray(b.size - 1) { i -> mulawDecode(b[i + 1]).toShort() }
            if (playQueue.size > 30) playQueue.clear() // ponerse al dia si hay retraso
            playQueue.offer(pcm)

            val was = talkingName
            talkingName = peers[id] ?: "Alguien"
            if (was == null) notifyUi()
            main.removeCallbacks(clearTalking)
            main.postDelayed(clearTalking, 700)
        }

        override fun onPayloadTransferUpdate(id: String, update: PayloadTransferUpdate) {}
    }

    private fun startPlayback() {
        playQueue.clear()
        val t = Thread {
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            val minBuf = AudioTrack.getMinBufferSize(
                SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT
            )
            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(maxOf(minBuf, FRAME_SAMPLES * 2 * 6))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            track.play()
            try {
                while (running) {
                    val frame = playQueue.poll(200, TimeUnit.MILLISECONDS) ?: continue
                    track.write(frame, 0, frame.size)
                }
            } catch (e: InterruptedException) {
                // terminar
            } finally {
                try {
                    track.stop()
                } catch (e: Exception) {
                }
                track.release()
            }
        }
        t.name = "radio-play"
        playThread = t
        t.start()
    }

    // ---------------------------------------------------------------- transmitir voz

    private fun beep() {
        try {
            tone?.startTone(ToneGenerator.TONE_PROP_BEEP, 100)
        } catch (e: Exception) {
        }
    }

    fun startTransmit() {
        if (!running || transmitting) return
        if (peers.isEmpty()) {
            setStatus("Nadie conectado todavía. Espera un momento…")
            return
        }
        transmitting = true
        playQueue.clear()
        beep()
        notifyUi()
        val t = Thread { recordLoop() }
        t.name = "radio-rec"
        t.start()
    }

    fun stopTransmit() {
        if (!transmitting) return
        transmitting = false
    }

    @SuppressLint("MissingPermission")
    private fun recordLoop() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        val rec = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBuf, FRAME_SAMPLES * 2 * 4)
            )
        } catch (e: Exception) {
            transmitting = false
            setStatus("No se pudo abrir el micrófono")
            return
        }
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            transmitting = false
            setStatus("No se pudo abrir el micrófono")
            return
        }

        rec.startRecording()
        val pcm = ShortArray(FRAME_SAMPLES)
        try {
            while (transmitting && running) {
                var read = 0
                while (read < FRAME_SAMPLES && transmitting) {
                    val n = rec.read(pcm, read, FRAME_SAMPLES - read)
                    if (n <= 0) break
                    read += n
                }
                if (read < FRAME_SAMPLES) break

                val out = ByteArray(FRAME_SAMPLES + 1)
                out[0] = TYPE_AUDIO
                for (i in 0 until FRAME_SAMPLES) out[i + 1] = mulawEncode(pcm[i].toInt())

                val ids = peers.keys.toList()
                if (ids.isNotEmpty()) client.sendPayload(ids, Payload.fromBytes(out))
            }
        } finally {
            try {
                rec.stop()
            } catch (e: Exception) {
            }
            rec.release()
            transmitting = false
            beep()
            notifyUi()
        }
    }

    // ---------------------------------------------------------------- mu-law (G.711)

    private const val BIAS = 0x84
    private const val CLIP = 32635

    private fun mulawEncode(pcm: Int): Byte {
        var sample = pcm
        val sign = (sample shr 8) and 0x80
        if (sign != 0) sample = -sample
        if (sample > CLIP) sample = CLIP
        sample += BIAS
        var exponent = 7
        var mask = 0x4000
        while (exponent > 0 && (sample and mask) == 0) {
            exponent--
            mask = mask shr 1
        }
        val mantissa = (sample shr (exponent + 3)) and 0x0F
        return ((sign or (exponent shl 4) or mantissa).inv() and 0xFF).toByte()
    }

    private fun mulawDecode(b: Byte): Int {
        val u = b.toInt().inv() and 0xFF
        val sign = u and 0x80
        val exponent = (u shr 4) and 0x07
        val mantissa = u and 0x0F
        val sample = (((mantissa shl 3) + BIAS) shl exponent) - BIAS
        return if (sign != 0) -sample else sample
    }
}
