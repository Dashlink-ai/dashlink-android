# Deferred deep linking (Android)

When the app is missing, Dashlink 302s to the Play listing with:

```
referrer=<urlencoded https://{host}/{back_half}?dl_cid={click_id}>
```

On **first open after install** the SDK:

1. Calls [Play Install Referrer](https://developer.android.com/google/play/installreferrer) once.
2. Decodes that URL.
3. JSON-resolves `GET {short}?format=json&platform=android&deferred=1&match=referrer&click_id=…&sdk=android&sdk_version=1.1.0&first_open=1` with `X-API-Key: dlk_sdk_…`. A 401 means the key is missing, not a Dynamic Link key, revoked, or bound to another organization — no `deferred_open` is published.
4. Returns `PendingDynamicLink` (`appUrl`, UTMs, `isDeferred=true`, `clickId`).
5. Marks deferred **consumed** in SharedPreferences so a later launch does not re-fire.

If `intent.data` is already a Dashlink URL (installed tap), that wins and referrer is skipped.

## Misses

If the Install Referrer holds no Dashlink short URL (no referrer, an organic Play referrer, a foreign URL, or a URL that is not this app’s Dynamic Link host), that first open is a **miss**. The SDK marks deferred consumed, returns `null`, and sends exactly one miss report so the dashboard can count it as `deferred_miss`:

```
POST https://{first Dynamic Link host, else dshl.in}/_dl/deferred-miss?platform=android&reason=no_referrer&sdk=android&sdk_version=1.1.0
X-API-Key: dlk_sdk_…
```

There is no request body. The report carries no `click_id` and no device identifiers. It is fire-and-forget (the edge answers `204`), so it never delays or fails `getDynamicLink`, and it is not retried. It is sent at most once per install, and never on a later launch, when the app was opened by a link, or after a successful recovery. A referrer that carries a Dashlink short URL without `dl_cid` is still resolved as before and is not a miss.

A miss is expected when the user installed from Play search rather than the Dynamic Link, or when Play stripped the referrer.

## Consume-once

`ai.dashlink.sdk` / `deferred_consumed`. Clearing app data re-runs recovery; reinstall without data clear may still see Play’s cached referrer — Play documents that the referrer API is valid for a limited window after install.

## What this is not

v1 is deterministic only (Play referrer). There is no IP/UA fingerprint, no “weak match,” and no recovery if the user never hit the Play URL that carried `referrer=`.
