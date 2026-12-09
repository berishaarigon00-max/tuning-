package de.socialduo.datenbruecke

import android.content.Context
import android.content.Intent
import android.os.Looper
import de.socialduo.core.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.net.Socket

class AuthFake(ctx: Context, store: Store) : Platform(ctx, store) {
    override val net = Net.TIKTOK
    var got: String? = null
    override fun authUrl(state: String) = "https://www.tiktok.com/v2/auth/authorize/?state=$state" to "VER"
    override fun finishAuth(code: String, verifier: String) { got = "$code/$verifier" }
    override fun useToken(token: String) {}
    override fun keepFresh() {}
    override fun fetch(backDays: Int) = throw UnsupportedOperationException()
    override fun publish(d: Draft, progress: (String) -> Unit) = throw UnsupportedOperationException()
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OAuthTest {
    @Test fun loopbackPortOnlyForLocalHttp() {
        assertEquals(8766, OAuthActivity.loopbackPort("http://localhost:8766/callback/"))
        assertEquals(9000, OAuthActivity.loopbackPort("http://127.0.0.1:9000/x"))
        assertNull(OAuthActivity.loopbackPort("https://localhost/callback/"))
        assertNull(OAuthActivity.loopbackPort("http://example.com:8766/"))
    }

    @Test fun tiktokLoginRunsInBrowserAndCodeArrivesViaLocalPort() {
        val ctx = org.robolectric.RuntimeEnvironment.getApplication()
        val store = Store(ctx); store.account(Net.TIKTOK).apply { appId = "k"; appSecret = "s" }.also { store.save(it) }
        lateinit var fake: AuthFake
        Collector.platformFactory = { c, s, _ -> AuthFake(c, s).also { fake = it } }
        val ctl = Robolectric.buildActivity(OAuthActivity::class.java, Intent(ctx, OAuthActivity::class.java).putExtra("net", "tiktok")).setup()
        val a = ctl.get()
        val opened = shadowOf(a).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, opened.action)
        assertTrue(opened.dataString!!.startsWith("https://www.tiktok.com/v2/auth/authorize/"))
        val state = opened.data!!.getQueryParameter("state")

        val reply = Socket("127.0.0.1", 8766).use { s ->
            s.getOutputStream().write("GET /callback/?code=ABC&state=$state HTTP/1.1\r\nHost: localhost\r\n\r\n".toByteArray())
            s.getInputStream().bufferedReader().readText()
        }
        assertTrue(reply.startsWith("HTTP/1.1 200"))
        assertTrue(reply.contains("Zurück zur App"))
        val until = System.currentTimeMillis() + 5000
        while (fake.got == null && System.currentTimeMillis() < until) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(20) }
        assertEquals("ABC/VER", fake.got)
        while (!a.isFinishing && System.currentTimeMillis() < until) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(20) }
        assertTrue(a.isFinishing)
    }
}
