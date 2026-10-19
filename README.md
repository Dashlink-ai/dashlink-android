# Dashlink Android SDK

Receive App Dynamic Links in an Android app. Routing (opening the installed app from `https://yourbrand.dshl.in/Ab12Cd`) is an OS App Link and does **not** require this SDK. Recovering the original content after a Play Store install **does**.

```kotlin
Dashlink.configure(this, "dlk_sdk_…")
Dashlink.getInstance(this).getDynamicLink(intent)
    .addOnSuccessListener { pending ->
        pending?.appUrl?.let { /* navigate */ }
    }
```

`pending.appUrl`, `pending.utmSource` / `utmMedium` / `utmCampaign`, `pending.isDeferred`, and `pending.clickId` come from the JSON resolve body.

## Install

Maven coordinates will be published as `ai.dashlink:dashlink-android:1.0.0`. Until then, include the `library` module or build an AAR from this repo.

```kotlin
dependencies {
    implementation("ai.dashlink:dashlink-android:1.0.0")
}
```

Min SDK 21. The library depends on [Play Install Referrer](https://developer.android.com/google/play/installreferrer).

## Association (required, SDK or not)

Dashlink already hosts `assetlinks.json` on the Dynamic Link domain. The app must still declare that **host**:

```xml
<intent-filter android:autoVerify="true">
    <action android:name="android.intent.action.VIEW" />
    <category android:name="android.intent.category.DEFAULT" />
    <category android:name="android.intent.category.BROWSABLE" />
    <data android:scheme="https" android:host="yourbrand.dshl.in" />
</intent-filter>
```

Without this, Chrome never hands the tap to the app — Play opens even if the app is installed. The SDK cannot invent OS intercept.

## API key (required)

JSON resolve that writes tracking requires a **Dynamic Link** API key. REST keys (`dlk_live_`) are rejected.

1. Settings → API Keys → Type **Dynamic Link**.
2. Copy the `dlk_sdk_…` key once and call `Dashlink.configure` before `getInstance` / `getDynamicLink`.
3. The SDK sends it as `X-API-Key` (header only). A leaked APK key can hit that org’s resolve URL; it cannot call the dashboard REST API.

## What the SDK does

| Path | Behaviour |
|---|---|
| Installed tap (App Link intent) | JSON-resolves the short URL (`deferred=0`, `match=direct`), returns `app_url`, analytics `app_open`. |
| First open after Play install | Reads Play Install Referrer (urlencoded short URL + `dl_cid`), JSON-resolves (`deferred=1`, `match=referrer`), navigates, analytics `deferred_open` **joined to that `click_id`**. Empty / foreign referrer → `deferred_miss`, consumed once. |
| Later launches | Deferred is not re-run. |

See [Deferred deep linking](docs/deferred-deep-linking.md) and [Tracking](docs/tracking.md).

## Sample

[`sample/`](sample/) is a debug receiver. Manual acceptance:

1. Uninstall the sample.
2. Tap a staging Dynamic Link so the device 302s to Play (referrer carries the short URL).
3. Install the debug APK.
4. First open must land on `app_url` and analytics must show `deferred_open` for the same `click_id`.

## Docs

- [Getting started](docs/getting-started.md)
- [Deferred deep linking](docs/deferred-deep-linking.md)
- [Tracking](docs/tracking.md)

This is not an MMP. There is no SKAdNetwork, no probabilistic fingerprinting, and no paid-install attribution.
