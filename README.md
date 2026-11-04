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

## Decompiling the supplied reference APK

The reference APK is not committed to this repository yet. To run JADX through GitHub Actions:

1. In the repository, create the folder `reference`.
2. Upload the supplied APK as `reference/base.apk` (keep it private; this repository is private).
3. Open **Actions → Decompile Reference APK** and run the workflow, or push the APK file.
4. Download the workflow artifact named `M-Cast-reference-decompiled`.

The workflow downloads the latest JADX release during the run. Decompiled output is an analysis reference, not a ready-to-build Android project. The app must still be reconstructed and tested in the independent `com.mcast.app` package.

Workflow: [Decompile Reference APK](.github/workflows/decompile-reference.yml)
