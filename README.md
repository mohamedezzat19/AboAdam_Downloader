# M Cast

Independent Android application reconstructed from the supplied APK reference.

- App display name: **M Cast**
- Repository: **M-Cast**
- Android application ID: `com.mcast.app` (new, independent identity)
- Reference APK: supplied separately as `base.apk`

## Current status

This is a clean Android project scaffold. It is **not yet a complete decompiled or functionally reconstructed clone** of the reference APK.

## Recovery plan

1. Decode the APK manifest and resources.
2. Decompile DEX and inventory classes/methods.
3. Map share intents, extraction/casting and local HTTP server behavior.
4. Reimplement and test each feature in this independent app.
5. Configure GitHub Actions and verify APK builds.

## Build

Open with Android Studio and build the `app` module. Android Gradle Plugin 8.2.2 is configured.
