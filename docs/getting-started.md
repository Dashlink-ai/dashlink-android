# Getting started

## 1. Add the library

```kotlin
implementation("ai.dashlink:dashlink-android:1.0.0")
```

Or include the `:library` module from this repository.

## 2. Declare the Dynamic Link host

App Links are host-wide. Put an `autoVerify` intent-filter on the **Dynamic Link domain** (`jn.dshl.in`), not only the marketing site (`jionews.com`). Dashlink mirrors `assetlinks.json` onto that host; Android still has to claim it.

Reinstall the app after adding the filter so verification runs again.

## 3. Receive the link

Call `getDynamicLink` from the Activity that handles the VIEW intent (and from `onNewIntent` if `launchMode` is `singleTop` / `singleTask`).

```kotlin
class MainActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Dashlink.getInstance(this)
            .setDynamicLinkHosts(listOf("jn.dshl.in"))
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

## 4. Decide whether you need the SDK

- **Routing only** (app already installed, host declared): the OS delivers `https://jn.dshl.in/GQo0e6`. You can parse it yourself or call `GET /GQo0e6?format=json&platform=android`.
- **Deferred + joinable tracking**: keep the SDK. First open after Play install reads the referrer, navigates to `app_url`, and publishes `deferred_open` with the same `click_id` as the store tap.

Without the SDK, a fresh install opens on the home screen and the store tap cannot be joined to first open.
