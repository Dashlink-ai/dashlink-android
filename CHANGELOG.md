# Changelog

## Unreleased

- **Breaking:** `Dashlink.configure(context, apiKey)` is required before `getInstance` / `getDynamicLink`. Use a Dynamic Link key (`dlk_sdk_…`). REST keys are rejected. JSON resolve sends `X-API-Key`.

## 1.0.0

- `Dashlink.getDynamicLink(intent)` JSON-resolves live App Link taps (`app_open`).
- First-open Play Install Referrer recovery (`deferred_open` joined by `click_id`).
- Consume-once deferred flag; empty/foreign referrer is a miss.
- Sample app and docs for getting started, deferred deep linking, and tracking.
