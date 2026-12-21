<p align="center">
  <a href="https://dashlink.ai">
    <picture>
      <source media="(prefers-color-scheme: dark)" srcset="assets/dashlink-logo-dark.svg" />
      <img src="assets/dashlink-logo.svg" alt="Dashlink" width="320" />
    </picture>
  </a>
</p>

<h1 align="center">Dashlink Android SDK</h1>

<p align="center">
  <strong>Deep linking and install attribution for Android</strong> — App Links when the app is installed, deferred deep linking after Play Store install, and campaign attribution tied to the original link click.
</p>

<p align="center">
  <a href="https://github.com/Dashlink-ai/dashlink-android/blob/main/LICENSE">Apache-2.0</a> ·
  minSdk 21 · JitPack & Maven Central ·
  <a href="https://docs.dashlink.ai/guides/app-dynamic-links/android">Documentation</a>
</p>

---

## Documentation

**Full guide on Dashlink Docs:** [Android SDK](https://docs.dashlink.ai/guides/app-dynamic-links/android)

| Topic | Link |
|--------|------|
| App association (`assetlinks.json`, intent filters) | [App association](https://docs.dashlink.ai/guides/app-dynamic-links/app-association) |
| Receive & JSON resolve contract | [Receive](https://docs.dashlink.ai/guides/app-dynamic-links/receive) |
| API keys (`dlk_sdk_…`) | [API keys](https://docs.dashlink.ai/guides/api-keys) |
| Sample project | [sample/](sample/) on GitHub |

Canonical, in-depth content lives on Mintlify. The [`docs/`](docs/) folder here is a short supplement.

## Requirements

- Android Gradle Plugin 8.3+ · Kotlin 1.9+ · JDK 17
- **Dynamic Link API key** (`dlk_sdk_…`) — not REST keys (`dlk_live_`)
- **`autoVerify` intent filter** for your Dynamic Link host (`https://{subdomain}.dshl.in`)

## Installation

### JitPack (recommended)

Add JitPack to repository resolution, then depend on the release tag:

```kotlin
// settings.gradle.kts — dependencyResolutionManagement.repositories
maven { url = uri("https://jitpack.io") }
```

```kotlin
// app/build.gradle.kts
dependencies {
    implementation("com.github.Dashlink-ai:dashlink-android:1.2.0")
}
```

After the first tag push, open [jitpack.io](https://jitpack.io/#Dashlink-ai/dashlink-android) and request a build for the tag if needed.

### Maven Central

When published:

```kotlin
dependencies {
    implementation("ai.dashlink:dashlink-android:1.2.0")
}
```

Until the first Maven Central release lands, use JitPack or the `:library` module below.

### Include the library module

For forks or pre-release testing, add this repo and depend on the Gradle module:

```kotlin
dependencies {
    implementation(project(":library"))
}
```

Copy or submodule the [`library/`](library/) tree into your project and `include(":library")` in `settings.gradle.kts`.

The library depends on [Play Install Referrer](https://developer.android.com/google/play/installreferrer).

## Quick start

### 1. Configure

```kotlin
Dashlink.configure(this, "dlk_sdk_…")
Dashlink.getInstance(this).setDynamicLinkHosts(listOf("yourbrand.dshl.in"))
```

Create the key in the dashboard: **Settings → API Keys → Type Dynamic Link**.

### 2. Deep link routing (installed app)

Call from the Activity that handles the VIEW intent (and from `onNewIntent` when using `singleTop` / `singleTask`):

```kotlin
Dashlink.getInstance(this).getDynamicLink(intent)
    .addOnSuccessListener { pending ->
        pending?.appUrl?.let { /* navigate */ }
    }
```

### 3. App Links setup

Dashlink hosts `assetlinks.json` on the Dynamic Link domain. Your app must still declare that host:

```xml
<intent-filter android:autoVerify="true">
    <action android:name="android.intent.action.VIEW" />
    <category android:name="android.intent.category.DEFAULT" />
    <category android:name="android.intent.category.BROWSABLE" />
    <data android:scheme="https" android:host="yourbrand.dshl.in" />
</intent-filter>
```

Reinstall the app after changing intent filters so verification runs again.

## Creating links from your app (`createLink`)

SDK `1.2.0` can create App Dynamic Links from inside your app via `POST /api/v1/sdk/create_link`.

**Prerequisites:**
- Enable **Allow SDK link creation** (`sdk_create_enabled`, off by default) on your `dlk_sdk_` key in **Settings → API Keys**.
- Configure an allowed destination host (your organization website or allowed destination domains) and a Dynamic Link Template in **Settings → Dynamic Links**. The template chooses the short domain, store URLs, and platform behavior; requests cannot pick a domain directly.

```kotlin
val options = CreateLinkOptions(
    destinationUrl = "https://example.com/product/42", // optional when a template provides a default
    templateId = "tpl_abc123",                         // optional; uses the org default template
    deepLinkValue = "product/42",
    params = mapOf("sku" to "42", "ref" to "share"),
    utmSource = "app_share",
    utmMedium = "android",
    utmCampaign = "referral",
    dedupeKey = "product-42-share",                    // optional 24 h dedupe
)

Dashlink.getInstance(this).createLink(options)
    .addOnSuccessListener { created ->
        // created.url, created.backHalf, created.domain, created.reused
    }
    .addOnFailureListener { error ->
        if (error is DashlinkCreateLinkException) {
            when (error.code) {
                "quota_exceeded" -> { /* HTTP 402: plan Dynamic Link quota exhausted (hard stop) */ }
                "rate_limited", "daily_cap_exceeded" -> { /* HTTP 429: check error.retryAfterSeconds */ }
                "scope_missing" -> { /* HTTP 403: sdk_create_enabled is off on this key */ }
                "sdk_create_disabled" -> { /* HTTP 403: org kill switch is off */ }
                else -> { /* unauthorized, key_owner_invalid, subscription_required,
                             invalid_destination, domain_not_allowed, allow_list_empty,
                             template_not_found, back_half_taken, network */ }
            }
        }
    }
```

Each call attaches an `Idempotency-Key` header reused across up to 2 automatic retries (1 s, then 3 s) on network errors and 5xx responses. Links created via the SDK count toward the same plan Dynamic Link quota (HTTP `402 quota_exceeded` hard stop) and are subject to per-key rate limits (**Free:** 10/min & 100/day; **Paid:** 30/min & 1,000/day, UTC).

## Diagnostics

Enable opt-in logging (`Dashlink.enableLogging(LogLevel.DEBUG)`, `Dashlink.setLogHandler { level, line -> ... }`) and run `Dashlink.getInstance(this).validateIntegration()` in debug builds to check your API key, hosts, manifest App Links filters, `assetlinks.json`, and server key status without publishing analytics events.

## What the SDK does

| Scenario | Deep linking | Attribution |
|----------|--------------|-------------|
| App installed, user taps Dynamic Link | OS App Link → `getDynamicLink` → in-app `appUrl` (`app_open`) | Resolve uses `click_id` |
| App not installed → Play Store → **first open** | Play Install Referrer → deferred JSON resolve | **`click_id` matches store tap** (`deferred_open`) |
| First open, no Dashlink short URL in the referrer | `getDynamicLink` returns `null` | One miss report per install (`deferred_miss`, no `click_id`) |
| Later launches | Deferred is not re-run | — |

Routing when the app is installed is primarily **App Links + intent filters**; the SDK adds JSON resolve, navigation to `app_url`, and measurement.

| Path | Behaviour |
|---|---|
| Installed tap (App Link intent) | JSON-resolves the short URL (`deferred=0`, `match=direct`), returns `app_url`, analytics `app_open`. |
| First open after Play install | Reads Play Install Referrer, JSON-resolves (`deferred=1`, `match=referrer`), navigates, analytics `deferred_open` **joined to that `click_id`**. |
| First open, no Dashlink short URL in the referrer | Returns `null` and sends one `POST /_dl/deferred-miss` (`reason=no_referrer`, no body, no `click_id`, no device identifiers) so the dashboard counts `deferred_miss`. Not sent when the app was opened by a link. |
| Later launches | Deferred is not re-run. |

See [Deferred deep linking](docs/deferred-deep-linking.md) and [Tracking](docs/tracking.md).

This is **not** an MMP: no probabilistic fingerprinting, no paid-install attribution product.

## Sample

[`sample/`](sample/) is a debug receiver for live-tap and deferred paths. See [sample/README.md](sample/README.md).

## Support

- Email: [support@dashlink.ai](mailto:support@dashlink.ai)
- [CHANGELOG](CHANGELOG.md)