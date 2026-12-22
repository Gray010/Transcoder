# Transcoder Stage 1 (Core Conversion) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A working APK that converts any audio or video file to the formats listed in the spec, using smart copy, with the Apple-style single screen.

**Architecture:** Two Gradle modules. `:core` is plain Kotlin/JVM: the format table, ffprobe JSON parsing and the FFmpeg argument builder. It has no Android dependency, so its unit tests run in this container. `:app` is the Android/Compose UI plus a foreground service that runs FFmpegKit. The Android SDK can't be downloaded in this container, so `:app` is built only on GitHub Actions.

**Tech Stack:** Kotlin 2.1.x, AGP 8.9.x, Gradle 8.14.3 (wrapper), Jetpack Compose (BOM), `com.antonkarpenko:ffmpeg-kit-full-gpl:3.0.0` (package `com.antonkarpenko.ffmpegkit`; has libx264, libx265, libvpx, libaom, libmp3lame, libopus, libvorbis, libass), kotlinx-serialization-json in `:core`.

**Spec:** `docs/superpowers/specs/2026-12-22-transcoder-design.md`

## Global Constraints
- Package `com.transcoder.app`. minSdk 29, targetSdk 35, compileSdk 35, `abiFilters += "arm64-v8a"`.
- License GPL-3.0 (`LICENSE` file at the repo root).
- Accent colors: Video `#0A84FF`, Audio `#FF2D55`.
- Output: MediaStore. Video formats go to `Movies/Transcoder`, audio formats to `Music/Transcoder`, GIF to `Pictures/Transcoder`. Never touch the source file.
- Signing secrets: `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`. If they're missing, debug signing is used.
- All user-visible text lives in `app/src/main/res/values/strings.xml`, in plain words with no jargon.
- `settings.gradle.kts` includes `:app` only when `ANDROID_HOME` is set or `local.properties` exists, so `gradle :core:test` runs here without the SDK.
- Before pinning AGP, Kotlin and Compose BOM versions, check that they exist on maven.google.com and Maven Central (`maven-metadata.xml`). Pick the newest stable versions that work with Gradle 8.14.3.
- Local test command: `cd /home/user/transcoder && gradle :core:test`. CI is the only place `:app` is compiled.

## Review Focus
1. **Input with no video stream chosen in Video mode** (e.g. an MP3): the row should show "This file has no video. Switch to Audio." and not crash or produce an empty file. *Test in Task 3: `buildPlan` throws `NoVideoStream`.*
2. **Unknown duration** (live-recorded .ts with no duration in the probe): progress is indeterminate and there's no divide-by-zero. *Test in Task 4: `progressFraction(5000, null) == null`.*
3. **Cancel or failure partway through**: the half-written MediaStore entry is deleted, and the source is untouched. *Task 5 code step plus a manual check on CI-built APK.*
4. **Probe failure** (corrupt or non-media file): `parseProbe` throws `ProbeFailed`, and the row shows the one-line error with Details. *Test in Task 2.*
5. **Several audio tracks plus DVB subtitles in a .ts → MP4**: all audio tracks are kept, DVB is dropped and reported. *Test in Task 3.*

---

### Task 1: Project scaffold and CI

**Files:**
- Create: `settings.gradle.kts`, `build.gradle.kts`, `gradle.properties`, `gradle/wrapper/*` + `gradlew`/`gradlew.bat` (from `gradle wrapper --gradle-version 8.14.3`), `.gitignore`, `LICENSE` (GPL-3.0 text), `core/build.gradle.kts`, `app/build.gradle.kts`, `app/src/main/AndroidManifest.xml`, `app/src/main/java/com/transcoder/app/MainActivity.kt` (Compose `Text("Transcoder")`), `app/src/main/res/values/strings.xml`, `.github/workflows/build.yml`
- Modify: `README.md` (one paragraph on what it is, plus "Download the APK from Releases")

**Interfaces:**
- Produces: modules `:core` (kotlin jvm, JUnit 5, kotlinx-serialization) and `:app` (depends on `project(":core")` and ffmpeg-kit).

- [ ] **Step 1:** Write the Gradle files using the constraints above. `:app` release signing reads the four env vars and falls back to the debug config when `KEYSTORE_BASE64` is empty (the workflow decodes it to `app/release.jks`).
- [ ] **Step 2:** Run `gradle :core:test` locally. Expected: BUILD SUCCESSFUL (no tests yet).
- [ ] **Step 3:** Write `build.yml`. It triggers on push, PR and `v*` tags. It runs on ubuntu-latest with JDK 17 and `android-actions/setup-android`, runs `./gradlew :core:test :app:assembleRelease`, and uploads `app/build/outputs/apk/release/*.apk` as an artifact. On `v*` tags it creates a GitHub Release with the APK attached (`softprops/action-gh-release`), with `permissions: contents: write`.
- [ ] **Step 4:** Commit: `git commit -m "Scaffold project and CI"`

### Task 2: Probe parsing (`:core`)

**Files:**
- Create: `core/src/main/kotlin/com/transcoder/core/Probe.kt`
- Test: `core/src/test/kotlin/com/transcoder/core/ProbeTest.kt` (fixture JSON strings inline)

**Interfaces:**
- Produces:
  - `enum class StreamType { VIDEO, AUDIO, SUBTITLE, DATA }`
  - `data class StreamInfo(val index: Int, val type: StreamType, val codec: String, val pixFmt: String? = null, val attachedPic: Boolean = false)`
  - `data class ProbeResult(val durationMs: Long?, val streams: List<StreamInfo>)`
  - `class ProbeFailed(msg: String) : Exception(msg)`
  - `fun parseProbe(json: String): ProbeResult`. The input is `ffprobe -v quiet -print_format json -show_streams -show_format`. Duration comes from `format.duration` (seconds string) and is null if missing or "N/A". `codec_type` "attachment" maps to DATA. `disposition.attached_pic == 1` sets `attachedPic`.

- [ ] **Step 1:** Write the tests:
  - `ts with h264, two mp2 tracks, dvb_subtitle` → 4 streams with the right types and codecs, and `durationMs == 2_460_500` for `"2460.500000"`.
  - Missing `format.duration` → `durationMs == null`.
  - `"{}"` or empty `streams` → throws `ProbeFailed`.
  - Invalid JSON → throws `ProbeFailed`.
- [ ] **Step 2:** `gradle :core:test`. Expected: FAIL (unresolved `parseProbe`).
- [ ] **Step 3:** Implement with kotlinx-serialization `Json.parseToJsonElement`.
- [ ] **Step 4:** `gradle :core:test`. Expected: PASS.
- [ ] **Step 5:** Commit: `git commit -m "Parse ffprobe output"`

### Task 3: Formats and smart-copy plan builder (`:core`)

**Files:**
- Create: `core/src/main/kotlin/com/transcoder/core/Formats.kt`, `core/src/main/kotlin/com/transcoder/core/PlanBuilder.kt`
- Test: `core/src/test/kotlin/com/transcoder/core/PlanBuilderTest.kt`

**Interfaces:**
- Consumes: `ProbeResult`, `StreamInfo`, `StreamType` (Task 2).
- Produces:
  - `enum class Mode { VIDEO, AUDIO }`
  - `enum class OutputFormat(val ext: String, val mime: String, val mode: Mode, val collection: Collection)`, with `enum class Collection { MOVIES, MUSIC, PICTURES }`. Entries:
    - `MP4, MKV, MOV, WEBM, AVI, TS, FLV, THREE_GP("3gp"), GIF` (mode VIDEO; GIF → PICTURES)
    - `MP3, M4A_AAC("m4a"), FLAC, WAV, OGG, OPUS, M4A_ALAC("m4a"), AIFF` (mode AUDIO, MUSIC)
  - `data class ConversionPlan(val args: List<String>, val dropped: List<StreamInfo>, val reencodes: Boolean)`
  - `class NoVideoStream : Exception()`, `class NoAudioStream : Exception()`
  - `fun buildPlan(input: String, output: String, probe: ProbeResult, format: OutputFormat): ConversionPlan`. `args` excludes the binary name and starts with `-y`.

**Rules (copied from the spec; the copy-sets are the compatibility table):**

| Format | Copy video if codec ∈ | else encode | Copy audio if ∈ | else encode | Subtitles |
|---|---|---|---|---|---|
| MP4, MOV, 3GP | h264 *and* pixFmt ∈ {yuv420p, yuvj420p, null} | `libx264 -crf 23 -preset veryfast -pix_fmt yuv420p` | aac, mp3 | `aac -b:a 192k` | text (subrip, ass, mov_text, webvtt) → `mov_text`; others dropped |
| MKV | any | — | any | — | all copied |
| WEBM | vp8, vp9, av1 | `libvpx-vp9 -crf 32 -b:v 0 -row-mt 1` | opus, vorbis | `libopus -b:a 128k` | text → `webvtt`; others dropped |
| AVI | mpeg4, h264, mjpeg | `mpeg4 -q:v 3` | mp3, ac3 | `libmp3lame -q:a 2` | dropped |
| FLV | h264 | libx264 (as MP4) | aac, mp3 | aac 192k | dropped |
| TS | h264, hevc, mpeg2video | libx264 (as MP4) | aac, mp3, mp2, ac3 | aac 192k | dvb_subtitle, dvb_teletext copied; others dropped |
| GIF | — | `-filter_complex "[0:v:0]fps=12,scale=480:-1:flags=lanczos,split[a][b];[a]palettegen[p];[b][p]paletteuse" -an` | — | — | dropped |
| MP3 | — | `-vn` | mp3 | `libmp3lame -q:a 2` | — |
| M4A_AAC | — | `-vn` | aac | `aac -b:a 192k` | — |
| FLAC / WAV / AIFF | — | `-vn` | flac / pcm_s16le / pcm_s16be | `flac` / `pcm_s16le` / `pcm_s16be` | — |
| OGG / OPUS | — | `-vn` | vorbis / opus | `libvorbis -q:a 6` / `libopus -b:a 128k` | — |
| M4A_ALAC | — | `-vn` | alac | `alac` | — |

- Map streams explicitly with `-map 0:<index>`. Video formats map every non-attached-pic video stream and every audio stream. Audio formats map only the first audio stream. Data streams and attached pictures are dropped and **not** reported in `dropped` (only subtitles are reported).
- Per-stream codec flags: `-c:v:N` / `-c:a:N` / `-c:s:N`, where N is the output-relative index.
- MP4/MOV/3GP add `-movflags +faststart`.
- Video format with no video stream → `NoVideoStream`. Audio format with no audio stream → `NoAudioStream`. A video format with video but no audio is fine.
- `reencodes` = any stream encoded rather than copied (GIF is always true).

- [ ] **Step 1:** Write the tests:
  - `ts h264 yuv420p + mp2 + mp2 + dvb_subtitle → MP4`: args contain `-map 0:0 -map 0:1 -map 0:2`, `-c:v:0 copy`, `-c:a:0 aac -b:a:0 192k`, `-c:a:1 aac`, `-movflags +faststart`; `dropped` = the dvb stream; `reencodes == true`.
  - `h264 + aac → MP4`: everything is `copy`; `reencodes == false`.
  - `h264 yuv420p10le → MP4`: video is `libx264` with `-pix_fmt yuv420p`.
  - `hevc → MP4`: video is `libx264`.
  - `anything → MKV`: every mapped stream is `copy`, including subtitles; `dropped` is empty.
  - `mp3-only input → MP4`: throws `NoVideoStream`.
  - `video-only input → MP3`: throws `NoAudioStream`.
  - `video file → MP3`: args contain `-vn`, map only the first audio stream, `libmp3lame -q:a 2`.
  - `flac → FLAC`: audio is `copy`.
  - `→ GIF`: args contain `palettegen` and `-an`.
  - `subrip subtitle → MP4`: `-c:s:0 mov_text`.
- [ ] **Step 2:** `gradle :core:test`. Expected: FAIL.
- [ ] **Step 3:** Implement. Keep the table as data (copy-sets and encode args per format), not as `when` branches spread through the code.
- [ ] **Step 4:** `gradle :core:test`. Expected: PASS.
- [ ] **Step 5:** Commit: `git commit -m "Add format table and smart-copy plan builder"`

### Task 4: Progress math (`:core`)

**Files:**
- Create: `core/src/main/kotlin/com/transcoder/core/Progress.kt`
- Test: `core/src/test/kotlin/com/transcoder/core/ProgressTest.kt`

**Interfaces:**
- Produces:
  - `fun progressFraction(timeMs: Long, durationMs: Long?): Float?`: null when the duration is null or ≤ 0; clamped to 0f..1f.
  - `fun remainingMs(fraction: Float?, elapsedMs: Long): Long?`: null when the fraction is null or < 0.01.

- [ ] **Step 1:** Tests: `progressFraction(5000, 10000) == 0.5f`; `(5000, null) == null`; `(5000, 0) == null`; `(20000, 10000) == 1f`; `remainingMs(0.25f, 1000) == 3000L`; `remainingMs(0.001f, 1000) == null`.
- [ ] **Step 2:** Run. Expected: FAIL. **Step 3:** Implement. **Step 4:** Run. Expected: PASS.
- [ ] **Step 5:** Commit: `git commit -m "Add progress math"`

### Task 5: Conversion service (`:app`)

**Files:**
- Create: `app/src/main/java/com/transcoder/app/ConversionService.kt`, `app/src/main/java/com/transcoder/app/Job.kt`
- Modify: `AndroidManifest.xml` (service with `foregroundServiceType="dataSync"`, permissions `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_DATA_SYNC`, `POST_NOTIFICATIONS`)

**Interfaces:**
- Consumes: `parseProbe`, `buildPlan`, `progressFraction`, `remainingMs`, `OutputFormat`, `NoVideoStream`, `NoAudioStream`, `ProbeFailed`.
- Produces:
  - `data class Job(val id: Long, val source: Uri, val name: String, val sizeBytes: Long?, val durationMs: Long? = null, val format: OutputFormat, val state: JobState)` (`durationMs` is filled in after probing)`
  - `sealed interface JobState { Queued; Probing; Running(fraction: Float?, remainingMs: Long?); Done(output: Uri, dropped: List<StreamInfo>); Failed(messageRes: Int, log: String); Cancelled }`
  - `object JobQueue { val jobs: StateFlow<List<Job>>; fun enqueue(ctx: Context, items: List<Pair<Uri, OutputFormat>>); fun cancel(id: Long) }`. Enqueue starts `ConversionService`.

- [ ] **Step 1:** Implement the service to run jobs one at a time:
  1. Probe with `FFprobeKit.executeWithArguments(arrayOf("-v","quiet","-print_format","json","-show_streams","-show_format", FFmpegKitConfig.getSafParameterForRead(ctx, uri)))`, then `parseProbe(session.output)`.
  2. Insert a MediaStore row: collection by `format.collection` (Video / Audio / Images `EXTERNAL_CONTENT_URI`), `DISPLAY_NAME = "<base>.<ext>"` (MediaStore adds " (1)" on clash), `MIME_TYPE`, `RELATIVE_PATH = "<Movies|Music|Pictures>/Transcoder"`, `IS_PENDING = 1`.
  3. Run `FFmpegKit.executeWithArgumentsAsync(plan.args)` with output `FFmpegKitConfig.getSafParameter(ctx, outUri, "rw")`. The statistics callback updates `Running`.
  4. On success, set `IS_PENDING = 0` and the state to `Done`. On failure or cancel (`FFmpegKit.cancel(sessionId)`), **delete the MediaStore row** and set `Failed`/`Cancelled`. Exceptions map to string resources: `NoVideoStream` → `err_no_video`, `NoAudioStream` → `err_no_audio`, `ProbeFailed` → `err_unreadable`, any other failure → `err_failed`.
  - The notification shows "Converting <name> · N%". Stop the foreground service when the queue is empty.
- [ ] **Step 2:** Push and check CI: `gh run watch` on the branch. Expected: green.
- [ ] **Step 3:** Commit: `git commit -m "Add conversion service"`

### Task 6: Apple-style UI (`:app`)

**Files:**
- Create: `app/src/main/java/com/transcoder/app/ui/Theme.kt`, `ui/SegmentedControl.kt`, `ui/GroupedCard.kt`, `ui/FormatList.kt`, `ui/FileRow.kt`, `ui/MainScreen.kt`, `MainViewModel.kt`
- Modify: `MainActivity.kt`, `strings.xml`

**Interfaces:**
- Consumes: `JobQueue`, `Job`, `JobState`, `OutputFormat`, `Mode`.

- [ ] **Step 1:** Implement to match the spec's UI section:
  - Large title "Transcoder" (34sp bold, −0.4sp tracking). Segmented control **Video | Audio**. The accent animates between `#0A84FF` and `#FF2D55` with `animateColorAsState(spring(dampingRatio = 1f))`.
  - Grouped inset cards: 10dp corner radius, `#F2F2F7` / `#000000` page background, `#FFFFFF` / `#1C1C1E` card background in light/dark, 0.5dp separators inset 16dp. Card 1 is the files (tap opens `OpenMultipleDocuments` with `video/*` or `audio/*`, plus `*/*` for .ts files with no MIME type). Card 2 is the format list for the current mode: a checkmark in the accent color on the selected row, a subtitle on MP4 ("Plays anywhere") and MKV ("Keeps everything"), and a one-line plain hint on every format.
  - Full-width 50dp-tall Convert button in the accent color, 12dp radius, scaling to 0.97 while pressed. It's disabled when no files are chosen.
  - File rows show name, size and duration. While running: `LinearProgressIndicator` (indeterminate when the fraction is null), "N% · about M min left", and Cancel. When done: a checkmark plus **Open** (ACTION_VIEW) and **Share** (ACTION_SEND), and "Subtitles dropped. Choose MKV to keep them." when `dropped` isn't empty. When failed: a one-line message plus a **Details** dialog with the log.
  - Ask for POST_NOTIFICATIONS on first Convert (API 33+).
  - Respect reduced motion: when `Settings.Global.ANIMATOR_DURATION_SCALE == 0`, use `snap()`.
- [ ] **Step 2:** Push and check CI is green. Download the artifact and check the APK size: `gh run download -n <artifact>`; expected under 40 MB.
- [ ] **Step 3:** Commit: `git commit -m "Add Apple-style main screen"`

### Task 7: Signing key and release

- [ ] **Step 1:** Generate `release.jks` in the scratchpad with `keytool` (RSA 4096, 10000 days, alias `transcoder`, random password). Set the four secrets with `gh secret set -R Gray010/transcoder`. If `gh` is refused, hand the user the exact steps instead. Never commit the keystore or print the password in chat. Save the keystore and password under `/home/user/transcoder-signing/` (outside the repo, gitignored) and tell the user to back it up.
- [ ] **Step 2:** Push, merge into `main` (after the user's OK), tag `v0.1.0`. Expected: a Release with the signed APK attached.
