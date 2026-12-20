package gt.forestal.radio

/** kind: "T" texto, "Q" mensaje rapido, "L" ubicacion. */
data class ChatMsg(
    val id: String,
    val sender: String,
    val kind: String,
    val body: String,
    val time: Long,
    val mine: Boolean
)

/** Un compañero en el radar: distancia en metros y rumbo en grados desde el norte. */
data class RadarEntry(
    val key: String,
    val nick: String,
    val distance: Float,
    val bearing: Float,
    val ageSec: Long,
    val accuracy: Int
)
