# Maven Central setup (`ai.dashlink`)

One-time checklist for Sonatype Central Portal. CI is already wired ([`.github/workflows/maven-central.yml`](../.github/workflows/maven-central.yml)).

## 1. Sonatype account

1. Open [central.sonatype.com](https://central.sonatype.com) → **Sign In**.
2. Prefer **Continue with GitHub** (`Dashlink-ai` org admin) or an `@dashlink.ai` email you control.
3. Complete email verification if prompted.

## 2. Namespace `ai.dashlink` (DNS)

Coordinates in this repo use **`ai.dashlink`** → you must own **`dashlink.ai`**.

1. In the portal: profile menu → **View Namespaces** → **Add Namespace** → enter `ai.dashlink`.
2. Copy the **Verification Key** Sonatype shows.
3. In your DNS (Cloudflare / registrar) for **`dashlink.ai`**, add a **TXT** record:
   - **Host:** `@` (apex), not `ai.dashlink.ai`
   - **Value:** the verification key (exact string from Sonatype)
4. Wait for DNS to propagate (often 5–15 minutes).
5. In the portal: **Verify Namespace** → **Confirm** (only after TXT is live).
6. After status is **Verified**, you may remove the TXT record.

Docs: [Register a namespace](https://central.sonatype.org/register/namespace/).

### Alternative (no DNS): `io.github.Dashlink-ai`

Sonatype can auto-verify GitHub org users to `io.github.Dashlink-ai`, but that **changes** `GROUP` / docs / consumer coordinates. Stay on `ai.dashlink` unless you explicitly migrate.

## 3. Publishing token (Gradle / GitHub Actions)

1. In Central Portal: **Account** → **User Token** (or **Generate token**).
2. Copy **username** and **password** (token pair). This is **not** your login password.
3. Add GitHub repo secrets on **Dashlink-ai/dashlink-android**:
   - `OSSRH_USERNAME` → token username
   - `OSSRH_PASSWORD` → token password

## 4. GPG signing key

Maven Central requires signed artifacts.

```bash
gpg --full-generate-key
# RSA, 4096, name: Dashlink Engineering, email: engineering@dashlink.ai
gpg --list-secret-keys --keyid-format long
gpg --armor --export-secret-keys YOUR_KEY_ID   # for SIGNING_KEY secret
gpg --armor --export YOUR_KEY_ID             # upload public key to keyserver
gpg --keyserver keys.openpgp.org --send-keys YOUR_KEY_ID
```

GitHub secrets:

- `SIGNING_KEY_ID` — short key id (e.g. `0x63BA1CA1` or `63BA1CA1`; not the full fingerprint)

When triggering **Actions → Maven Central**, run `gh auth switch -u engineering-dashlink` first so the workflow is not attributed to a personal GitHub account.
- `SIGNING_PASSWORD` — passphrase
- `SIGNING_KEY` — full armored **private** key block

## 5. Publish `1.0.2`

1. **Actions → Maven Central → Run workflow** on tag `1.0.2`, or re-push the tag.
2. Portal → **Deployments** — wait until release completes.
3. Search [central.sonatype.com](https://central.sonatype.com) for `ai.dashlink:dashlink-android:1.0.2`.

## 6. After publish

- README / Mintlify: Maven Central as primary install; JitPack as optional fallback if desired.
- Upload the **public** GPG key to Sonatype if the portal asks for signing key registration.