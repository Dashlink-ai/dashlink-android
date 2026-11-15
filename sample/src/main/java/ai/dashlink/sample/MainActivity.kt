package ai.dashlink.sample

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import ai.dashlink.sdk.Dashlink
import ai.dashlink.sdk.PendingDynamicLink

/**
 * Sample receive path.
 *
 * Acceptance (manual, Play):
 * 1. Uninstall this build.
 * 2. On a device/emulator with Play, tap a staging Dynamic Link
 *    (e.g. https://demo.dshl.in/Ab12Cd) so Chrome 302s to Play with referrer.
 * 3. Sideload this debug APK (or install from an internal track).
 * 4. First open must land on [PendingDynamicLink.appUrl] and analytics must
 *    show `deferred_open` for the same `click_id` as the store tap.
 */
class MainActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        // Host/key come from local.properties (dashlink.host / dashlink.apiKey) via BuildConfig.
        Dashlink.configure(this, BuildConfig.DASHLINK_API_KEY)
        Dashlink.getInstance(this).setDynamicLinkHosts(listOf(BuildConfig.DASHLINK_HOST))
        handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        val status = findViewById<TextView>(R.id.status)
        val detail = findViewById<TextView>(R.id.detail)
        Dashlink.getInstance(this).getDynamicLink(intent)
            .addOnSuccessListener { pending ->
                runOnUiThread {
                    if (pending == null) {
                        status.text = "No pending Dynamic Link"
                        detail.text = "Live tap needs an App Link intent-filter. Deferred needs Play referrer."
                        return@runOnUiThread
                    }
                    status.text = if (pending.isDeferred) "Deferred open" else "App open"
                    detail.text = format(pending)
                    // Local verification: keep result on-screen (do not auto-open appUrl).
                }
            }
            .addOnFailureListener { error ->
                runOnUiThread {
                    status.text = "Resolve failed"
                    detail.text = error.message
                }
            }
    }

    private fun format(pending: PendingDynamicLink): String = buildString {
        appendLine("appUrl=${pending.appUrl}")
        appendLine("clickId=${pending.clickId}")
        appendLine("isDeferred=${pending.isDeferred}")
        appendLine("matchType=${pending.matchType}")
        appendLine("outcome=${pending.outcome}")
        appendLine("utmSource=${pending.utmSource}")
        appendLine("shortUrl=${pending.shortUrl}")
    }
}
