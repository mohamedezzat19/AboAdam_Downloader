# AboAdam Downloader private update gateway

This gateway lets the Android app read releases from the private repository without embedding a GitHub token in the APK.

## Deploy as a separate Cloudflare Worker

1. In Cloudflare Dashboard, create a **new Worker** named `aboadam-updates`.
2. Deploy the script from `cloudflare/aboadam-updates.js` to that new Worker.
3. In the new Worker **Settings → Variables and Secrets**, add a secret:
   - Name: `GH_TOKEN`
   - Value: a GitHub fine-grained personal access token restricted to `mohamedezzat19/AboAdam_Downloader`, with **Contents: Read-only** access.
4. Save and deploy the new Worker.

**Important:** Do not replace or edit the existing `aboadam-activation` Worker. It may serve app activation and use the D1 binding `DB`. The update gateway is independent and does not need D1.

Do not put the token in this repository, in the Android app, or in chat. The GitHub token remains only in the Cloudflare Worker secret store.

## Verify

Open these routes using the new Worker URL shown by Cloudflare:

- `/health` — should return status ok.
- `/updates/latest` — should return version, changelog, and a downloadUrl.
- `/updates/download` — should redirect to the private GitHub APK asset.

The repository must have a published GitHub Release containing an APK. A GitHub Actions artifact is temporary and is not a release asset.

## Android app configuration

In AboAdam Downloader settings, save the new Worker base URL (the public `workers.dev` URL or a custom domain) in **إعداد رابط خدمة تحديث التطبيق**. The URL is not a secret.
