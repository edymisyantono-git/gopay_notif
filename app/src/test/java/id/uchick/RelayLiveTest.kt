package id.uchick

import org.junit.Assume.assumeTrue
import org.junit.Test
import java.net.HttpURLConnection
import java.net.URL

/**
 * Manual end-to-end check against the real ntfy.sh: publishes a test message and a payment for
 * the pairing code in env NTFY_LIVE_CODE, so a phone in speaker mode with that code speaks them.
 * Skipped unless the variable is set:
 *   NTFY_LIVE_CODE=XXXX-XXXX-XXXX-XXXX ./gradlew testDebugUnitTest --tests '*RelayLiveTest*'
 */
class RelayLiveTest {
    @Test
    fun publishToSpeaker() {
        val code = System.getenv("NTFY_LIVE_CODE")?.let(Relay::normalize)
        assumeTrue("NTFY_LIVE_CODE not set", code != null)
        code!!
        val now = System.currentTimeMillis()
        publish(code, Relay.Message(Relay.Kind.TEST, "live-test-$now", now))
        publish(code, Relay.Message(Relay.Kind.PAYMENT, "live-pay-$now", now, 25_000, "Urban Chickroll", "Pembayaran QRIS statis diterima"))
    }

    private fun publish(code: String, m: Relay.Message) {
        val server = System.getenv("NTFY_LIVE_SERVER") ?: Relay.DEFAULT_SERVER
        val conn = URL("$server/${Relay.topic(code)}").openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.outputStream.use { it.write(Relay.encrypt(code, m).toByteArray()) }
        check(conn.responseCode == 200) { "HTTP ${conn.responseCode}" }
        println("published ${m.kind} to ${Relay.topic(code)}")
    }
}
