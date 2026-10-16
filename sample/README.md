# Dashlink Android sample

Debug receiver for App Dynamic Links.

1. Set `android:host` in `AndroidManifest.xml` to your Dynamic Link domain.
2. `./gradlew :sample:installDebug`
3. Tap `https://{host}/{back_half}` with the app installed — status should show **App open** and `appUrl`.
4. Deferred acceptance: uninstall, tap the link (Play), install this APK, first open should show **Deferred open** with the same `clickId` as the store tap in Dashlink analytics.
