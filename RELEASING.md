# Releasing the Dashlink Android SDK

Checklist for maintainers. Use the **engineering-dashlink** Git identity on release commits.

### GitHub account (public attribution)

Tags, pushes, and **Actions → Run workflow** are attributed to the **GitHub user** that performed the push or dispatch—not the commit author name. On public org repos, use only **`engineering-dashlink`**:

```bash
gh auth switch -h github.com -u engineering-dashlink
gh auth setup-git -h github.com
```

Then push tags and run **Maven Central** workflow dispatch from that session. Personal accounts should not push to `Dashlink-ai/*` or trigger org workflows.

## Before every release

1. Bump `SDK_VERSION` and `VERSION_NAME` in [`gradle.properties`](gradle.properties), README install pins, and [`CHANGELOG.md`](CHANGELOG.md).
2. Open a PR; ensure **CI** passes:
   - `./gradlew :library:testDebugUnitTest`
   - `./gradlew :library:assembleRelease :sample:assembleDebug`
   - `./gradlew :library:lintRelease`
3. Merge to `main`.

## Git tag (JitPack + Maven Central)

```bash
git checkout main
git pull
git tag -a 1.0.x -m "Release 1.0.x"
git push origin 1.0.x
```

## JitPack (primary until Maven Central is live)

Consumer dependency (use the **library** artifact for this multi-module repo):

```kotlin
maven { url = uri("https://jitpack.io") }
implementation("com.github.Dashlink-ai:dashlink-android:1.0.x")
```

If the single-artifact coordinate works for your tag, `com.github.Dashlink-ai:dashlink-android:1.0.x` may also resolve — confirm on [jitpack.io](https://jitpack.io/#Dashlink-ai/dashlink-android).

After pushing a tag, open [jitpack.io](https://jitpack.io/#Dashlink-ai/dashlink-android) and trigger a build for that tag if needed. If an older failed build is cached for a tag, use **Get it** with `?refresh=true` or rebuild from the tag’s commit on JitPack.

## Maven Central

### One-time org setup

Step-by-step: [`docs/maven-central-setup.md`](docs/maven-central-setup.md).

- Register namespace **`ai.dashlink`** on [Sonatype Central](https://central.sonatype.com).
- Create a GPG key for release signing; upload the public key.
- Add GitHub repository secrets:
  - `OSSRH_USERNAME` / `OSSRH_PASSWORD` (or Portal user token)
  - `SIGNING_KEY_ID`, `SIGNING_PASSWORD`, `SIGNING_KEY` (armored private key)

### Per release

1. Push semver tag — workflow **Maven Central** runs on tags (skips publish if secrets are missing).
2. Or run **Actions → Maven Central → Run workflow** manually after the tag exists.
3. Confirm `ai.dashlink:dashlink-android:1.0.x` on [central.sonatype.com](https://central.sonatype.com).

Coordinates for apps:

```kotlin
implementation("ai.dashlink:dashlink-android:1.0.x")
```

## After publish

- JitPack build green for the tag.
- Mintlify [Android guide](https://docs.dashlink.ai/guides/app-dynamic-links/android) install section matches README.
- [`sample/`](sample/) manual deferred test if behaviour changed.

## Template for other SDKs

Mirror this file with registry-specific steps (pub.dev, npm, CocoaPods/SPM, etc.).