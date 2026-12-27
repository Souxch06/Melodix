package app.myspoti.host.android

/** A button the user can place in the playback notification. [id] is its custom action's name. */
enum class NotificationButton(val id: String) {
    PREVIOUS("previous"), NEXT("next"), LIKE("like"), SHUFFLE("shuffle"), REPEAT("repeat"), BACK("back"), FORWARD("forward");

    companion object {
        fun of(id: String?): NotificationButton? = entries.firstOrNull { it.id == id }
    }
}

/** The four buttons around play / pause, left to right: [far left, left, right, far right]. */
object NotificationLayout {
    val DEFAULT = listOf(NotificationButton.LIKE, NotificationButton.PREVIOUS, NotificationButton.NEXT, NotificationButton.SHUFFLE)

    fun encode(layout: List<NotificationButton>): String = layout.joinToString(",") { it.id }

    /** A saved layout; anything but four different known buttons is the default. */
    fun parse(saved: String?): List<NotificationButton> =
        saved?.split(',')?.mapNotNull(NotificationButton::of)?.takeIf { it.size == DEFAULT.size && it.distinct().size == it.size } ?: DEFAULT

    /** [button] in [slot]; if it was in another one, the two swap. */
    fun place(layout: List<NotificationButton>, slot: Int, button: NotificationButton): List<NotificationButton> {
        val out = layout.toMutableList()
        val from = out.indexOf(button)
        if (from >= 0) out[from] = out[slot]
        out[slot] = button
        return out
    }

    /** On a podcast episode previous / next skip 15 s, unless those buttons are already placed. */
    fun forEpisode(layout: List<NotificationButton>): List<NotificationButton> = layout.map {
        when {
            it == NotificationButton.PREVIOUS && NotificationButton.BACK !in layout -> NotificationButton.BACK
            it == NotificationButton.NEXT && NotificationButton.FORWARD !in layout -> NotificationButton.FORWARD
            else -> it
        }
    }

    /**
     * The custom actions to publish, in the order Android 13+ fills its controls: the slot left of
     * play (unless the standard previous holds it), the one right of it (unless next does), then
     * the far left and the far right.
     */
    fun customOrder(layout: List<NotificationButton>): List<NotificationButton> = listOfNotNull(
        layout[1].takeIf { it != NotificationButton.PREVIOUS },
        layout[2].takeIf { it != NotificationButton.NEXT },
        layout[0],
        layout[3],
    )
}
