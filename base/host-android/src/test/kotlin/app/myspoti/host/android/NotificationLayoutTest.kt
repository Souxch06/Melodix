package app.myspoti.host.android

import app.myspoti.host.android.NotificationButton.BACK
import app.myspoti.host.android.NotificationButton.FORWARD
import app.myspoti.host.android.NotificationButton.LIKE
import app.myspoti.host.android.NotificationButton.NEXT
import app.myspoti.host.android.NotificationButton.PREVIOUS
import app.myspoti.host.android.NotificationButton.REPEAT
import app.myspoti.host.android.NotificationButton.SHUFFLE
import org.junit.Assert.assertEquals
import org.junit.Test

class NotificationLayoutTest {
    private val default = NotificationLayout.DEFAULT

    @Test fun aBrokenSavedLayoutIsTheDefault() {
        for (bad in listOf(null, "", "like,like,next,shuffle", "like,next", "a,b,c,d")) assertEquals(default, NotificationLayout.parse(bad))
        val mine = listOf(PREVIOUS, REPEAT, BACK, NEXT)
        assertEquals(mine, NotificationLayout.parse(NotificationLayout.encode(mine)))
    }

    @Test fun placingAPlacedButtonSwaps() {
        assertEquals(listOf(NEXT, PREVIOUS, LIKE, SHUFFLE), NotificationLayout.place(default, 0, NEXT))
        assertEquals(listOf(REPEAT, PREVIOUS, NEXT, SHUFFLE), NotificationLayout.place(default, 0, REPEAT))
    }

    /** Previous / next in their own slots are the system's; anything else is published first, to take the slot. */
    @Test fun customActionsFillThePlacesInOrder() {
        assertEquals(listOf(LIKE, SHUFFLE), NotificationLayout.customOrder(default))
        assertEquals(listOf(REPEAT, LIKE, PREVIOUS, NEXT), NotificationLayout.customOrder(listOf(PREVIOUS, REPEAT, LIKE, NEXT)))
    }

    @Test fun anEpisodeSkips15Seconds() {
        assertEquals(listOf(LIKE, BACK, FORWARD, SHUFFLE), NotificationLayout.forEpisode(default))
        val both = listOf(BACK, PREVIOUS, NEXT, SHUFFLE)
        assertEquals(listOf(BACK, PREVIOUS, FORWARD, SHUFFLE), NotificationLayout.forEpisode(both))
    }
}
