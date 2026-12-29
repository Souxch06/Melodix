package app.myspoti.host.cdp

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class ConsoleLineTest {
    private fun line(json: String) = CdpHost.consoleLine(Json.parseToJsonElement(json).jsonObject)

    @Test fun `errors and uncaught exceptions are kept, chatter is not`() {
        assertEquals("error licence 403", line("""{"type":"error","args":[{"value":"licence"},{"value":403}]}"""))
        assertEquals("uncaught NotAllowedError: play() failed", line("""{"exceptionDetails":{"text":"Uncaught","exception":{"description":"NotAllowedError: play() failed"}}}"""))
        assertNull(line("""{"type":"log","args":[{"value":"hello"}]}"""))
    }
}
