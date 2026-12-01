package id.uchick

import android.content.Context
import org.json.JSONObject
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.KeyStore
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/**
 * Minimal ntfy.sh client on HttpURLConnection (no extra libraries).
 *
 * Android 6/7.0 do not ship the ISRG Root X1 certificate that ntfy.sh (Let's Encrypt) chains
 * to, so we trust the phone's own CAs *plus* a bundled copy of ISRG Root X1 (res/raw).
 */
object NtfyClient {
    private lateinit var sockets: SSLSocketFactory

    fun init(ctx: Context) {
        if (::sockets.isInitialized) return
        sockets = socketFactory(ctx.resources.openRawResource(R.raw.isrg_root_x1))
    }

    /** Builds a socket factory trusting the system CAs plus the certificate(s) in [extraPem]. */
    fun socketFactory(extraPem: InputStream): SSLSocketFactory {
        val system = trustManager(null)
        val bundled = trustManager(
            KeyStore.getInstance(KeyStore.getDefaultType()).apply {
                load(null, null)
                extraPem.use { CertificateFactory.getInstance("X.509").generateCertificates(it) }
                    .forEachIndexed { i, c -> setCertificateEntry("bundled$i", c) }
            },
        )
        val either = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) =
                system.checkClientTrusted(chain, authType)

            override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
                try {
                    system.checkServerTrusted(chain, authType)
                } catch (e: CertificateException) {
                    bundled.checkServerTrusted(chain, authType)
                }
            }

            override fun getAcceptedIssuers(): Array<X509Certificate> = system.acceptedIssuers + bundled.acceptedIssuers
        }
        return SSLContext.getInstance("TLS").apply { init(null, arrayOf(either), null) }.socketFactory
    }

    private fun trustManager(store: KeyStore?): X509TrustManager =
        TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
            .apply { init(store) }
            .trustManagers.filterIsInstance<X509TrustManager>().first()

    /** Applies the same trust (system CAs + bundled ISRG Root X1) to another HTTPS connection, e.g. [SyncHttp]. */
    fun secure(conn: HttpURLConnection) {
        if (conn is HttpsURLConnection) conn.sslSocketFactory = sockets
    }

    private fun open(url: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            if (this is HttpsURLConnection) sslSocketFactory = sockets
            connectTimeout = 15_000
            setRequestProperty("User-Agent", "UChick")
        }

    /** Publishes [body] to [topic]. Throws on network/HTTP errors. */
    fun publish(topic: String, body: String) {
        val conn = open("${Prefs.relayServer}/$topic")
        try {
            conn.requestMethod = "POST"
            conn.readTimeout = 15_000
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "text/plain")
            conn.outputStream.use { it.write(body.toByteArray()) }
            val code = conn.responseCode
            if (code !in 200..299) throw java.io.IOException("ntfy HTTP $code")
        } finally {
            conn.disconnect()
        }
    }

    /** One message from the stream. */
    data class Event(val id: String, val event: String, val message: String?)

    /**
     * Streams [topic] (newline-delimited JSON) until the connection drops, calling [onEvent] for
     * every line. [since] is a message id or a duration such as "10m". [onOpen] receives the
     * live connection so the caller can close it from another thread to stop listening.
     */
    fun subscribe(topic: String, since: String, onOpen: (HttpURLConnection) -> Unit, onEvent: (Event) -> Unit) {
        val conn = open("${Prefs.relayServer}/$topic/json?since=${URLEncoder.encode(since, "UTF-8")}")
        // ntfy.sh sends a keepalive about every 45 s; silence longer than this means a dead link.
        conn.readTimeout = 90_000
        onOpen(conn)
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw java.io.IOException("ntfy HTTP $code")
            conn.inputStream.bufferedReader().useLines { lines ->
                lines.filter { it.isNotBlank() }.forEach { line ->
                    val o = JSONObject(line)
                    onEvent(Event(o.optString("id"), o.optString("event"), if (o.has("message")) o.getString("message") else null))
                }
            }
        } finally {
            conn.disconnect()
        }
    }
}
