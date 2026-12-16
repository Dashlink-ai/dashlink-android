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
    implementation("com.github.Dashlink-ai:dashlink-android:1.0.3")
}
```

After the first tag push, open [jitpack.io](https://jitpack.io/#Dashlink-ai/dashlink-android) and request a build for the tag if needed.

### Maven Central

When published:

```kotlin
dependencies {
    implementation("ai.dashlink:dashlink-android:1.0.3")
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