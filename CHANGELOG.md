# Changelog

## Unreleased

## 1.2.0

- Diagnostics (G3): opt-in logging via `Dashlink.enableLogging(level)` and `Dashlink.setLogHandler(handler)` (default off, Logcat tag `Dashlink`), with API keys masked and query data stripped from logged URLs.
- Integration check (G3): `Dashlink.validateIntegration()` returns a `ValidationReport` covering the API key, hosts, manifest App Links filters, domain verification, `assetlinks.json`, the server key and features, and network reachability, without publishing analytics events.
- In-app link creation (G4): `Dashlink.createLink(CreateLinkOptions)` returns a `DashlinkTask<CreatedLink>`, with `DashlinkCreateLinkException` carrying a machine-readable `code` and `retryAfterSeconds` for rate limits. `CreateLinkOptions.destinationUrl` is optional and falls back to the template default when omitted.
- `Dashlink.setApiBaseUrl(url)` overrides the API base URL (default `https://api.dashlink.ai`) for staging and testing.

## 1.1.0

- Structured JSON resolve fields on `PendingDynamicLink`: `deepLinkValue`, `deepLinkData` (`Map<String, String>`), `rawPayload`, `shortUrl`, and `backHalf`, while preserving the 11-parameter `1.0.x` constructor for binary compatibility.
- Stored link persistence on `Dashlink`: `getInitialLink()`, `getLatestLink()`, `getStoredLinks()`, and `clearStoredLinks()`.
- First-open resolve headers: sends `Accept-Language` and `X-DL-Install-Age` on first-open deferred resolves.

## 1.0.3

- Report deferred misses: on the first open after install, when the Install Referrer holds no Dashlink short URL, the SDK sends one `POST https://{first Dynamic Link host, else dshl.in}/_dl/deferred-miss?platform=android&reason=no_referrer&sdk=android&sdk_version=1.0.3` with `X-API-Key` (no body, no `click_id`, no device identifiers) so `deferred_miss` is recorded. Fire-and-forget, at most once per install, never when the app was opened by a link or after a successful recovery. `getDynamicLink` still returns `null`.
- Docs and the `getDynamicLink` KDoc now describe miss reporting.

## 1.0.2

- Align release tag with [dashlink-ios](https://github.com/Dashlink-ai/dashlink-ios) **1.0.2** for JitPack/Maven install pins.

## 1.0.0

- **Breaking:** `Dashlink.configure(context, apiKey)` is required before `getInstance` / `getDynamicLink`. Use a Dynamic Link key (`dlk_sdk_…`). REST keys are rejected. JSON resolve sends `X-API-Key`.
- `Dashlink.getDynamicLink(intent)` JSON-resolves live App Link taps (`app_open`).
- First-open Play Install Referrer recovery (`deferred_open` joined by `click_id`).
- Consume-once deferred flag; empty/foreign referrer is a miss.
- JitPack and Maven Central publish plumbing; sample app and docs.