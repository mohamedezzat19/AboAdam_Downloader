# AboAdam Downloader private update gateway

This gateway lets the Android app read releases from the private repository without embedding a GitHub token in the APK.

## Deploy to the existing Cloudflare Worker

1. Open the existing Worker named `aboadam-activation` in Cloudflare.
2. Replace its script with `cloudflare/aboadam-activation-updates.js` and deploy. Keep the existing Worker name; do not create a duplicate Worker.
3. In Worker **Settings → Variables and Secrets**, add a secret:
   - Name: `GH_TOKEN`
   - Value: a GitHub fine-grained personal access token restricted to this repository, with **Contents: Read-only** access.
4. Save and deploy the Worker again.

Do not put the token in this repository, in the Android app, or in chat. The existing D1 binding `DB` is not used by this update gateway; the script does not read or modify the activation database.

## Verify

Open these routes using the Worker URL shown by Cloudflare:

- `/health` — should return status ok.
- `/updates/latest` — should return version, changelog, and a downloadUrl.
- `/updates/download` — should redirect to the private GitHub APK asset.

The repository must have a published GitHub Release containing an APK. A GitHub Actions artifact is temporary and is not a release asset.

## Android app configuration

The app must be configured with the deployed Worker base URL (the public `workers.dev` URL or a custom domain). This URL is not a secret. The GitHub token remains only in the Cloudflare Worker secret store.
