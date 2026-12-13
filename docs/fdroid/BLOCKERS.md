# F-Droid / IzzyOnDroid / Obtainium: status and blockers (3.5.8)

## Done in the repository
- Fastlane metadata is OpenManager's (it was still Material Files'): title, short and full
  description in en-US, es-ES and zh-CN; `changelogs/<versionCode>.txt` for every OM release
  (41–217, under 500 characters each); phone screenshots, feature graphic, TV banner and icon.
- `dependenciesInfo { includeInApk = false; includeInBundle = false }` in `app/build.gradle`.
- An unused prebuilt ELF without source (`app/src/main/assets/shguard`) removed.
- No GMS, Firebase, analytics, crash reporters or ads in the dependency tree.
- Obtainium badge in README.md, README_en.md and README_zh-CN.md.
- Drafts: `docs/fdroid/IZZYONDROID_REQUEST.md` and `docs/fdroid/com.y.om.yml` (fdroiddata).

## Obtainium
No blocker: it reads the GitHub releases. The release asset name contains "release", so users can
filter it with the APK regex `release\.apk$` (the debug APK is published next to it).

## IzzyOnDroid (needs the owner)
IzzyOnDroid takes the APK from GitHub releases, so the prebuilt libraries below are not a hard
blocker there, but its scanner reports them and the request should mention them:
1. `app/libs/APKEditor-1.4.8.jar` (REAndroid/APKEditor, Apache-2.0): prebuilt jar, not on Maven.
2. `app/libs/mina-core-2.1.3-sanitized.jar`: Apache MINA 2.1.3 with the serialization package
   removed (CVE-2024-52046). Modified prebuilt jar.
3. `app/src/main/jni/dav1d/*/libdav1d.a`: dav1d 1.5.5 (BSD-2-Clause) built with
   `tools/build-dav1d.sh`. Prebuilt static libraries.
4. Opening the request at gitlab.com/IzzyOnDroid/repo needs a GitLab account: the owner has to do it.
5. The debug APK is attached to every release: IzzyOnDroid must be told to take only
   `OpenManager-vX.Y.Z-release.apk`.

## F-Droid (main repository): external blockers
1. **Prebuilt binaries:** the three items above must be built from source in the recipe
   (srclibs + prebuild) or replaced; F-Droid rejects them as they are. The recipe has TODOs for them.
2. **Rust toolchain:** four crates (`native/om-*`) are built by Gradle with cargo/rustup. The
   recipe must install rustup and the Android targets; crates come from crates.io (`--locked`).
3. **NDK 30.0.16248370** and **AGP 9.4.1** must be available on the F-Droid build server.
4. **Reproducible build** (optional but recommended): to keep the author's signature, F-Droid needs
   the release APK to be reproducible byte for byte from the tag; not verified yet.
5. **JitPack** (`com.github.bitfireAT:dav4jvm` by commit) is accepted by F-Droid but discouraged.
6. **Credits:** `res/raw/licenses.xml` lists Material Files' libraries but not dav1d, APKEditor,
   JADX, smali, sora-editor, Bouncy Castle, Guava or Media3; reviewers may ask for them.
7. The merge request to gitlab.com/fdroid/fdroiddata needs a GitLab account: the owner has to do it.
