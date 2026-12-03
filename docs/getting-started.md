# Getting started

## 1. Create a Dynamic Link API key and configure

In Dashlink: Settings → API Keys → Type **Dynamic Link**. Copy the `dlk_sdk_…` key (shown once).

Call `Dashlink.configure` before any resolve. REST keys (`dlk_live_`) are rejected.

```kotlin
Dashlink.configure(this, "dlk_sdk_…")
```

## 2. Add the library

**JitPack** (recommended until Maven Central is live):

```kotlin
maven { url = uri("https://jitpack.io") }
implementation("com.github.Dashlink-ai:dashlink-android:library:1.0.0")
```

**Maven Central** (after publish):

```kotlin
implementation("ai.dashlink:dashlink-android:1.0.0")
```

Or include the `:library` module from this repository.

## 3. Declare the Dynamic Link host

App Links are host-wide. Put an `autoVerify` intent-filter on the **Dynamic Link domain** (`demo.dshl.in` — that is `{subdomain}.dshl.in`), not only the marketing site (`example.com`). Dashlink mirrors `assetlinks.json` onto that host; Android still has to claim it.

Reinstall the app after adding the filter so verification runs again.

## 4. Receive the link

Call `getDynamicLink` from the Activity that handles the VIEW intent (and from `onNewIntent` if `launchMode` is `singleTop` / `singleTask`).

```kotlin
class MainActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Dashlink.configure(this, "dlk_sdk_…")
        Dashlink.getInstance(this)
            .setDynamicLinkHosts(listOf("demo.dshl.in"))
        handle(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent?) {
        Dashlink.getInstance(this).getDynamicLink(intent)
            .addOnSuccessListener { pending ->
                val url = pending?.appUrl ?: return@addOnSuccessListener
                // Route to the screen for url
            }
            .addOnFailureListener { /* retry UX; do not swallow */ }
    }
}
```

Optional: `setDynamicLinkHosts` restricts which https URLs the SDK treats as Dashlink short URLs. If you skip it, any https intent with a back-half is resolved.

## 5. Decide whether you need the SDK

- **Routing only** (app already installed, host declared): the OS delivers `https://demo.dshl.in/Ab12Cd`. You can parse it yourself or call `GET /Ab12Cd?format=json&platform=android` with `X-API-Key: dlk_sdk_…`.
- **Deferred + joinable tracking**: keep the SDK. First open after Play install reads the referrer, navigates to `app_url`, and publishes `deferred_open` with the same `click_id` as the store tap.

Without the SDK, a fresh install opens on the home screen and the store tap cannot be joined to first open.
