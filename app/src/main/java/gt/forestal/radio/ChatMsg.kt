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
