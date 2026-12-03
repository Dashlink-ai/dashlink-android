# Deferred deep linking (Android)

When the app is missing, Dashlink 302s to the Play listing with:

```
referrer=<urlencoded https://{host}/{back_half}?dl_cid={click_id}>
```

On **first open after install** the SDK:

1. Calls [Play Install Referrer](https://developer.android.com/google/play/installreferrer) once.
2. Decodes that URL.
3. JSON-resolves `GET {short}?format=json&platform=android&deferred=1&match=referrer&click_id=…&sdk=android&sdk_version=1.0.2&first_open=1` with `X-API-Key: dlk_sdk_…`. A 401 means the key is missing, not a Dynamic Link key, revoked, or bound to another organization — no `deferred_open` is published.
4. Returns `PendingDynamicLink` (`appUrl`, UTMs, `isDeferred=true`, `clickId`).
5. Marks deferred **consumed** in SharedPreferences so a later launch does not re-fire.

If `intent.data` is already a Dashlink URL (installed tap), that wins and referrer is skipped.

## Misses

An empty referrer, a foreign URL, or a referrer that is not this app’s Dynamic Link host is a **miss**. The SDK still marks deferred consumed. There is no silent home-screen drop that looks like success in analytics: the first-open path either yields `deferred_open` (when a joinable URL was recovered) or nothing to navigate.

A miss is expected when the user installed from Play search rather than the Dynamic Link, or when Play stripped the referrer.

## Consume-once

`ai.dashlink.sdk` / `deferred_consumed`. Clearing app data re-runs recovery; reinstall without data clear may still see Play’s cached referrer — Play documents that the referrer API is valid for a limited window after install.

## What this is not

v1 is deterministic only (Play referrer). There is no IP/UA fingerprint, no “weak match,” and no recovery if the user never hit the Play URL that carried `referrer=`.
