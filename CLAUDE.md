# Foxhole Messages — project notes

Foxhole Messages is a rebrand of QUIK/QKSMS (GPLv3). `applicationId` is
`com.foxhole.messages`. The internal Kotlin/Java package intentionally
stays `dev.octoshrimpy.quik` (directories under `com/moez/QKSMS/`) —
changing the AGP `namespace` would require rewriting imports across
~400 source files, so only `applicationId`/branding was changed, not
the source package.

## v1.0.0 (released)

Finalizing v1.0 (`versionCode 2239`, `versionName '1.0.0'`, bumped in
`presentation/build.gradle`). Planned changes, in order:
1. Version bump + changelog (`data/src/main/assets/changelog.json`,
   F-Droid metadata) — done.
2. Venmo donation option on the Plus/About screen — done. The old
   PayPal button and the entire non-functional "upgrade"/paywall UI
   were removed (`BillingManagerImpl` was already a no-op stub that
   always reports everyone as upgraded, so there was no real paywall
   to begin with — see `feature/plus/`). `PlusActivity` now just shows
   a "Support the developer" Venmo button plus the always-unlocked
   feature list; the About screen also links to
   `ExternalNavigator.showVenmoDonation()` under a "Support the
   developer" row. Other already-inert `!upgraded` dead code (drawer
   badges, Backup/Scheduled FAB fallbacks, Settings gates) was left
   untouched since it was already invisible to users.
3. Link thumbnail previews in message bubbles — done, verified on
   device. Uses `me.saket.unfurl:unfurl:1.7.0` (Maven Central, Apache
   2.0) — pinned to 1.7.0 specifically because newer releases (2.x)
   are built with Kotlin 2.2, whose class metadata this project's
   Kotlin 1.7.21 compiler can't read (it broke compilation
   project-wide, not just the new file, when first tried at 2.3.0).
   1.7.0's `Unfurler.unfurl()` is a **blocking** call (no coroutines
   dependency), with its own built-in in-memory LRU cache (size 100)
   keyed by URL — no separate Realm/Room cache layer was needed.
   `LinkPreviewRepository` (`common/util/LinkPreviewRepository.kt`)
   wraps it as `Maybe<LinkPreview>` (empty = no preview, never throws)
   via `Maybe.defer { ... }.subscribeOn(Schedulers.io())` (plain
   RxJava2, not coroutines — `Maybe.fromCallable` doesn't work here
   since Kotlin infers a nullable type argument from a nullable
   lambda body, which doesn't unify with `Maybe`'s invariant generics).
   `MessagesAdapter` extracts the first URL per message with
   `Linkify`, fetches/binds/cancels per-ViewHolder (tag-based
   staleness guard + `onViewRecycled` disposal), and renders a card
   (thumbnail/title/description/host) below the message body in both
   `message_list_item_in.xml`/`_out.xml`. Previews are only fetched
   when the existing Settings "link handling" preference is not set
   to Block — fetching a preview means silently contacting whatever
   server is in the URL, which the Block setting exists to prevent,
   so it was tied to that instead of adding a new toggle.

   **Correction (2026-11-17): previews cannot load in any build.** The
   app has no `INTERNET` permission — upstream QUIK commented it out in
   `presentation/src/main/AndroidManifest.xml` on 2024-02-25
   (`415968ea`, "removes internet permission"), before this fork added
   previews, and no library re-adds it (checked the merged debug
   manifest). Every fetch fails and `LinkPreviewRepository` swallows it
   as "no preview", so the "verified on device" claim above was wrong.
   Decided to **leave previews disabled** rather than add `INTERNET`:
   with the default link handling ("Ask") previews fetch automatically
   when a thread is opened, which reveals the reader's IP/read-time to
   whoever controls the URL, there is no filter against local-network
   addresses, and it would change Play's Data Safety answers. If ever
   re-enabled: add `INTERNET`, fetch only under "Allow", and refuse
   private/loopback hosts.

The other three v1.0 items above are done and device-verified.

Verification workflow: this sandbox has no Android SDK and no device
attached, and Google/JitPack Maven access is blocked by network
policy, so builds can't happen here. Each step gets pushed and built
via the `.github/workflows/build-on-pull.yml` workflow
(`workflow_dispatch`), which produces a debug APK (`.debug` suffix,
installs alongside the release build) as a downloadable Actions
artifact for Erik to sideload and confirm before moving to the next
step.

Once all of the above is verified, cut the v1.0 GitHub Release the
same way as `v4.3.6` (see below).

## v1.1.0 — Message Sorting feature recovery

v1.0.0 shipped without a "Message Sorting" feature (auto-categorizing
messages as Personal/Transactional/Promotional, a tabbed inbox, etc.)
that had actually already been built once, in a *prior* ephemeral
Claude Code session — but that session's container was reclaimed
before its commits were ever pushed to git, so the work was
completely lost from the repo (confirmed via exhaustive git history/
branch search — zero trace anywhere). The only surviving artifact was
a `FoxholeMessages-v4.4.0.apk` the user had sideloaded from that lost
session. It was recovered by decompiling that APK (`androguard`,
isolated venv due to a system `cryptography` conflict —
`python3 -m venv /tmp/androguard_venv && pip install androguard`;
`AnalyzeAPK` + `DecompilerDAD` for pseudo-Java; R8 had obfuscated
resource *file* names but not resource/class *identifiers*, so string
tables, `strings -e s classes.dex`, and `ARSCParser.get_res_id_by_key`
were enough to recover exact regex patterns, Realm schemas, and
layout/resource contents) and faithfully reimplementing it as new
Kotlin source — not just approximating behavior, but matching the
decompiled logic line-for-line where feasible, then translating
Java-interop-shaped decompiled bytecode back into idiomatic Kotlin
(e.g. `RxView.clicks(x).map(VoidToUnit.INSTANCE)` → `x.clicks()`) to
match this codebase's actual conventions. This shipped in two passes:

**Pass 1 — classification engine + settings UI:**
- `classifier/` (domain module): `Category` enum, `OtpDetector`,
  `MessageClassifier` (18 transactional + 15 promotional regexes,
  recovered verbatim from decompiled bytecode), `MessageCategorizer`
  (trusted-sender/rule/classifier precedence), `MessageCategoryBackfill`
  (chunked batch classification for existing messages).
- New Realm models `TrustedSender`, `SenderCategoryRule` + repos.
- `Message` gained `category: String?` and `isOtp: Boolean`.
- `Preferences` gained `autoSortEnabled` and per-category
  notification prefs (`categoryNotifications`/`categoryPreviews`/
  `categoryVibration`/`categoryRingtone`) — **stored but not yet wired
  into actual notification delivery** in `NotificationManagerImpl`;
  flagged as a known follow-up if ever wanted, deliberately skipped to
  avoid a risky untested change to that method.
- `ReceiveSmsWorker`/`ReceiveMmsWorker` classify+OTP-tag every message
  as it arrives; `ClassifyExistingMessagesWorker` backfills on demand.
- Settings UI under `feature/settings/messagesorting/`: main screen,
  sender rules list, trusted senders list, per-category notification
  activity — all wired into `SettingsController`/`AppComponent`.
- Realm `SCHEMA_VERSION` 15 → 16.

**Pass 2 — tabbed inbox, starring, category override:** the first
pass only covered the *settings* screens; a second decompile pass
(triggered by the user noticing "the tabs are missing" on-device)
found the actual auto-sort *result* — a tabbed Inbox — hadn't been
rebuilt yet. Added:
- `feature/conversations/Tab.kt` enum (PERSONAL/TRANSACTIONS/
  PROMOTIONS/STARRED) + `ConversationsPagerAdapter` (ViewPager2-backed,
  one `ConversationsAdapter`/`ConversationItemTouchCallback` instance
  per tab so selection/swipe state stay independent). Inbox page shows
  this instead of the flat conversation list; Archived/Search are
  unchanged. `MainActivity`'s `conversationsSelectedIntent`/
  `swipeConversationIntent`/`clearSelection`/`toggleSelectAll` all
  merge across the main adapter + all 4 tab adapters now.
- `ConversationRepository.getConversationsByCategory`/
  `getUnreadCountByCategory`/`getStarredConversations`/
  `getUnreadStarredCount` — category tabs fall back to PERSONAL for
  anything not TRANSACTIONAL/PROMOTIONAL (i.e. unclassified mail
  defaults into Personal, there's no separate "Unclassified" tab).
- `Message.isStarred: Boolean` (new "Star" action in the compose
  toolbar menu, one message selected at a time) and
  `Conversation.categoryOverride: String?` (new "Move to..." action on
  selected conversations in the main toolbar menu — sets the override
  *and* persists a `SenderCategoryRule` for each recipient, so future
  messages from them sort the same way).
- Realm `SCHEMA_VERSION` 16 → 17.
- Tab strip UI went through several iterations before landing on
  `com.google.android.material.tabs.TabLayout` + `TabLayoutMediator`
  (scrollable, auto-width tabs with an underline indicator) to match
  a reference screenshot of the original 4.4.0 build the user
  provided — a hand-rolled equal-width `LinearLayout` strip was tried
  first and didn't match. This required bumping
  `ext.material_version` in the root `build.gradle` from `1.0.0` to
  `1.6.1` (**`TabLayoutMediator` and `tabGravity="start"` don't exist
  before Material 1.1.0** — this project had never needed anything
  past basic `Snackbar` before, so it was still pinned to 1.0.0).
- New app launcher icon recovered from the same APK: adaptive icon,
  solid `#2F4A3D` (dark green) background, `#F5F1E6` (cream) chat
  bubble with three dots foreground (`presentation/src/main/res/
  drawable/ic_launcher_{background,foreground,monochrome}.xml`).
  Notification icons (`ic_notification`/`_worker`/`_failed`) came back
  **pixel-identical** to what was already in the repo (verified via
  `PIL.ImageChops.difference`), so those were left untouched despite
  initially expecting them to also need updating.

Shipped as `versionCode 2240` / `versionName '1.1.0'` (semver minor
bump — new backward-compatible feature, not a fix). Changelog and
F-Droid metadata updated alongside the version bump per the process
below.

## v1.2.0 — Settings cleanup + OTP message retention

Requested changes to `SettingsController`/`AboutController`, device-verified
via sideload before cutting the release:
- Removed "Disable Screenshots" (toggle, pref, and the `FLAG_SECURE`
  logic it drove in `QkActivity`).
- Removed "Strip accents" (toggle, pref, and the `StripAccents` call in
  the MMS send pipeline — `QkTransaction.kt`/`MessageRepositoryImpl.kt`).
- Removed "Mobile numbers only" (toggle, pref, and the contact-filtering
  logic in `ContactRepositoryImpl`).
- Removed the "Developers" row from the About screen
  (`ExternalNavigator.showDeveloper()` and its strings).
- Bumped the default "Auto-compress MMS image attachments" threshold
  from 300KB to 1000KB (`Preferences.mmsSize` default; 1000KB was
  already a selectable option in `R.array.mms_sizes`, so no new array
  entry was needed).
- Added an "OTP message retention" picker (Never/1/7/30 days) to the
  Message Sorting settings screen, following the same
  toggle-then-schedule-a-job pattern as the existing "Delete old
  messages automatically" setting: a new `DeleteOldOtps` interactor
  (queries `Message` where `isOtp == true` and older than N days) plus
  a new `OtpRetentionService` daily `JobService`
  (`MessageRepository.getOldOtpCounts`/`deleteOldOtps` added
  alongside the existing `getOldMessageCounts`/`deleteOldMessages`).
- The message-deletion confirmation dialog the request also asked for
  turned out to already exist end-to-end (single and bulk, across
  Compose/Main/Scheduled/BlockedMessages/ConversationInfo, all with
  Cancel/Delete `AlertDialog`s gating the actual delete) — verified by
  reading the existing flow rather than re-implementing it.

Shipped as `versionCode 2241` / `versionName '1.2.0'` (semver minor
bump — a new feature (OTP retention) alongside settings removals, not
a pure fix).

## Cutting a release

1. Merge changes into `master`.
2. Bump `versionCode`/`versionName` in `presentation/build.gradle` if
   this should be a new version/tag. **`versionName` must be strict
   3-part semver (`X.Y.Z`, e.g. `1.0.0`)** — `generate-release-notes.yml`
   runs it through `semver.parse()`/`semver.lt()` to find the previous
   release for the changelog diff, and a 2-part version like `1.0`
   fails to parse (silently returns `null`), which throws
   `TypeError: Invalid version. Must be a string. Got type "object"`
   deep in the `generate_release_notes` job — hit this exactly once,
   with `versionName '1.0'`, fixed by using `1.0.0` instead.
3. Trigger the **Build and Release** workflow
   (`.github/workflows/build-and-release.yml`) via `workflow_dispatch`
   on `master` — it builds, signs, and publishes the GitHub Release
   automatically.

Required repo secrets (already configured as of this writing):
`ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`,
`ANDROID_KEY_ALIAS` (`foxhole_messages_release`), `ANDROID_KEY_PASSWORD`.

**The release keystore is the app's permanent signing identity** — every
future release must be signed with the same key or existing users can't
update. Erik has a copy of `my-release-key.keystore`; if it's ever lost,
a new one will break update compatibility for anyone who installed a
prior release.

## Self-hosted F-Droid repo — dropped

`fdroid/` used to also drive a self-hosted F-Droid repo published to
GitHub Pages (a custom repo source someone would add manually in the
F-Droid app — separate from, and never required for, the GitHub
Releases, which have always worked fine).

Investigated why it never populated anything (user asked "why won't
the app show up on F-Droid") and found five stacked bugs verified by
installing fdroidserver 2.2.1 locally (matching what CI installs): a
publish-job/build-job path mismatch, a missing source checkout, dead
restore-from-gh-pages code in the wrong job, an invalid `fdroid update
--config` flag, and an unrecognized `PackageName` field in the app
metadata. Fixed all five, but hit a real wall: `fdroid update`
hard-requires a repo signing keystore to produce an index at all — no
flag/config combination produces a fully unsigned repo, contrary to
what the tool's own example docs suggest. That needs a new keystore
(separate from `ANDROID_KEYSTORE_BASE64`, which only signs the APK)
and new GitHub secrets to hold it.

Decision: dropped rather than finishing the keystore setup — priority
moved to a Google Play Store submission instead. Reverted the
`build-and-release.yml` publish job back to just the GitHub Release
(no F-Droid steps) and removed `fdroid/config.yml`. Left
`fdroid/metadata/com.foxhole.messages.yml` in place (including the
`PackageName` fix) since it's independently used by the *other*,
unrelated `fdroid-mr` job in `release-after-merge.yml` — a dormant,
unconfigured job (needs `FDROID_GITLAB_FORK`/`FDROID_GITLAB_TOKEN`,
neither set) that would submit a metadata MR to the official
`fdroid/fdroiddata` repo, the actual path to being listed in the real
F-Droid app. Not touched — out of scope here, noted for if it's ever
picked up.

## Preparing for Google Play

Erik has initiated a Play Console account and is waiting on Google's
verification. Did what's possible from the repo side ahead of that;
everything past this point needs Play Console access (his Google
account), which this sandbox can't touch.

**Done:**
- Bumped `targetSdkVersion` 33 → 34 in all modules (was already on
  `compileSdk 34`; Play requires targeting a recent API level). Verified
  this is safe rather than assumed: Android 14 (API 34) newly enforces
  a declared `foregroundServiceType` for any `startForeground()` call —
  `RestoreBackupService` was missing one and would have crashed at
  runtime on the backup/restore flow. Fixed (`dataSync` type +
  `FOREGROUND_SERVICE_DATA_SYNC` permission).
- Also fixed `BluetoothMicManager`'s `registerReceiver()` call, which
  listens for a system broadcast (`ACTION_SCO_AUDIO_STATE_UPDATED`)
  without specifying exported/not-exported — required since Android 13
  (API 33) for apps targeting 33+, so this was already a live crash on
  Android 13/14 devices before today's targetSdk bump, not something
  the bump introduced. Fixed via `ContextCompat.registerReceiver(...,
  RECEIVER_EXPORTED)`.
- **Fixed (was flagged as a follow-up, now resolved)**: the vendored
  `android-smsmms/` library had four more `registerReceiver()` calls
  with the same missing-exported-flag issue (`RateController`,
  `DownloadManager`, `TransactionService`, `MmsConfigManager` — the
  fifth, in `Transaction.java`, only runs on API ≤ 19 and was left
  alone since it can't hit this on any real device). Root-caused this
  as the actual explanation for Erik's "pictures aren't being
  received" report: `DownloadManager.downloadMultimediaMessage()` —
  the method that downloads MMS attachment content after a WAP push
  notification arrives — calls an unguarded `registerReceiver()` for
  its download-result receiver (`DownloadManager.java:56`). On Android
  13+ this throws `SecurityException`, which gets silently swallowed
  by an outer `catch (RuntimeException e)` in `PushReceiver.java` (no
  crash, no log the user would see) — so the message/notification
  still arrives, but the actual image content never downloads. This
  was pre-existing at the already-shipped targetSdk 33 (not introduced
  by this session's 34/35 bumps), same as the `BluetoothMicManager`
  issue above, just undiscovered until it actually broke picture
  receiving in practice. Fixed all four the same way as
  `BluetoothMicManager`: SDK-gated `Build.VERSION.SDK_INT >=
  TIRAMISU` branch adding `Context.RECEIVER_NOT_EXPORTED` (all four
  are app-internal/self-only broadcasts — custom actions or a
  system broadcast only this app needs, no cross-app delivery
  required, so `NOT_EXPORTED` is correct rather than `EXPORTED`).

  Device-verified this fix as necessary but not sufficient — pictures
  still didn't arrive after shipping it (v1.2.4). Diagnosed the
  remainder using the app's own built-in file logger (`FileLoggingTree`
  + `Preferences.logging`, toggled via long-pressing "About" in
  Settings — writes a plain-text log to the Downloads folder), since
  ADB wasn't available (Erik was traveling, no laptop) and an Android
  bug report's bundled logcat turned out to be uncaptured/empty on his
  device (`dumpstate_log.txt` showed `logcat: Logcat read failure`).
  The captured log confirmed the v1.2.4 fix itself worked
  (`DownloadManager: receiving with system method` now logs cleanly,
  no more crash) but showed `SmsManager.downloadMultimediaMessage()`'s
  completion callback never firing afterward — no success, no error,
  ever. Root cause: that download's `PendingIntent` was created with
  `FLAG_IMMUTABLE` (`DownloadManager.java`). Android's MMS download
  API needs to fill result data (HTTP status) into that intent when
  the download finishes; an immutable `PendingIntent` silently blocks
  that on-device, so the callback never dispatches at all. The
  send-side `PendingIntent` (`QkTransaction.kt`) uses the same
  `FLAG_IMMUTABLE` pattern but only needs a plain result code (no
  filled-in extras), which is why sending appeared to work — though
  "Sent"/"Delivered" was never a reliable signal of true delivery to
  begin with (`Message.isDelivered()` hardcodes MMS delivery to
  `false` with a `// TODO`; those two labels only reflect the local
  handoff to the carrier succeeding). Fixed by switching the download
  `PendingIntent` to `FLAG_MUTABLE`. Left the send-side one untouched
  since it isn't broken.

  Device-verified this FLAG_MUTABLE fix was also necessary but not
  sufficient, and this time crashed loudly instead of hanging
  silently: `IllegalArgumentException: Targeting U+ (version 34 and
  above) disallows creating or retrieving a PendingIntent with
  FLAG_MUTABLE, an implicit Intent...`. Android 14+ added a rule that
  a mutable `PendingIntent` can't wrap an *implicit* intent (no
  explicit target app/component) — and the download intent
  (`new Intent(receiver.mAction)`) was exactly that, just a bare
  custom action string with nothing scoping it to this app. Fixed by
  adding `download.setPackage(context.getPackageName())` before
  building the `PendingIntent`, matching the same explicit-broadcast
  pattern `BroadcastUtils.sendExplicitBroadcast` already uses
  elsewhere in this same vendored library — keeps `FLAG_MUTABLE` (so
  the system can still fill in the HTTP status result) while
  satisfying the Android 14+ implicit-intent restriction. This is now
  two real, separate Android-version-specific bugs stacked in the
  same method (`DownloadManager.downloadMultimediaMessage`) — the
  registerReceiver fix (13+) and this one (14+) — both needed
  together for MMS pictures to actually download.

  **Device-verified working end-to-end** — Erik confirmed pictures
  both send and receive correctly (tested against his mom, a
  non-Foxhole-Messages recipient/sender) after both fixes landed.
  This was the actual root cause of the original "pictures aren't
  being received" report. Shipped as `versionCode 2245`/`versionName
  1.2.4` — see below.
- Removed the unused Firebase Crashlytics classpath (`build.gradle`) —
  never applied, no `google-services.json`, dead since the QUIK fork.
  Left as-is it would've been confusing noise when filling out Play's
  Data Safety form (looks like analytics collection; isn't).
- Added `bundleRelease` to `build-and-release.yml`'s build job — Play
  requires an Android App Bundle (`.aab`) for new app submissions, not
  a bare APK. The `.aab` is uploaded to the `build-artifacts` CI
  artifact (downloadable from the Actions run) alongside the APKs, but
  deliberately *not* attached to the public GitHub Release — an `.aab`
  isn't directly installable, and the public release page is for
  regular users sideloading `-release.apk`/`-fdroid.apk`.
- Fixed `metadata/en-US/short_description.txt` (was 91 chars, Play's
  limit is 80) and rewrote `full_description.txt` (was Markdown, which
  Play renders as literal text, not formatting; also stale — predated
  Message Sorting, link previews, OTP retention). Added
  `metadata/en-US/changelogs/2241.txt` matching the current release,
  fastlane-format, ready to paste into Play Console's release notes
  (500-char limit) if not automated. This is the same directory
  structure Google Play's `gradle-play-publisher`/fastlane tooling
  reads, so it's reusable once/if that gets wired up.

**Still needed, requires Erik's Google account (once verification
completes):**
- Store listing assets Play requires that can't be produced here: a
  1024×500 feature graphic, phone screenshots (min 2) — needs a real
  device or emulator, neither available in this sandbox. The existing
  `metadata/en-US/images/icon.png` (512×512) already meets Play's app
  icon spec.
- A **content rating questionnaire** and a **Data Safety form** are
  mandatory in Play Console. Based on an actual code read (not
  guessing): the app has no analytics/ads/crash-reporting SDK, no
  developer-run backend or account system, and no data leaves the
  device except (a) SMS/MMS send/receive over the carrier network
  (the app's core function) and (b) link-preview fetches, which
  contact whatever third-party host a URL in a message points to
  (same behavior already disclosed in the F-Droid metadata's
  `NonFreeNet` antifeature). Backups use Storage Access Framework to a
  user-chosen location — could be a cloud-backed provider, but only if
  the user themselves picks one via the system file picker; the app
  has no direct cloud integration. The existing root `PRIVACY` file's
  "I do not collect data" claim holds up against this reading.
- **SMS/Call Log permissions declaration**: the app requests
  `READ_SMS`/`RECEIVE_SMS`/`SEND_SMS`/`RECEIVE_MMS` (plus
  `READ_CONTACTS`), which puts it under Play's restricted "SMS or Call
  Log" permissions policy. This requires a separate in-console
  declaration justifying the core use case (replacing the default SMS
  app) — most rejections for messaging apps happen here. Distribution
  is also limited to users who can set the app as their default SMS
  handler. Budget real time for this before expecting a quick approval.
- **App signing**: Play App Signing is the standard modern setup —
  upload builds signed with an "upload key" (the existing
  `my-release-key.keystore`/`ANDROID_KEYSTORE_BASE64` can be reused for
  this, no new keystore required) and Google re-signs for distribution
  with a key it manages. Decide this in Play Console during the first
  release creation.
- Once there's a Play Console service account (Google Cloud → enable
  Play Developer API → create a service account → link it in Play
  Console → download the JSON key), automated publishing via
  `bundleRelease` + a plugin like Triple-T's `gradle-play-publisher`
  is realistic to wire into `build-and-release.yml` — deliberately not
  set up yet since it needs a secret that doesn't exist.

### v1.2.2 — targetSdk 35

Play's console flagged the v1.2.1 upload: it now requires targeting
API 35 (Android 15), not 34 — Google raises this minimum periodically
and this is expected, not something broken. Bumped `compileSdk`/
`targetSdkVersion` 34 → 35 in all five modules together this time
(missing this in just the `common` module is exactly what broke the
first targetSdk 34 attempt — see v1.2.1 above).

Checked what API 35 actually enforces before bumping blindly, same as
the 34 pass: the one real behavior change here is edge-to-edge display
being forced on by default for apps targeting 35, with the old
opt-out APIs becoming no-ops. The app has no explicit
`WindowCompat`/insets handling anywhere (verified — only one
`fitsSystemWindows="true"` in `collapsing_toolbar.xml`, nothing else).
This isn't a crash risk like the API 34 foreground-service/receiver
issues were, but it can mean content rendering behind the status/nav
bar on screens that don't already handle insets well — and it
potentially touches every screen, which can't be checked visually in
this sandbox. **Not fixed, flagged for Erik to eyeball after
sideloading v1.2.2** rather than attempting a blind UI-wide change.

**Confirmed broken on-device** — Erik reported message content blended
into the status bar and nav bar, matching the predicted risk exactly.
There's no user-facing Android Settings toggle for this (it's enforced
by the OS based on the app's declared `targetSdkVersion`, not a
runtime per-app setting; the "developer options app compatibility
override" trick only works on debuggable apps / userdebug-eng Android
builds, not a normal signed release APK on a normal phone).

Fixed in v1.2.3 with `android:windowOptOutEdgeToEdgeEnforcement` —
Google's own sanctioned temporary opt-out for exactly this transition
(restores the pre-35 behavior of respecting `statusBarColor`/
`navigationBarColor`/`windowLightStatusBar`, which is what this app's
whole theming system in `themes.xml` is built around, in both
light/`values/themes.xml` and dark/`values-night/themes.xml` — added
to `AppBaseTheme` in both, plus `AppLaunchTheme`, since
`QkThemedActivity` applies `AppTheme` → `AppBaseTheme` at runtime and
that's the only place proper insets handling would otherwise be
needed screen-by-screen). This is a stopgap, not a real fix: Google
has stated this opt-out attribute stops working in a future SDK
level, so this app will eventually need actual `WindowCompat`/insets
handling across its UI to look right edge-to-edge. Not attempted now
since it's a much bigger, unverifiable-in-this-sandbox change than a
one-line theme opt-out — noted here for whenever that becomes
unavoidable.

Discussed doing the real insets work immediately instead of the
opt-out. Decided against it for this pass: it touches essentially
every screen (Conductor Controllers + Activities + dialogs + the
full-screen gallery viewer), the message compose bar's IME-inset
handling specifically is the part most edge-to-edge migrations get
wrong, and none of it can be visually verified in this sandbox — a
wrong guess there risks trading one visible bug for several new ones,
discovered only after more sideload round-trips. **Erik agreed to
ship v1.2.3 with the opt-out now and tackle real insets handling next
week**, ideally screen-by-screen with device testing as we go rather
than one large blind change.

Also left `com.android.tools.build:gradle` at 8.2.2 (predates API 35's
release) rather than bumping AGP preemptively — compileSdk mismatches
with AGP are usually just a lint warning, not a hard failure, and an
AGP bump is a bigger, separate risk (often drags in a Gradle wrapper
bump too). Verify via the usual `build-on-pull.yml` pass before
assuming this is fine; if AGP itself needs bumping, that CI run will
show it.

Also worth knowing for later: Play is separately moving toward
requiring 16 KB memory page size support for apps with native
libraries (a different requirement than targetSdk). This project
bundles Realm, which ships native `.so` files — likely the next thing
Play flags after this, not urgent yet.

Play Console also warned (not blocking) that the `.aab` for v1.2.3
contains native code (Realm) with no debug symbols uploaded, making
native crash/ANR reports harder to read in Android vitals. Deferred —
not worth doing before real users exist to generate crash reports.
Whenever it's worth it, AGP can generate these automatically via
`android.buildTypes.release.ndk.debugSymbolLevel` in
`presentation/build.gradle`, wired into `build-and-release.yml`.

### targetSdk 36 (Android 16) — required by Aug 31, 2026

**Before the next bump (to 37):** file the Contacts Permission
declaration first — see Play Console notes. It only applies to apps
targeting SDK 37+, so bumping targetSdk is exactly what pulls this app
into scope.

Play Console flagged the v1.3.0 upload: apps must target Android 16
(API 36) or higher by Aug 31, 2026, or updates get blocked entirely.
Unlike the 33→34→35 bumps, this one wasn't a one-line change:

- **AGP had to jump too.** This project was pinned to Android Gradle
  Plugin 8.2.2 / Gradle 8.2, which doesn't support compiling against
  API 36 at all. Researched the two options: AGP 9.x (requires Gradle
  9.1.0, a major-version jump with real risk of breaking this
  project's old toolchain — Kotlin 1.7.21, kapt, the Realm Gradle
  plugin, `jcenter()` still in the repo list) vs. staying on the 8.x
  line (AGP 8.11.0 officially supports up to API 36, needs only
  Gradle 8.13). Went with the safer 8.x option — bumped
  `com.android.tools.build:gradle` 8.2.2 → 8.11.0 and the Gradle
  wrapper 8.2 → 8.13 in the root `build.gradle`/
  `gradle-wrapper.properties`, then `compileSdk`/`targetSdkVersion` 35
  → 36 in all five modules (same set as every prior bump: `common`,
  `domain`, `data`, `presentation`, `android-smsmms`).
- **Predictive back becomes default-on at API 36**, and stops
  dispatching `onBackPressed()`/`KEYCODE_BACK` for anything not
  migrated to the new back APIs. This app's entire navigation model
  (Conductor `Controller.handleBack()` overrides across every screen,
  plus a few `Activity.onBackPressed()` overrides) predates predictive
  back entirely. Migrating all of it to `OnBackPressedCallback`/
  `OnBackInvokedCallback` is its own project — added
  `android:enableOnBackInvokedCallback="false"` to the `<application>`
  tag instead, the sanctioned temporary opt-out, to keep existing back
  behavior working unchanged until that migration happens for real.
- **Edge-to-edge lost its opt-out entirely.** `windowOptOutEdgeToEdgeEnforcement`
  (added in v1.2.3 as a stopgap for the same status-bar/nav-bar content
  bug Erik found on-device) is disabled outright at API 36, not just
  deprecated — there is no opt-out this time. The three
  `tools:targetApi="35"`-gated uses of it in `themes.xml`/
  `values-night/themes.xml` were left in place (harmless no-ops now,
  not worth churning) but the underlying bug **will reappear** the
  moment this ships. Discussed doing the real `WindowCompat`/insets
  work now instead of shipping the regression; **Erik chose to ship
  targetSdk 36 now and accept the regression**, same trade-off
  reasoning as v1.2.3 — the real fix touches every screen (Conductor
  Controllers + Activities + dialogs + the gallery viewer), can't be
  visually verified in this sandbox, and the deadline was real. Real
  insets handling is still the eventual fix, now with no stopgap
  available; noted here as higher-priority than before.
- **16 KB native-library page-size compatibility**: researched
  separately, not yet acted on. Google's deadline for this (May 31,
  2026) has already passed as of this writing, and it specifically
  affects apps bundling native `.so` libraries — which this app does,
  via Realm. Realm Java (`io.realm:realm-gradle-plugin`, the version
  this project uses — distinct from the actively-maintained Realm
  Kotlin SDK) has documented, unresolved 16 KB alignment issues
  upstream, and it's unclear whether any Realm Java release actually
  fixes this. Play Console's policy-status page has only ever flagged
  the targetSdk-36 issue, not a 16 KB one, for this app's uploads, so
  it isn't blocking anything today — but it's a real, currently
  unsolved risk if Play starts enforcing it for this app specifically.
  Flagged here rather than investigated further, since fixing it (if
  even possible without a Realm upstream fix) is a separate, likely
  much larger effort than this pass.

  **Update:** Play Console's pre-launch report flagged this exact
  issue on the v1.3.1 upload ("Recompile your app with 16 KB native
  library alignment"), confirming it's real rather than theoretical.
  Checked for an upstream fix: Realm Java added 16 KB ELF packaging
  support in **10.19.0** (2024-09-13, issue
  [#7894](https://github.com/realm/realm-java/issues/7894)) — this
  project was pinned to 10.15.0, four minor versions behind. Bumped
  `realm_version` to `10.19.0` (its documented minimum Gradle/AGP
  requirements — Gradle 7.5+, AGP 7.4.0+ — are well below what this
  project already runs, so no toolchain conflict expected).

  Also researched jumping to AGP 9.0 while looking at this, since it
  was asked about directly. Concluded against it for now: AGP 9.0
  requires Kotlin Gradle Plugin 2.2.10, a five-major-version jump from
  this project's Kotlin 1.7.21 that also means adopting the K2
  compiler — real risk given how much this project leans on `kapt`
  (Dagger, Glide, Moshi, Realm's annotation processor). AGP 9.0 also
  hides the old `BaseExtension`/variant APIs outright, and Google's
  own release notes warn that old-style Gradle plugins can fail
  outright under it — `io.realm:realm-gradle-plugin` hasn't been
  restructured for AGP 9's new DSL as far as could be found, so it's
  a real risk of the build just not working, with no fix available
  under our control if so. The provided escape hatch
  (`android.newDsl=false`) is explicitly temporary, removed entirely
  in AGP 10 (mid-2026). Staying on AGP 8.11.0 - already sufficient for
  compileSdk 36, Play's actual requirement - until something concrete
  forces the AGP 9 jump.

  **Shipped as `versionCode 2249` / `versionName '1.3.2'`** alongside
  removing the "Copyright" row from the About screen (Erik's separate
  ask, same pass) — a straightforward strings.xml/layout removal, no
  click handler existed for that row to begin with.

### Real edge-to-edge insets handling

Erik confirmed the predicted edge-to-edge regression on-device after
sideloading the targetSdk 36 build (content behind the status/nav
bars, same symptom as the original v1.2.3 bug) and asked for the real
fix this time, since no opt-out exists anymore.

Centralized in `QkActivity` rather than touching every screen's
layout individually, since almost every screen already funnels
through its `setContentView()` override:
- `onCreate` calls `WindowCompat.setDecorFitsSystemWindows(window,
  false)` unconditionally (previously this only happened implicitly
  via OS enforcement on API 35+ with no opt-out at 36 - doing it
  explicitly here makes behavior consistent on API < 35 too, where it
  was never forced before).
- `setContentView` (both overloads) now also calls a new
  `applyEdgeToEdgeInsets()`, which installs a
  `ViewCompat.setOnApplyWindowInsetsListener` on `android.R.id.content`
  (the framework-provided container every activity's content view sits
  inside, regardless of whether that's a `DrawerLayout`, `LinearLayout`,
  or `ConstraintLayout` root — found this to be a cleaner single
  integration point than trying to special-case every root layout
  type) and pads it by `systemBars() or ime()` insets (top + bottom).
  Unioning in the IME type means the same listener also keeps
  `ComposeActivity`'s message input bar above the keyboard when it's
  showing, without a separate screen-specific override — this was
  flagged ahead of time as "the part most edge-to-edge migrations get
  wrong," so folding it into the generic path rather than bolting it
  on later seemed safer.
- This works out visually because `Toolbar`'s background
  (`?attr/colorPrimary`) and `windowBackground` are the *same* color
  in this app's theme (`@color/backgroundLight`/`backgroundDark`) —
  so whether the reserved padding strip shows the window background or
  a toolbar's own background, it's indistinguishable. Confirmed this
  before relying on it rather than assuming.
- `GalleryActivity` (the full-screen image viewer, with its own
  translucent overlay toolbar) is the one screen that should stay
  genuinely edge-to-edge — added an overridable `applyContentInsets`
  flag (default `true`) that it sets to `false`, so only its toolbar
  gets top-padded while the image content behind it still draws
  full-bleed.
- `MainActivity`'s nav drawer wasn't special-cased — since it's a
  sibling child of the same padded `android.R.id.content` container as
  the main content pane, it inherits the same top/bottom padding
  automatically, so its header no longer sits under the status bar
  either. Traded away the "drawer background extends behind the status
  bar" look in exchange for not writing screen-specific handling for
  it; can revisit if it looks wrong once sideloaded.
- Dialogs (`AlertDialog`, etc.) use their own separate `Window`
  instance and aren't affected by an Activity's
  `decorFitsSystemWindows` setting, so they needed no changes.

**Device-verified working** — Erik sideloaded and confirmed all three
checks: no more status/nav bar overlap across the main screens, back
button/gesture still works everywhere, and the keyboard doesn't cover
the compose message box. First-pass insets handling landed clean, no
follow-up round needed.

**Shipped as `versionCode 2248` / `versionName '1.3.1'`** (semver
patch bump — targetSdk 36 plus the insets fix are platform/behavior
work, not a new user-facing feature).

## Post-launch roadmap (after the first Play release)

Requested by Erik, deliberately deferred rather than done now — the
priority is getting v1 through Play review first.

**Update:** Erik decided to build the whole list out now rather than
wait ("let's knock them all out at once"), after the MMS fix landed
and things settled down. Working through it item by item below, each
with its own commit, verified via CI as usual. Progress notes appear
inline under each item as they're completed.

1. **MMS backup support.** Extend backup/restore to cover MMS, not
   just SMS — MMS messages carry attachments and more structure than
   SMS, so the backup file format and `BackupRepositoryImpl`'s
   read/write logic both need to grow to handle them. Manual/
   user-triggered only, same as the existing SMS backup flow
   (`BackupController`/`BackupPresenter`) — **no auto-backup**. Erik
   explicitly wants the user to trigger backups themselves rather
   than the app doing it automatically (e.g. on Wi-Fi connect); that
   idea was considered and dropped.

   **Done.** `BackupRepositoryImpl`'s JSON backup format
   (`BackupMessage`) gained `isMms`/`mmsSubject`/`mmsRecipients`/
   `mmsParts` (a new `BackupPart` per attachment/text part — binary
   parts base64-encoded via `data`, text parts via `text`, matching
   how `MmsPart` already splits these). Old backup files without
   these fields still parse fine (`isMms` defaults `false`) since
   Moshi is already configured with `KotlinJsonAdapterFactory`, which
   honors Kotlin default parameter values for missing JSON keys — no
   backup-format version bump needed. `mmsRecipients` is sourced from
   the parent conversation's current recipient list rather than
   per-message, since `Message.address` for MMS only ever tracks the
   FROM address (confirmed by reading `CursorToMessageImpl.getMmsAddress`)
   — this app doesn't track a message's own TO list anywhere, so "the
   conversation's recipients" is the closest faithful equivalent, same
   assumption the rest of the app already makes about MMS grouping.

   Restore reconstructs each MMS message via `PduPersister.persist()`
   (`android-smsmms`'s `com.google.android.mms.pdu_alt` package) —
   the same mechanism this app's real incoming-MMS pipeline already
   depends on (`PushReceiver.java`) — rather than hand-writing rows
   into the MMS content provider's part/addr tables directly, which
   would've been far more fragile to get right without a device to
   test on. Inbox messages (`boxId == MESSAGE_BOX_INBOX`) are rebuilt
   as a `RetrieveConf`; anything else (sent/drafts/outbox) as a
   `SendReq` — both via their public no-arg constructors plus setters
   (`setFrom`/`addTo`/`setSubject`/`setDate`/`setBody`), since their
   headers+body constructors are package-private and only usable by
   the real `PduParser`. Parts are rebuilt into a fresh `PduBody` via
   the same part-building shape `Transaction.java`'s `buildPdu()`
   already uses for composing outgoing MMS (content-type/name/
   content-location/content-id/data per part), and a SMIL layout part
   is regenerated fresh from those parts on every restore rather than
   preserved from backup — SMIL is just a layout description derived
   from the other parts, the same as when composing a brand new MMS,
   so there's nothing to lose by not carrying the original through the
   backup file. After all messages are restored (SMS and MMS both),
   the existing `syncRepo.syncMessages()` call at the end of
   `performRestore()` was untouched — it already re-syncs the entire
   MMS/SMS content provider into Realm generically, so newly-persisted
   MMS rows get picked up the same way real incoming MMS already are,
   no separate sync path needed.
2. **Remove the stale "SMS only" disclaimer.** Once (1) ships,
   update `R.string.backup_disclaimer` ("Currently, only SMS is
   supported by Backup and Restore. MMS support and scheduled backups
   will be coming soon!") on the Backup screen — at minimum drop the
   "MMS support... coming soon" half since it'll be true. The
   "scheduled backups" half should just be removed outright (not
   reworded to "coming soon" indefinitely), since auto/scheduled
   backup isn't planned at all now. This is a consequence of (1), not
   an independent task; don't touch the string until MMS backup is
   actually shipped.

   **Done.** Replaced with "Backups are created manually, whenever you
   tap the backup button below." — drops both the MMS caveat (no
   longer true) and the scheduled-backups mention (not planned) in one
   pass, per the note above. Only the base `values/strings.xml` was
   updated; the ~40 other-locale translations of this string were left
   as-is (stale/untranslated), consistent with how this fork already
   treats locale files — they lag behind the English source until
   re-translated upstream, not something to hand-edit per-change.
3. **Deleted-message trash/recovery.** A new "Trash" entry in the
   main nav drawer (`presentation/src/main/res/layout/drawer_view.xml`
   — sits alongside the existing `archived` `LinearLayout` row at
   line 51, same `DrawerRow`/`DrawerIcon`/`DrawerText` style pattern,
   placed under/near "Archived") listing recently deleted messages
   with a restore action. Needs actual design decisions before
   building: this app currently hard-deletes messages
   (`MessageRepository.deleteMessages`) rather than soft-deleting, so
   this requires a schema change (a `deletedAt`/`isDeleted` field on
   `Message`, a new Realm schema version bump like the ones in the
   Message Sorting work), updating every delete call site to
   soft-delete instead, filtering soft-deleted messages out of normal
   conversation views, and auto-purging permanently after **30 days**
   in the trash (Erik confirmed this retention period) — likely a
   daily `JobService` following the same pattern as
   `AutoDeleteService`/`OtpRetentionService`.

   **Done.** `Message.deletedAt: Long?` (schema v17→18, nullable so
   existing rows default to "not deleted"). The existing
   `DeleteMessages` interactor (used everywhere a user deletes a
   message — Compose/Main/Scheduled/BlockedMessages/ConversationInfo)
   now calls a new `MessageRepository.trashMessages()` (sets
   `deletedAt`) instead of the original `deleteMessages()` (which is
   kept as-is, unchanged, since it's also used internally by
   `ReceiveMmsWorker`/`ReceiveSmsWorker`/`ActionDelayedMessage` for
   non-user-initiated cleanup that should stay a real hard delete, not
   go to Trash). Trashing does *not* touch the system SMS/MMS content
   provider — only the permanent purge does — since this app always
   displays messages from its own Realm copy, never re-reads the
   provider, so nothing is lost for restore purposes either way.
   `getMessagesBase` (the thread view query) and
   `ConversationRepositoryImpl.updateConversations`'s `lastMessage`
   lookup both now filter `isNull("deletedAt")`, so trashed messages
   disappear from the thread and from conversation snippets/dates
   immediately. The narrower notification-building queries
   (`getUnreadMessages`/`getUnreadUnseenMessages`/
   `getLastIncomingMessage`) were originally left unfiltered, but all
   three now filter `deletedAt` too (verified 2026-11-17).

   New `RestoreMessages` interactor (mirrors `DeleteMessages`) clears
   `deletedAt` and calls `updateConversations`. New
   `PurgeTrashService`/`PurgeTrash` (mirrors `OtpRetentionService`/
   `DeleteOldOtps`) hard-deletes (provider + Realm) anything trashed
   over 30 days ago — scheduled unconditionally in
   `QKApplication.onCreate`, since unlike OTP retention this isn't
   user-configurable.

   **Bug found on device-verify:** the "Done" note above was wrong —
   deleting an entire *conversation* (the common swipe/long-press
   action on the main inbox list) never went through `DeleteMessages`
   at all. It's a separate path: `DeleteConversations` interactor →
   `ConversationRepository.deleteConversations()`, which
   unconditionally hard-deleted the `Conversation` row, hard-deleted
   every `Message` in that thread, and deleted the thread from the
   system content provider — completely bypassing Trash. Only
   deleting individual messages *within* a conversation (Compose/
   QkReply) actually went through `DeleteMessages`/`trashMessages()`.
   Erik caught this by sideloading and testing: deleted messages
   weren't showing up in Trash.

   Fixed by changing `ConversationRepositoryImpl.deleteConversations()`
   to trash (not hard-delete) the thread's messages, and to leave the
   `Conversation` row itself in place with `lastMessage`/`draft`
   cleared instead of deleting it. That's sufficient for it to
   disappear from every list on its own: `getConversationsBase()`
   already requires `isNotNull("lastMessage") OR isNotEmpty("draft")`,
   so a conversation with both cleared is already invisible without
   needing a new query condition. Restoring any of its messages from
   Trash (`RestoreMessages` → `updateConversations()`) naturally
   recomputes `lastMessage` and brings the conversation back. No
   longer touches the system content provider on delete, matching how
   individual-message trashing already works — only the eventual
   `PurgeTrashService` purge does, one message at a time via each
   message's own `getUri()`. `ConversationRepository.deleteConversations()`
   has exactly one caller (`DeleteConversations` interactor), so this
   was safe to change in place without touching the interface.
   Known minor gap left as-is: after all of a conversation's messages
   are purged, its now-empty `Conversation` row isn't itself cleaned
   up (harmless — already permanently invisible via the same
   lastMessage/draft filter, just an unused row in Realm).

   New `feature/trash/` screen (`TrashActivity`/`Controller`/
   `Presenter`/`View`/`State`/`Adapter`, modeled on the existing
   `BlockedMessages` screen) lists trashed messages with a restore
   button and, per Erik's explicit ask, a manual "Delete forever"
   button too (with the same confirm-dialog pattern used everywhere
   else in the app) — so permanent deletion doesn't have to wait for
   the automatic 30-day purge. New "Trash" drawer row sits right
   under "Archived", as planned.

   Also added, per Erik's follow-up ask: an "Empty Trash" toolbar
   action (top-right, `R.menu.trash`) that permanently deletes
   everything currently in Trash in one confirm dialog, rather than
   only per-message. New `MessageRepository.emptyTrash()`/`EmptyTrash`
   interactor mirror `purgeTrash()`/`PurgeTrash` minus the age filter
   (deletes every message with a non-null `deletedAt`, not just ones
   past the 30-day cutoff).
4. **Custom inbox tabs. (Done in v2.5.0 — see "Custom inbox tabs (v2.5.0)" below.)** Let the user create, rename, delete, and
   reorder tabs, instead of the fixed Personal/Transactions/
   Promotions/Starred set. Requested UX: a "+" at the end of the tab
   strip to add a new (user-named) tab; long-press an existing tab for
   a Delete/Rename menu; long-press also enables drag-to-reorder.

   Membership decision (Erik confirmed): custom tabs work exactly
   like the existing "Move to..." feature — moving a conversation to
   a custom tab sets an override *and* persists a rule for that
   sender, so future messages from them land in the same tab
   automatically. Same mechanism as today's
   `Conversation.categoryOverride` + `SenderCategoryRule` (the
   existing "Move to..." toolbar action from the Message Sorting
   work), just extended to arbitrary user-defined tabs instead of
   only the 3 fixed classifier categories.

   Still a bigger change than it sounds: today `Tab`
   (`feature/conversations/Tab.kt`) is a fixed 4-value enum, and
   `categoryOverride`/`SenderCategoryRule` are typed around the fixed
   `Category` enum (PERSONAL/TRANSACTIONAL/PROMOTIONAL). Needs a
   persisted, ordered list of user-defined tabs (new Realm model,
   another schema bump) to replace the hardcoded enum, and
   `categoryOverride`/`SenderCategoryRule`/`ConversationRepository.
   getConversationsByCategory`/`ConversationsPagerAdapter` all need to
   move from "typed to 3 fixed categories" to "keyed by an arbitrary
   tab ID." Starred stays separate either way (it's the `isStarred`
   flag, not a category).
5. **Change the notification bar icon.** Erik wants the status bar /
   notification tray icon changed. Current assets are flat PNGs, only
   at `drawable-xxxhdpi/` (no other density buckets exist for these):
   `ic_notification.png` (new message), `ic_notification_worker.png`
   (background sync), `ic_notification_failed.png` (send failure) —
   referenced from `NotificationManagerImpl.kt`.

   Design direction (Erik confirmed): reuse the app's current
   launcher icon design — the chat bubble with three dots
   (`ic_launcher_foreground.xml`: cream `#F5F1E6` bubble path, three
   `#2F4A3D` dot paths, recovered in the v1.1.0 decompile pass) —
   rather than a brand-new design. Since Android status bar icons must
   be a flat white silhouette on transparent (no color, per Android's
   notification icon guidelines), the three dots can't stay a second
   fill color like they are on the launcher icon — they'll need to
   become transparent cutouts in the bubble silhouette (e.g. an
   evenOdd/subtracted path) so the icon renders as one white bubble
   shape with three punched-out dots, not two colors. Needs new art
   for all three variants (new message/worker/failed) in this style —
   not yet produced. Note the actual app *launcher* icon itself is a
   separate asset and is unaffected by this — only the small
   status-bar notification icons change.

   **Done.** Since bespoke bubble+badge glyphs for the worker/failed
   variants can't be visually verified in this sandbox, only
   `ic_notification.xml` (new message) uses the bubble-with-cutout-
   dots design; `ic_notification_worker.xml`/`ic_notification_failed.xml`
   reuse this project's existing, already-proven Material `ic_sync`/
   `ic_cancel` glyph paths in white instead of a risky hand-derived
   bubble variant. All three are now vector drawables in `drawable/`
   (the old flat `drawable-xxxhdpi/` PNGs were removed) — the
   evenOdd fill rule punches the three dot circles out of the bubble
   path as transparent holes.

   Erik reported the bubble glyph looked small in the status bar once
   sideloaded. Root cause: the bubble path's coordinates were carried
   over directly from `ic_launcher_foreground.xml`, which targets
   Android's adaptive-icon format — a 108x108 viewport where only the
   inner ~66x66 "safe zone" is meant to hold visible content, since
   the OS applies its own mask/crop around it. Status bar icons have
   no such mask, so that same built-in padding just reads as dead
   space and makes the glyph look undersized. Fixed by scaling the
   bubble+dots path 1.4x about the viewport center (`ic_notification.xml`
   only — `_worker`/`_failed` reuse stock Material glyph paths that
   were already appropriately sized for a 24dp icon and don't have
   this issue).
6. **Pinch-to-zoom text size in the message thread.** Erik wants a
   toggle (in addition to the existing font size setting) that lets
   the user pinch-to-zoom the message thread itself to freely resize
   text, instead of being limited to the 5 fixed steps
   (`Preferences.textSize`: SMALL/NORMAL/LARGE/LARGER/SUPER —
   `domain/.../util/Preferences.kt`) that `TextViewStyler.setTextSize`
   currently maps to fixed dp values per text role
   (`common/util/TextViewStyler.kt`) and which apply app-wide via
   every `QkTextView`/`QkEditText`. The existing "Font size" row lives
   in `SettingsController`/`SettingsState` (`binding.textSize`,
   `R.string.settings_text_size` picker dialog, `R.array.text_sizes`)
   — the new toggle should sit near it, following the same
   toggle-then-behavior-change pattern as other settings switches in
   that controller.

   This needs actual design decisions before building, since pinching
   only makes sense scoped to the conversation thread (not every
   `QkTextView` in the app the way the current preference works): a
   `ScaleGestureDetector` on the message `RecyclerView` in
   `MessagesAdapter`/the compose screen, a persisted scale factor
   (per-conversation or global — TBD), and a decision on whether it
   fully replaces the fixed-size setting when enabled or just acts as
   a temporary multiplier on top of whichever fixed size is currently
   selected.

   **Done.** Erik confirmed: fully replaces the fixed setting when
   enabled, and the scale is global (matching how Font size already
   works app-wide), not per-conversation. Added `Preferences.pinchToZoom`
   (toggle) and `Preferences.messageTextScale` (persisted `Float`,
   default `1f`, clamped `0.5f..3f`). `MessagesAdapter` checks the
   toggle when binding message body text: on, it multiplies
   `TextViewStyler.PINCH_ZOOM_BASE_PRIMARY`/`_EMOJI` (the existing
   NORMAL-step values) by the scale directly instead of going through
   `TextViewStyler.setTextSize`, so it's scoped to just the thread's
   message bubbles, not every `QkTextView`. `ComposeActivity` attaches
   a `ScaleGestureDetector` via a `RecyclerView.OnItemTouchListener`
   on `binding.messageList` (`onInterceptTouchEvent` always returns
   `false` so normal scrolling/clicks are untouched; the detector just
   observes touch events alongside them, and only acts when the
   toggle is on) — each `onScale` callback updates the persisted
   scale and calls `notifyDataSetChanged()` so bubbles resize live
   during the gesture. Toggle sits right under "Font size" in
   Settings.
7. **Rename the "QK Reply" section in Settings.** In
   `notification_prefs_activity.xml`, the category header
   (`qkreplyTitle`, `@string/settings_category_qkreply`, currently
   "QK Reply") should become "Quick Reaction Force Reply", and the
   toggle row underneath it (`qkreply` `PreferenceView`,
   `@string/settings_qkreply_title`, also currently "QK Reply") should
   be abbreviated to "QRF Reply". Just a strings.xml rename — the
   `settings_qkreply_summary`/`_tap_dismiss_*` strings and the actual
   QK Reply popup feature/functionality are unaffected.

   **Done.** Straight strings.xml rename, as planned.
8. **Move "Support the developer" out to the main Settings menu.**
   Currently it's a `PreferenceView` row (`R.id/support`,
   `@string/about_support_title` "Support the developer",
   `@string/about_support` summary) inside the About screen
   (`about_controller.xml`/`AboutPresenter.kt`, opens
   `ExternalNavigator.showVenmoDonation()`). Erik wants it moved to
   sit on the main Settings screen, under the existing "About Foxhole
   Messages" row (`R.id/about`, `settings_controller.xml:241`,
   `@string/settings_about_title`) — i.e. promoted up a level rather
   than requiring a tap into About first. Also append "Tap here" after
   the word "development" in the summary text (currently
   `@string/about_support`: "All features are free — donate via Venmo
   if you'd like to support development").

   **Done.** Removed the row from `about_controller.xml`/
   `AboutPresenter.kt` and added it to `settings_controller.xml`
   under the "About Foxhole Messages" row, reusing the
   `ic_favorite_black_24dp` heart icon and the same
   `about_support_title`/`about_support` strings — wired through
   `SettingsPresenter`'s existing generic `preferenceClicks()`
   handling, same as every other Settings row.
9. **Default "Auto-Compress MMS Image Attachments" to Automatic.**
   Currently defaults to `1000` (KB) — `Preferences.kt`:
   `val mmsSize = rxPrefs.getInteger("mmsSize", 1000)`. Change the
   default to `-1` (Automatic, `R.array.mms_sizes_ids`), which uses
   the carrier's actual reported `MMS_CONFIG_MAX_MESSAGE_SIZE` (and
   caps dimensions to the carrier's reported max width/height) instead
   of a guessed flat KB budget — confirmed via Erik's device logs that
   his carrier's real limit (1200KB) is larger than the 1000KB
   default, and that Automatic fixed visibly pixelated GIFs (GIFs have
   no quality knob, only resolution, so a bigger real byte budget means
   less forced downscaling). Same reasoning as the original 300→1000KB
   default bump earlier — just discovered Automatic is strictly better
   than any fixed number, not a specific KB value.

   **Done.** One-line default change, as planned.

Also fixed along the way, not part of the original 9-item list: the
notification icon (item 5) looked too small on-device after shipping —
scaled up 1.4x, see item 5's notes above. And per a follow-up ask, the
About screen's "Based on" row (which linked to the upstream
octoshrimpy/quik repo) was removed entirely — dropped the row,
`ExternalNavigator.showUpstreamRepo()` (now unused), and its two
strings.

**Shipped as `versionCode 2246` / `versionName '1.3.0'`** (semver minor
bump — Trash, MMS backup, and pinch-to-zoom are all new features).
Covers roadmap items 1, 2, 3, and 5–9 above. Item 4 (custom inbox
tabs) is deliberately not included — Erik wants to hold off on it for
now, so it stays pending for a future release.

Uploading the `v1.3.0` `.aab` to Play Console's closed testing track
failed: "Version code 2246 has already been used." Play tracks
versionCodes globally across every track (production, testing,
internal, even abandoned drafts) — Play Console's "Previous release"
panel only shows the last *live* release (2244/1.2.3), so this
conflict came from some other Play Console upload attempt outside
this repo's history, not from anything visible here. Since nothing in
the app actually changed, bumped **`versionCode` only, to `2247`**,
keeping `versionName '1.3.0'` — this deliberately breaks the usual
1:1 versionCode↔versionName pairing this project has followed for
every other release, but a Play-packaging-only retry doesn't warrant
a new public GitHub release/tag (`v1.3.0` already exists and is
public). Built via `build-and-release.yml` with `publish_release:
false` so it lands as a draft release rather than touching the
existing public `v1.3.0` tag/release — the `.aab` was pulled from
that run's `build-artifacts` CI artifact, same as always, and the
draft can be discarded.

## v2.x — Play Store release, obfuscation, and the traps found along the way

The app is live on Google Play as of the 2.x line. Current shipped
version is **`versionCode 2266` / `versionName '2.5.2'`**. (2.3.1 was
split across two versionCodes: the public GitHub release `v2.3.1`
carries 2259, and 2260 is the same tree with `minSdk` raised, built as a
draft for Play — see the minSdk note under Play Console notes.)
Everything between 1.3.2 and here was released through the normal
process above; what follows is the part worth carrying forward, not a
changelog.

### Obfuscation / R8 — why `proguard-rules.pro` looks the way it does

Play Console's Android vitals flagged "App optimization is below our
threshold — Obfuscation (1%)" with a **Feb 2027 deadline**. Root cause
was in `presentation/proguard-rules.pro`: a project-wide
`-dontobfuscate` plus a blanket `-keep class dev.octoshrimpy.quik.**
{ *; }`, which together meant R8 renamed essentially nothing
regardless of `minifyEnabled true`. Removing those took Play's number
1% → 19%, still under its 25% bar. A second pass removed three more
blanket keeps — `dagger.**`, `io.reactivex.**`,
`androidx.activity.result.**` — none of which were needed (Dagger 2
resolves at compile time into directly-referenced generated code;
RxJava and ActivityResultContracts are ordinary compiled calls, not
reflection). That took coverage to **93.5%**.

**Don't guess at this number again.** `.github/scripts/obfuscation_report.py`
computes it from R8's own `mapping.txt` during every release build and
writes it to the Actions job summary, along with a table of which
packages still hold unrenamed classes. Play's exact methodology isn't
published so their figure won't match exactly, but it makes the effect
of a keep-rule change visible in five minutes instead of a release
cycle.

Rules that must **stay**, each for a real reflection dependency:
- `dev.octoshrimpy.quik.model.**` — Realm reflects on model classes by
  exact name.
- `PhotoViewAttacher`'s private scale fields — `GalleryPagerAdapter`
  writes them reflectively to get around the library's public setter.
- **`* extends androidx.work.Worker` plus its `(Context,
  WorkerParameters)` constructor** — `InjectionWorkerFactory` rebuilds
  every Worker via `Class.forName(workerClassName)`, using the name
  **WorkManager persisted in its own database when the work was
  enqueued**. Renaming Workers orphans any work a previous version
  scheduled: its stored class name no longer resolves and that work
  fails forever. This was found the hard way — removing the blanket
  keep silently broke background work.

### WorkManager traps (all three cost a full diagnostic cycle each)

1. **`doWork()` exceptions are invisible.** WorkManager catches
   anything thrown out of `doWork()` into its own logcat output, which
   nobody capturing the in-app file log ever sees. A worker that
   crashed instantly and one that hung forever produce **byte-identical
   logs** — "started", then silence. Wrap `doWork()` in try/catch with
   `Timber.e`. `ClassifyExistingMessagesWorker` does this now; do the
   same in any new Worker.
2. **`ExistingWorkPolicy.KEEP` silently discards new requests** while a
   previous run under the same unique name is unfinished — and an
   interrupted run stays unfinished indefinitely. One early hang left
   "Sort existing messages" permanently dead: every subsequent tap, on
   every subsequent build, was dropped before reaching any worker code.
   User-initiated work should use `REPLACE`.
3. **Never derive a unique-work name from `class.simpleName`** — R8
   renames it, WorkManager persists it, and the name then changes
   between builds, orphaning already-scheduled work and registering a
   duplicate beside it. `HousekeepingWorker`/`ClassifyExistingMessagesWorker`
   use string literals for exactly this reason.

### Realm performance rule for anything batch-shaped

`MessageRepositoryImpl.getMessage(id)` opens a **fresh Realm instance
and calls `refresh()` on every single call**. That's fine one at a
time and catastrophic in a loop. The message-sorting backfill looked
up each pending message individually; over a full history it ground on
until WorkManager killed the worker, with no error — which is what
made "Sort existing messages" appear to do nothing across several
builds. Anything that touches a large set must do one query on one
Realm instance and write back in batched transactions, the way
`categorizeUnclassifiedMessages` / `tagOtpMessages` now do. Snapshot
with `.toList()` before writing: Realm queries are live, so writing the
field you filtered on drops rows out from under the iteration.

Related: resolve per-address lookups **once per address, not once per
message** (`MessageCategorizer.bulkCategorizer()`). `categorize()`
issues a cross-process contacts query, and every message in a thread
shares one address.

### Framework class collisions — `com.google.android.mms.ContentType`

`android-smsmms/` vendors its own `com.google.android.mms.ContentType`,
and **some OEM Android builds ship an internal class with that exact
fully-qualified name in `framework.jar`**. Parent-first classloader
delegation resolves calls to the framework's incompatible copy, giving
`NoSuchMethodError` at runtime on those devices only. This crashed the
Conversation Details screen in 2.2.0 (fixed in 2.2.1). The String
constants are safe — Kotlin inlines compile-time constants — but any
**method** call on that class is not. All three call sites
(`MmsPartExtensions`, `PduPersister`, `SmilHelper`) now use inline
`startsWith()` checks instead. If anything else in the vendored library
ever needs a `ContentType` method, inline it rather than calling it.

Note this class of bug is invisible to R8: ProGuard rules only affect
classes shipped inside the APK and have no bearing on framework
classes.

### Other real bugs worth remembering

- **`ContactRepositoryImpl.isContact("")`** built
  `content://com.android.contacts/phone_lookup/` — a trailing slash
  with nothing after it — which the contacts provider rejects with
  `IllegalArgumentException` rather than returning no rows. MMS
  messages routinely carry a blank address. It now short-circuits on a
  blank address. Anything that appends a user-supplied value to a
  provider URI should assume it can be empty.
- **Bulk paths need per-item error isolation.** `ReceiveSmsWorker`
  always caught classification failures per message and fell back to
  `UNCLASSIFIED`; the backfill didn't, so one bad row abandoned the
  whole run and left every conversation in Personal. That asymmetry is
  why receiving kept working while backfilling didn't.
- **OTP retention never deleted anything** because the backfill only
  ever set `category`, never `isOtp` — so messages sorted before the
  OTP feature existed were invisible to retention forever regardless of
  the retention setting. `tagOtpMessages` closes that, and
  `ClassifyExistingMessagesWorker` now applies retention immediately
  after tagging rather than leaving it to the daily job (otherwise a
  re-sort appears to do nothing for up to a day).

### Play Console notes

- The app is distributed via `.aab`, so **Play App Signing is active**:
  Google re-signs with its own key. Sideloaded builds (signed with
  `my-release-key.keystore`) and Play-delivered builds therefore have
  different signatures and **cannot update over each other** — Play
  shows "didn't come from Google Play" and offers Uninstall rather than
  Update. Switching a device between the two requires uninstall +
  reinstall; back up first (raw SMS/MMS survive in the system provider,
  but the app's own Realm data — categories, starred, Trash, sender
  rules, settings — does not).
- **Play automatic protection requires `minSdk` 24.** The 2.3.1 bundle
  was rejected on upload at `minSdk` 23 (the value this fork inherited
  from QUIK). Raised to 24 in **all five modules**, which spell it two
  different ways — `minSdk` in `common`/`domain`/`data`,
  `minSdkVersion` in `presentation`/`android-smsmms` — so grepping for
  one spelling finds only half of them, and missing a module is what
  broke the first targetSdk 34 attempt. This drops Android 6.0;
  existing users below API 24 keep what they have and stop receiving
  updates. The alternative, if that ever matters more, is turning the
  protection enhancement off in Console rather than lowering minSdk
  back.
- versionCode collisions have now happened **twice** (2246, 2253) from
  uploads with no trace in this repo's history. The established fix is
  a versionCode-only bump keeping the same versionName, built with
  `publish_release: false` so it lands as a draft and doesn't disturb
  the existing public tag.
- The `.aab` embeds R8's mapping file automatically, so Play Console
  crash reports stay readable now that the app is genuinely obfuscated
  — nothing to upload manually.
- **Native debug symbols**: `ndk { debugSymbolLevel 'FULL' }` was added
  to `presentation/build.gradle` in 2.3.0, but **Play Console still
  showed the no-symbols warning afterwards**, so treat this as attempted
  rather than done. A successful build only proves Gradle accepted the
  config. Unverified leads if it's ever worth chasing: Realm may ship
  its `.so` files pre-stripped, and no `ndkVersion` is declared, which
  can make AGP skip symbol extraction entirely. Checking the `.aab` for
  a `BUNDLE-METADATA/com.android.tools.build.debugsymbols/` entry would
  settle it. Never blocking, only affects how readable native crashes
  are in vitals.
- **Inline Installs** (Play Console → Advanced settings) was
  investigated and deliberately skipped — it's for other apps/sites
  triggering an install of this one, which doesn't apply here.
- **App optimization** (Play-side APK post-processing, same settings
  page) is off; low risk to enable, just never got turned on.
- **Contacts Permission policy — declaration owed before targetSdk 37.**
  Google emailed about this on 2026-10-02. It enforces from **Jan 27,
  2027**, but only against apps that **target Android 17 / SDK 37+** and
  use `READ_CONTACTS` without a Play Console declaration. This app
  targets 36, so it is **not in scope today** — it comes into scope the
  moment the targetSdk bump to 37 happens, which Play's annual
  requirement forces eventually (historically each August). The
  declaration must already be filed by then, and this project has been
  caught late by the 34, 35 *and* 36 deadlines, so file it early rather
  than at bump time. Declarations are open now: Play Console → Monitor
  and improve → Policy and programs → App content → Contacts Permission.

  **Declaring is the only viable option — migrating to the Android
  Contact Picker is not possible here**, and that is worth understanding
  before anyone suggests it as the "cleaner" route. The picker returns
  only contacts the user individually selects through a system UI. This
  app's central use of contacts is the reverse: a message arrives from a
  bare phone number and has to be resolved to a name and photo with no
  user interaction at all (`CursorToContactImpl`,
  `ContactRepositoryImpl`, the per-adapter `ContactCache`s). Recipient
  search when composing, conversation avatars, and the launcher
  shortcuts all need the whole address book too. There is no selective
  -access way to answer "who is this number?".

  The use case — a default SMS handler — is the canonical approved one,
  and Erik has already been through Play's *stricter* SMS/Call Log
  permissions declaration, which is the same shape of process. **Do not
  remove `READ_CONTACTS` from the manifest**; it would break name
  resolution across the entire app.

### Reflective Moshi + R8 — the emoji reaction outage (v2.3.1)

Removing the blanket keeps to satisfy Play's obfuscation threshold broke
three unrelated features at once, and all three failed **silently**. Any
type Moshi deserialises here goes through `KotlinJsonAdapterFactory`
(registered in `AppModule.provideMoshi`), which resolves properties
reflectively at runtime — so R8 decides what the JSON keys are. There is
no codegen: every one of these is `@JsonClass(generateAdapter = false)`
or unannotated, so the Moshi rules already in `proguard-rules.pro` (which
only keep generated `**JsonAdapter` classes) covered none of them.

- `EmojiPatternStrings` — every field nullable, every use null-safe, so
  an unresolved name yields an all-null object that registers **zero**
  patterns while logging exactly like a successful load. iPhone tapbacks
  arrived as plain "Liked …" text.
- `ChangelogManagerImpl.Changeset` — `versionName`/`versionCode` are
  non-null with no defaults, so it throws instead, and the what's-new
  dialog comes up empty.
- `BackupRepositoryImpl.Backup*` — no `@Json` names at all, so keys are
  the property names verbatim. Backups were written with renamed keys
  that aren't stable between builds, i.e. **unrestorable by any other
  version**. No visible symptom, because write and read inside one build
  agree with each other. Backups made by 2.2.0–2.3.0 are not restorable.

**Keeping the members was necessary but not sufficient**, and the reason
is worth remembering: `KotlinJsonAdapterFactory` only engages for a class
still carrying its `kotlin.Metadata` annotation. Without it Moshi quietly
falls back to its field-based adapter, which cannot see these `@Json`
names at all — Kotlin puts an annotation on a constructor `val` onto the
*parameter*, not the field. So the names are never consulted and the
object comes back null-filled no matter what the fields are called.
Hence `-keep class kotlin.Metadata { *; }`, which the changelog and
backup types still depend on.

`EmojiPatternStrings` no longer relies on any of that: the asset JSON is
read as a `Map<String, String>` and the patterns are pulled out by their
literal names (`parseEmojiPatternsJson`). String literals can't be
renamed. **Prefer this shape for anything parsed from a bundled asset** —
it removes the failure mode rather than warding it off with a keep rule.

Process notes, because this cost four build/sideload rounds:

- **A "loaded successfully" log proved nothing.** Twelve locales
  reporting as loaded was read as ruling obfuscation out; it only meant
  the files were *read*. Log a count of what actually landed, not that a
  step ran — `parseEmojiReaction` now prints the live pattern totals, and
  one integer (`reaction patterns=1`) ended days of speculation
  instantly.
- The reaction code was never at fault. It is untouched upstream code
  and worked exactly as written, with an empty pattern list handed to it.
- The one-shot reparse is driven by `EMOJI_REPARSE_VERSION` in
  `MainViewModel` + `Preferences.emojiReparseVersion`. Bump the constant
  to re-run it (the original `EmojiSyncNeeded` trigger is a migration row
  and fires once per install, permanently consumed). A preference rather
  than a schema bump, so rolling back to an earlier build stays possible.
  Fixing recognition does nothing for reactions already in threads
  without it. Verified: 30,099 messages scanned, 424 reactions parsed,
  422 matched to a target, 7.7s. The 2 misses are reactions whose
  original message is no longer in the thread — `findTargetMessage` only
  searches messages still present, so that's the floor, not a defect.

### Starring and pinning (v2.4.0)

Two asks that both turned out to be mostly built already — check before
rebuilding either.

**Pinning was already complete.** `Conversation.pinned` (indexed), the
`MarkPinned`/`MarkUnpinned` interactors, `markPinned`/`markUnpinned` on
the repo, and pinned-first sorting in `getConversationsBase` (the sort
array literally leads with `"pinned"`) are all upstream QKSMS and all
work. It was reachable by long-pressing a conversation and using the
toolbar pin icon; v2.4.0 only added a **Pin to top** row to the Details
screen so it's findable, and kept the long-press route.

**Starring was already per-message too** — `setStarred()` has always
written `isStarred` on exactly one message. What made it *look*
thread-wide was everything downstream: the Starred tab resolved each
starred message's `threadId` and listed the whole conversation, and
`MessagesAdapter` rendered no star at all, so a starred message was
visually identical to its neighbours. Worth remembering as a pattern:
the complaint was about presentation, and the data layer was innocent.

The fix makes **Starred the one inbox tab that isn't a conversation
list**, which is the thing to know before touching that area:

- `ConversationsPagerAdapter.TabPage` is a **sealed class**
  (`Conversations` / `Starred`), not the old data class that hardcoded
  `ConversationsAdapter`.
- `MainActivity` merges selection and swipe intents over
  `conversationTabPages` (the three category pages) only — the starred
  page has no selection mode, so `toggleSelectAll` no-ops on it rather
  than falling through to a conversation adapter.
- `MainState.starredMessages` is carried **separately from `tabData`**,
  since the types differ. It therefore needs merging into the live
  badge stream by hand; leaving it out means the Starred badge silently
  stops updating.
- `getStarredConversations`/`getUnreadStarredCount` moved off
  `ConversationRepository` onto `MessageRepository` as
  `getStarredMessages`/`getUnreadStarredCount` — neither was ever about
  conversations.

### Reactions to pictures — shipped but UNVERIFIED

Reported as "RCS emojis broke again", but it was never a regression:
reactions to **pictures have never worked**. The log proved it in one
line — `No reaction pattern matched (body length=14 ...)`, and 14 is
exactly `Loved an image`. That length also rules out Google Messages
formatting, which embeds invisible zero-width markers and could never be
that short, so it really is plain unquoted text.

Every pattern in all twelve locale files expects the message being
reacted to **in curly quotes**. React to a picture and there's nothing to
quote, so iOS sends `Loved an image` and the whole set misses.

The fix (commit `5f4dead0`) — **first shipped in v2.4.1, not v2.4.0**.
An earlier version of this note said "on master since v2.4.0", which was
wrong: the commit landed *after* the v2.4.0 tag, so no user had it until
2.4.1, and it went out unverified (see Status below). The 2.4.1 release
notes deliberately do not mention it, since they'd be claiming a fix
that was never confirmed:
- `en.json` patterns accept either the quoted message **or** a closed set
  of attachment phrases (`an image`, `a video`, `an audio message`,
  `a sticker`). The quoted group then comes back empty, which sets
  `ParsedEmojiReaction.targetsAttachment`.
- **A closed set, not a catch-all, on purpose.** A match sets
  `isEmojiReaction`, which *hides* the message — so a false positive
  silently disappears someone's real text. `Loved that movie!` and
  `I loved an image of that` are verified not to match. Don't loosen
  these into `Loved (.+)` without understanding that.
- `findAttachmentTarget` replaces text matching for these: the most
  recent attachment in the thread at or before the reaction's own date.
  iOS names the *kind* of attachment but never *which one*, so this is
  the only available signal, and it can pick the wrong picture when
  several arrive close together.
- `findTargetMessage` now takes `(reactionMessage, reaction, realm)`
  rather than `(threadId, text, realm)`, since it needs the date and the
  flag. Three call sites: receive, sync, reparse.

**Status: not device-verified.** Erik sideloaded and the `Loved an
image` message was still showing as text, but no log was captured, and
he chose to keep the change and stop rather than chase it — reactions on
text messages are the common case and those work. So treat this as
plausible-but-unproven. The most likely explanation is that the real
phrasing isn't in the closed set: only `an image` was ever
evidence-backed, the other three are informed guesses. One log line
would settle it — `No reaction pattern matched` means the phrasing is
wrong, `No attachment found in thread to attach reaction to` means
parsing worked and only the lookup missed.

### Saving voice messages (v2.4.1)

There was no reachable way to save a voice message. Attachments are saved
from the part **long-press context menu** (`R.menu.mms_part_menu`), which
does have a Save item — but the audio player fills its whole 280x140dp
card with a seek bar, a play button and a focusable title, and those
swallow the long press, so the menu never opens on an audio part. Images
have no such problem, which is why Save and Save all worked there and the
gap went unnoticed.

- The player has its own save button (`AudioBinder`), routed through
  `PartBinder.saveClicks` → `PartsAdapter` → `MessagesAdapter.partSaveClicks`
  → `ComposeView.messagePartSaveIntent` → `ComposeViewModel`, into the same
  `SaveImage` interactor the menu uses. `saveClicks` lives on `PartBinder`
  rather than `AudioBinder` so another part type with the same problem can
  reuse it.
- Audio is written to **Downloads/FoxholeMessages**, not the gallery —
  `savePart` falls through to `MediaStore.Downloads` for anything that
  isn't an image or video. The toasts say so: `audio_toast_saved` for audio,
  `gallery_toast_saved` otherwise. The context-menu Save item is retitled
  per part in `ComposeActivity.onCreateContextMenu`, because one static
  menu resource serves every attachment type.
- **Wording is "Save audio file", and that was a deliberate choice.** MMS
  carries nothing that distinguishes a voice recording from any other audio
  clip, so every audio attachment gets the same label. "Save voice message"
  was tried and reverted for exactly that reason.

Two silent failures found on the way, both fixed and both older than this
feature:
- `savePart()` returned null when `MimeTypeMap` had no extension for the
  mime type — which is exactly the voice-message case (`audio/amr` and
  friends). It now falls back to the mime subtype, then `bin`.
- `SaveImage` ignored `savePart`'s return value, so **every caller showed
  its "Saved" toast for a file that was never written**, photos included. It
  now throws on null, which skips the toast and logs via `Interactor`.

Device-verified: a received `audio/amr` part saved to
`content://media/external/downloads`. The `audio_toast_saved` wording was
confirmed building but shipped without a separate on-device check.

### Replying from a car (v2.4.2) — shipped but UNVERIFIED

Ask: mark a thread read when the user replies from their vehicle (a
Tesla). **Not device-verified; the fix is in 2.4.2 but the release notes
deliberately don't mention it.**

What was established, because two guesses were wrong first:
- A Tesla has no Android Auto. It uses Bluetooth messaging, so the
  notification Reply action (`RemoteMessagingReceiver`) is **not** its route.
  A build that logged that path (`Remote reply received for thread`) never
  logged it during a real car reply.
- `HeadlessSmsSendService` (RESPOND_VIA_MESSAGE) was the next guess and was
  also wrong for that build: its log line (`Respond-via-message for thread`)
  never appeared either. Confirmed the tested build was the one containing
  that line, so it isn't a stale-APK mix-up.
- What the logs *did* show: the reply was sent by the app's own pipeline
  (`sendNewMessages` logs "sending message(s)", and only `SendNewMessage`
  calls it), then `MessageSentReceiver` sent/delivered. So the reply reaches
  the app's send code by a route not yet identified.

The fix therefore doesn't depend on the route: `SendNewMessage` now calls
`MarkRead` for the thread(s) it sent to, and logs `Marking thread(s) … read
after sending`. Every sender in the app funnels through that interactor
(compose screen, notification reply, popup reply, respond-via-message).
Side effect: sending from the compose screen also marks the thread read,
which is normal messaging behaviour.

Not covered: if a car ever sends over Bluetooth *without* involving the app,
no app code runs and this does nothing (the app has no ContentObserver on the
SMS provider). If the `Marking thread(s) … read after sending` line is
absent from a log after a car reply, that is the case.

### External contribution: PR #3 (v2.4.2)

Merged `jloutsch`'s PR #3 (merge commit, authorship kept): blocking-rules
export/import (`BlockingRulesFile`), widget crash fix (`CODE_PACKAGE` replaces
`nonDebugPackageName`, since class names live under `dev.octoshrimpy.quik`
not the applicationId), `BlockThreadReceiver` `goAsync()` crash, invalid-regex
content filters no longer throw on the receive path, Auto-sort switch now
honoured (`MessageCategorizer.manualCategory`), Realm id race in
`blockNumber`/`createFilter`, plus a debug-only `DebugInjectSmsReceiver`
(per-build-type `BuildTypeReceiverModule`; `fdroid` is a build *type* here,
not a flavor, so release/fdroid/debug each get exactly one). Reviewed
line-by-line before merging; no new permissions, dependencies, workflows or
manifest entries outside debug. Its `CLAUDE.md` edits (link previews never
loaded because `INTERNET` is commented out; notification queries already
filter `deletedAt`) were checked against the code and are correct.

**Build workflow gotcha:** `build-and-release.yml` refuses any ref not already
in `master`. To build a PR before merging, push its head as a branch
(`git fetch origin pull/N/head:name`) and dispatch `build-on-pull.yml` on it;
that debug APK installs alongside the Play build.

### Custom inbox tabs (v2.5.0)

Device-verified. Roadmap item 4, finally built.

- **No Realm change.** Custom tabs live in the `customTabs` preference,
  serialized by `domain/.../util/CustomTabs.kt` as `id:urlEncodedName`
  entries (no JSON library, so nothing for R8/Moshi to break; garbage parses
  to nothing). Order is the `tabOrder` preference (comma-separated ids; tabs
  missing from it keep their default spot after listed ones). Neither is in
  backups. Caps: 10 tabs, 30-char names.
- `Tab` is now a class, not an enum, with equality by `id`. Built-in ids are
  the old enum names, so existing `tabTitle_<id>` rename prefs still work. A
  custom tab's `category` is its own id (`CUSTOM_<uuid>`), which is what gets
  stored in `Conversation.categoryOverride` and `SenderCategoryRule.category`
  - the existing "Move to..." mechanism, just with arbitrary strings.
- **Deleting a custom tab must un-sort first**: `clearCategoryOverride` and
  `removeRulesForCategory` run before the tab is dropped from prefs, else
  conversations with that override match no tab at all (PERSONAL's catch-all
  only covers an *empty* override).
- Pages are dynamic: `MainActivity.applyTabs` reuses pages for surviving tabs.
  Selection and swipes are bridged through `selectionSubject`
  (BehaviorSubject) / `swipeSubject` because the old fixed `Observable.merge`
  can't grow; do NOT `skip(1)` a page adapter's `selectionChanges`: it is a
  `BehaviorSubject.create()` with no initial value, so skipping swallows the
  first real long-press in that tab (2.5.0-2.5.2 bug: first hold in each tab
  selected the row but the toolbar menu didn't appear; fixed in 2.5.3). `ConversationsPagerAdapter`
  must detach its old `ItemTouchHelper` on rebind or swipes fire twice.
- UI: a + button pinned to the far right of the strip (not directly after
  Starred); long-press a tab for Rename / Move left / Move right / Delete
  (Delete custom-only). Reordering is a menu, not drag-and-drop (dragging
  inside TabLayout is unreliable).
- Limits: a
  rule pointing at a custom id makes `MessageCategorizer` return UNCLASSIFIED
  for new mail (the thread override still wins for placement).

**Shipped as 2.5.1 (versionCode 2265).** 2.5.0 had a launch bug: the first
`applyTabs` call at startup saw an empty page list and read it as "tab added",
so the app opened on the last tab (Starred). Fixed (`firstLoad` -> select
Personal). 2.5.0 was already approved on Play by the time the fix was ready
(an attempt to swap it out of review came too late), so this went out as a
normal patch release.

**2.5.2 (versionCode 2266): per-tab notification settings.** Custom tabs get
a row under Settings > Message Sorting > Notifications by category
(`customTabNotifications` container, filled by `MessageSortingController` on
every attach from `CustomTabs.parse(prefs.customTabs)`), opening the same
`CategoryNotificationActivity` with the tab id as the category. Deleting a tab
also `delete()`s its four `fh_*_<id>` prefs. Vibration/ringtone are still
unwired for every category, built-in or custom.

### Known gaps / open items

- **Android Auto**: two texts appeared in the car but never in the app's
  own thread. Unreproduced, no log captured yet. If it recurs, the
  in-app file logger is the tool (long-press About in Settings).
- **Per-category notification prefs**: notifications and previews are
  now honoured (`NotificationManagerImpl.categoryOf`, mirroring how the
  inbox tabs resolve a conversation's category). **Vibration and
  ringtone are still not wired** — per-conversation and per-category
  both exist and there's no reliable way to tell an explicitly-set
  per-conversation value from its default, so the precedence needs a
  product decision rather than a guess.
- **Empty `Conversation` rows** aren't cleaned up after all their
  messages are purged from Trash. Harmless — already invisible via the
  `lastMessage`/`draft` filter.
- **Predictive back** is opted out via
  `enableOnBackInvokedCallback="false"`; a real migration to
  `OnBackPressedCallback` is still owed eventually.
- **`IllegalArgumentException: You must call this method on a background
  thread`** fires repeatedly from the shortcut-creation path
  (`ShortcutManagerImpl`, via an RxJava main-thread scheduler — almost
  certainly a Glide `.get()` for the conversation avatar). It's caught
  and the shortcut still pushes, so it's cosmetic, but it's real and
  unfixed; it shows up several times per session in any captured log.
