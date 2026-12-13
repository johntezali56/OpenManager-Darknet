# IzzyOnDroid inclusion request (draft)

To be opened at https://gitlab.com/IzzyOnDroid/repo/-/issues with the "App inclusion" template.

---

**App name:** OpenManager
**Package:** `com.y.om`
**Source code:** https://github.com/uamo11/OpenManager
**License:** GPL-3.0-or-later
**APK source:** GitHub releases, asset `OpenManager-vX.Y.Z-release.apk` (one APK, armeabi-v7a + arm64-v8a)
**Current version:** 3.5.8 (217)
**Metadata:** Fastlane, in `fastlane/metadata/android` (en-US, es-ES, zh-CN; changelogs per versionCode)

**Description:** dual-panel file manager with a reverse engineering toolkit: archives (browse, extract,
create, edit inside ZIP/APK), FTP/SFTP/SMB/WebDAV, APK info/sign/AntiSplit, DEX/Smali, ARSC/AXML and
hex editors, JADX decompiler, terminal, app manager, encrypted vault. Works with root or Shizuku.

**Checks done by the author:**
- No Google Play Services, Firebase, analytics, crash reporting or ads (all dependencies from Maven
  Central, Google's Maven for AndroidX and JitPack for dav4jvm).
- `dependenciesInfo { includeInApk = false }`: no Google dependency metadata block in the APK.
- The APK is signed with a single release key, the same for every release.
- Native code built from source in the build (C/C++ via CMake, Rust crates in `native/` via cargo).

**Anti-features to declare:**
- None expected. Network access (INTERNET) is only used for the servers the user adds.

**Permissions worth explaining:**
- `MANAGE_EXTERNAL_STORAGE`: it is a file manager.
- `QUERY_ALL_PACKAGES`: app manager, APK tools, debloater.
- `REQUEST_INSTALL_PACKAGES`: installing APKs the user opens.
