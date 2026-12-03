# Changelog

## Unreleased

## 1.0.2

- Align release tag with [dashlink-ios](https://github.com/Dashlink-ai/dashlink-ios) **1.0.2** for JitPack/Maven install pins.

## 1.0.0

- **Breaking:** `Dashlink.configure(context, apiKey)` is required before `getInstance` / `getDynamicLink`. Use a Dynamic Link key (`dlk_sdk_…`). REST keys are rejected. JSON resolve sends `X-API-Key`.
- `Dashlink.getDynamicLink(intent)` JSON-resolves live App Link taps (`app_open`).
- First-open Play Install Referrer recovery (`deferred_open` joined by `click_id`).
- Consume-once deferred flag; empty/foreign referrer is a miss.
- JitPack and Maven Central publish plumbing; sample app and docs.