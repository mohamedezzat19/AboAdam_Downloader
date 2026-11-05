# M Cast — APK Reference Analysis (initial)

## Confirmed reference
The uploaded `reference/base.apk` is accepted as the user's intended original/reference APK. Its internal app label is `Abo Ezzat Share`, package `com.aboezzat.share`; this is not a reason to reject it because the user confirmed it is the correct reference.

## APK facts extracted by JADX
- Original package: `com.aboezzat.share`
- Label: `Abo Ezzat Share`
- minSdk: 21
- targetSdk: 34
- Main launcher: `MainActivity`
- Share-sheet receiver: `ShareActivity` (`ACTION_SEND`, `text/plain`)
- In-app browser: `BrowserActivity` (HTTP/HTTPS VIEW intents)
- Screen-capture foreground service: `ScreenCaptureService`
- Android app code recovered under `sources/com/aboezzat/share/`
- JADX produced partial output with method errors (exit code 3); GitHub Actions was adjusted to preserve/upload the partial output. Artifact upload succeeded.

## Main features visible in recovered source
- Share-sheet URL intake and direct casting (`ShareActivity`)
- WebView-based media sniffing / URL capture and fallback browser handling
- TikTok URL extraction via Tikwm API, then WebView sniff fallback
- Receiver connection uses HTTP port 8081
- UDP discovery/control uses port 8888
- Main app includes media casting, local media server (NanoHTTPD), playlist/slideshow queue (5-second image interval), screen mirroring via MediaProjection, remote control/notification, device discovery, IPTV URL entry, bookmarks/history/download access
- Browser includes tabs, WebView, captured-media list, ad-domain blocking, receiver discovery, casting/sniffing controls

## Important engineering caveat
JADX output is not a clean source project. Decompiled code includes synthetic lambda references and resource class `C0528R`; it may need repair before compiling. Resource XMLs are present in the extracted output, but dependency/resource IDs must be reconciled with the new Android project.

## M Cast isolation requirements
- App display name: `M Cast`
- Application ID: `com.mcast.app`
- Keep independent from all AboEzzat packages.
- Do not change AboEzzat Share New, old Share/Cast, or Receiver repositories.
- Before claiming a full reconstruction, build the APK in GitHub Actions and verify app package, manifest, and core activity/service wiring.

## Current status
- Reference APK uploaded and verified.
- JADX decompilation artifact successfully uploaded by workflow run.
- This is analysis/recovery, not yet a successful full app port or final APK.
