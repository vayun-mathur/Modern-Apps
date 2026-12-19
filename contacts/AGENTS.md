# AGENTS.md — contacts/ (':contacts')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `contacts/` + allowed shared modules. Do not root-scan.

_Install: ./install contacts (dev by default)._
- Gradle: :contacts / dir: contacts/
- Package roots present: ui, data, domain, intents, platform, sync
- Entry files: MainActivity.kt (sole launcher; routes watches to WearMainActivity), Route.kt, Navigation.kt, ui/WearMainActivity.kt
- Deps: :library:wearlink, :library:xr, Wear Compose (material + foundation), androidx.work — plus contacts provider + account framework
- Metadata: metadata_data/contacts.md (present)
- Rust: no / screenshotTest: yes

## Overview
**Purpose:** Offline system contacts app — Google Contacts replacement minus cloud sync; handles system pick/view/edit/create intents, vCard import/export, SIM contacts, groups.
**Key features:**
- List/detail/edit with groups (create/rename/delete on the Groups tab), favorites, photo crop, birthdays/dates, per-account storage via `platform/Authenticator`
- vCard import/export + SIM import; quick actions into WhatsApp/Telegram; assistant read/add via `intents/`
- WhatsApp/Signal/Telegram provider accounts (`data/MessengerAccounts`) never appear in Settings or as contacts; their data rows only join a visible contact through the provider aggregate for call/message actions
- Optional calendar birthday sync (`CalendarSyncHelper` + `CalendarWorker`); everysync is the sync story, not this app
**Architecture / data-flow:** `ui/` list/detail/edit pages (+ `ui/dialogs/`) → `platform/ContactViewModel` (+ split `Accounts`/`Draft` helpers, `ContactsUiContract`) → `data/` models over the system contacts provider (`Contact`/`ContactGroup`, `ContactPrefill`, `SimContacts`); persistence is the provider, not Room — there is no database here. Tab launches start on `Route.Loading` (`ui/ContactsLoadingScreen.kt`, keeping the bottom nav bar, search bar, toolbar actions, and add FAB visible with `LazyListScaffold(isRefreshing = true, refreshEnabled = false)` and an empty list body) via `rememberLoadingNavBackStack` until `ContactViewModel.hasLoadedContacts` flips true, then crossfade (`LoadingPage()`) to the target tab without flashing an empty state. Cold startup runs in two phases via `ContactSourceLoader.loadContactsTwoPhase`: Phase 1 (`Contact.getAllContactsFast`) queries `ContactsContract.RawContacts` plus `StructuredName` rows and `PHOTO_THUMBNAIL_URI` only (skipping `DATA15` photo BLOB reads, Base64 encoding, and other detail mimetypes) in parallel with SIM contacts, publishes the list (`hasFullDetails = false` on device rows), and flips `hasLoadedContacts` immediately while visible avatars decode `content://` thumbnails lazily via `ContactViewModel.decodePhoto`; Phase 2 (`Contact.getAllContacts`, filtered to the supported detail mimetypes) then hydrates full details, photos, search haystack fields, and group memberships in place and flips `hasHydratedContacts` (gating Wear snapshot publishing and foreground refreshes). Detail, edit, transfer, and VCF share paths load full details on demand via `Contact.getContact` if invoked while a row still has `hasFullDetails = false`. Subsequent refreshes run single-phase full loads directly so hydrated rows never regress. Groups are system-provider groups (`ContactsContract.Groups`, referenced by id from membership rows); renaming a group updates only its `TITLE` via `platform/ContactViewModelGroups.renameGroup` (name rules in `domain/GroupRename`: trimmed, non-blank, duplicate titles allowed like create), so memberships are preserved. Groups do not appear in the watch snapshot, so renaming is phone-only and the watch list is unaffected.
**Entry points + reading order:** `MainActivity.kt` → `ui/ContactListScreen.kt` → `ui/ContactDetailsPage.kt` → `ui/EditContactPage.kt` → `platform/ContactViewModel.kt` → `data/Contact.kt`.

## One APK, two form factors (phone + watch)
This module is the single Contacts APK for phones and watches: same
`applicationId = "com.vayunmathur.contacts"` and signing on both.
The manifest deliberately declares no
`android.hardware.type.watch` feature (required=true would block
phones; required=false is disallowed for this feature), plus
touchscreen not-required and
`com.google.android.wearable.standalone=false`; distribution is
sideload/F-Droid, not Play's watch channel, so the APK installs on
phones and watches alike. `platform/FormFactor.kt`
reads `PackageManager.FEATURE_WATCH` at runtime: `MainActivity` (the
sole launcher entry) forwards watches to `ui/WearMainActivity` before
any phone state loads; phones get the list/detail/edit UI. The watch
activity has no launcher entry of its own (`exported=false`). The watch-related receivers are the conduit sync-trigger and
open-on-phone receivers in `sync/` (both `CONDUIT` signature permission).

## Android XR (same APK on headsets)
The build-logic app convention injects `android.software.xr.api.spatial` plus the XR controller/hand-tracking/eye-tracking input features, all `required="false"`, and `PROPERTY_XR_ACTIVITY_START_MODE=XR_ACTIVITY_START_MODE_FULL_SPACE_MANAGED` into the merged manifest (nothing XR is hand-written in this module's manifest). `MainActivity.Content` wraps the permission gate hosting `MainContent`/`Navigation` in `:library:xr`'s `SpatialAppHost`: on headsets with spatial UI the contacts UI renders in a spatial panel; everywhere else it renders directly, unchanged. The watch routing in `MainActivity.onCreate` runs before any of this, so the watch experience is untouched.

## Wear sync (Watch conduit client)
**Protocol:** shared wire types live in `:library:wearlink` at `com.vayunmathur.library.wearlink.contacts.WearContactsProtocol`; the golden-JSON test in this module (`domain/WearContactsProtocolTest`) pins the shared code's wire format.
- Snapshot: phone -> watch as chunked conduit data items plus a manifest (`/contacts/snapshot/...`); each row carries capped phones/emails, the messenger platforms the phone joins for that contact (call/message/video, `WearContactPlatforms`), and a downscaled photo (`photoBase64`: ≤96 px, ≤8,192 decoded bytes per contact, ≤512,000 decoded photo bytes per snapshot; absent/too-large degrades to the letter avatar); watch state: watch -> phone (`/contacts/watch-state`); snapshot request, call/message/video/email handoff (with platform + contact id, phone re-joins provider rows), and contact delete (`/contacts/delete`, phone deletes from the provider book and republishes) are watch -> phone conduit messages.
- **Transport: Watch conduit client** — phone side `sync/WearContactsSync.kt` and watch side `sync/WearLinkBridge.kt` (with `sync/WearWatchStatePublisher.kt` publishing watch state / requests / handoffs) use `WearLinkClientNode` (Messenger to the Watch app's `watch_conduit` service, appId `contacts`); this app owns no RFCOMM link and holds no Bluetooth permission for this channel, so neither entry activity prompts for Bluetooth. With the Watch app absent the node reports `NotInstalled`/`Unavailable` and the sync stays idle and never crashes the phone UI; snapshots republish on conduit `Connected` and on book changes.
- **Push triggers:** the snapshot publish runs on (1) the phone Watch app's scheduled sync-trigger intent (`sync/ConduitSyncTriggerReceiver`, exported only under the `CONDUIT` signature permission, ignored on watches, invoking the singleton `WearContactsSync.get(context).awaitBoundAndPublish()` inside `goAsync()` — no UI, no prompt), (2) book changes (immediate IO publish from `MainActivity` once `hasHydratedContacts` is true, including empty snapshots), and (3) conduit `Connected`. The watch side asks for a snapshot on conduit `Connected` while its local book is empty (`sync/WearLinkBridge`), in addition to empty-first-launch requests. Its user-data mutations are call/message handoff requests (TTL-stamped), immediate watch-state publish (on snapshot completion), and delete requests via `WearWatchStatePublisher` (dispatched on `WearLinkBridge`'s process-wide scope with optimistic local removal). Snapshots arriving while the watch process is dead land in the watch conduit's persistent store and replay on registration; the watch copy itself persists atomically in `data/WearContactsStore`.
- **Open on phone:** the watch request (`/<appId>/open-on-phone` conduit message carrying the contact id; camera: `OPEN_ON_PHONE` op) is handled live by the sync message listener when this app is registered, and otherwise the phone conduit host broadcasts `OpenOnPhoneContract.ACTION` (package-addressed, `CONDUIT` signature permission) to `sync/OpenOnPhoneReceiver`, which launches `MainActivity` as a new task — no phone process needs to be running first — and `MainActivity` deep-links `OpenOnPhoneContract.EXTRA_ENTITY_ID` to `Route.ContactDetail`.

## Watch experience (in this module)
- `ui/WearMainActivity` (a `WearShellActivity`) gates upfront via `WearPermissionsGate` on `CALL_PHONE` on watches with `FEATURE_TELEPHONY` (empty on non-telephony watches), then routes `ui/WearRoute` over the contact list and a detail carrying the contact id.
- `ui/WearContactsApp` dispatches that route to `ui/WearContactListScreen` (local search over the synced copy; photo/letter avatar per row) and `ui/WearContactDetailScreen` (photo/letter avatar plus the phone-parity call, message, video call and email actions — system and WhatsApp/Signal/Telegram/Meet platforms — filtered by `WearActionPolicy` to only what this watch can complete itself or hand off to a reachable phone; no dead taps, via `platform/WearDeviceCapabilities` including the Meet video-handler probe; Open on phone is the last action button, followed only by the red Delete contact button, which asks the phone to delete the contact after an inline confirmation).
- Watch state persists in `data/WearContactsStore` (`contacts_snapshot.json` + `contacts_manifest.json` in filesDir).
- Watch listing screenshots are the `group = "wear"` previews in `src/screenshotTest/.../ui/WearMetadataPreviews.kt`, collected by `:contacts:metadata` into `metadata_data/photos/contacts/wear/`; phone shots use the `phone` bucket.
**Gotchas:**
- Contact load is per-source isolated (`data/ContactSourceLoader`): on cold startup, Phase 1 (`Contact.getAllContactsFast`) and SIM contacts publish independently under a per-source timeout and flip `hasLoadedContacts` as soon as Phase 1 lands; Phase 2 (`Contact.getAllContacts`) then hydrates full details and photos without re-querying SIM, keeping the Phase-1 list intact if full hydration throws or times out, and the one-time migrations plus provider-accounts/default-account refresh run after that under the same timeout — a throwing or never-answering SIM/provider source reads as empty for that source only and never blanks the list or holds the loading state. A timeout only stops the wait: a source that lands late still publishes the completed merge (a stale late result from a superseded load is dropped), so a slow-but-healthy provider never reads as a permanently empty book
- SIM contacts are per-entry: `data/SimContacts` deduplicates only re-reads of the same raw ICC `_id` on the same subscription (content key only when `_id` is absent), and `simContactsAsContacts` assigns occurrence-distinct synthetic ids in cursor order so content-identical rows display, edit and delete separately; `findBackingSimContact` resolves those occurrence ids to their own backing row. SIM projections carry the raw ICC `_id` as `Contact.simIndex` (null otherwise), shown as a labelled row in `ContactDetailsScreen` via `SimIndexSection`
- SIM email rows in the contacts provider hold the ICC delimited string verbatim (trailing `,` separator, possibly EF padding); `data/SimContacts` normalisation decodes them on read and re-encodes them on write for SIM accounts only (the app's virtual ADN account and provider-registered SIM accounts), never for device/cloud accounts
- SIM sync triggers: ContactsContract and ADN content observers, the subscription (SIM swap) listener, a foreground re-read on resume (`refreshOnForeground` — external SIM edits fire no observer, so without it only a SIM swap refreshed them), pull-to-refresh on the list, and a delayed convergence re-read after every SIM write path (save, delete, move, VCF import, add-phone); there is no polling
- Write paths go through the contacts provider + account (`platform/`), not a local DB — account picker dialogs matter. The one local store is `data/ContactsPrefs` (SharedPreferences): SIM favourites only, since ADN has no STARRED; editing a SIM row may change its content-fallback key and keys are not migrated
- `MainActivity` + `intents/MainActivityIntentHelpers` validate incoming VIEW/EDIT/INSERT/PICK/VCF intents (restricting contacts lookup URIs to the system contacts provider and rejecting private-storage or non-local VCF URIs) before routing to `ImportVcfScreen`, `ContactListPick`/`ContactItemPick`, or detail/edit flows
- Shared VCF exports are written under `cacheDir/shared_vcf/` and exposed via `FileProvider` (`res/xml/provider_paths.xml` scoped strictly to `shared_vcf/`)

## Key files
### Root + platform/ — entry, ViewModel, and account framework
- com/vayunmathur/contacts/MainActivity.kt
- com/vayunmathur/contacts/Route.kt
- com/vayunmathur/contacts/Navigation.kt
- com/vayunmathur/contacts/platform/Authenticator.kt
- com/vayunmathur/contacts/platform/FormFactor.kt — watch detection (`FEATURE_WATCH`)
- com/vayunmathur/contacts/platform/WearDeviceCapabilities.kt — watch telephony/handler/reachability probe
- com/vayunmathur/contacts/platform/ContactViewModel.kt
- com/vayunmathur/contacts/platform/ContactViewModelAccounts.kt
- com/vayunmathur/contacts/platform/ContactViewModelDraft.kt
- com/vayunmathur/contacts/platform/ContactViewModelDraftMerge.kt
- com/vayunmathur/contacts/platform/ContactViewModelGroups.kt
- com/vayunmathur/contacts/platform/ContactViewModelMigration.kt
- com/vayunmathur/contacts/platform/ContactViewModelSim.kt
- com/vayunmathur/contacts/platform/ContactViewModelTransfer.kt
- com/vayunmathur/contacts/platform/ContactViewModelVcf.kt
- com/vayunmathur/contacts/platform/ContactsUiContract.kt
- com/vayunmathur/contacts/platform/PackageUtils.kt
### domain/ — pure contact sorting and group rules
- com/vayunmathur/contacts/domain/ContactSorting.kt
- com/vayunmathur/contacts/domain/GroupRename.kt
### data/ — provider-backed models and vCard I/O (no Room)
- com/vayunmathur/contacts/data/Contact.kt
- com/vayunmathur/contacts/data/ContactDetailsQuery.kt
- com/vayunmathur/contacts/data/ContactFastQuery.kt
- com/vayunmathur/contacts/data/ContactSourceLoader.kt
- com/vayunmathur/contacts/data/CropPhotoLoader.kt
- com/vayunmathur/contacts/data/MessengerAccounts.kt — messenger account types hidden from UI, kept only for aggregate joins
- com/vayunmathur/contacts/data/ContactGroup.kt
- com/vayunmathur/contacts/data/ContactPrefill.kt
- com/vayunmathur/contacts/data/SimContacts.kt
- com/vayunmathur/contacts/data/ContactsPrefs.kt — the module's single preferences owner (SharedPreferences); holds the favourite-SIM overlay keyed by subscription + raw ICC `_id` (content fallback when no `_id`), applied in `simContactsAsContacts` and persisted in the SIM save path since ADN has no STARRED
- com/vayunmathur/contacts/data/VcfUtils.kt
- com/vayunmathur/contacts/data/VcfParser.kt
### sync/ — calendar sync and Watch conduit bridge
- com/vayunmathur/contacts/sync/CalendarSyncHelper.kt
- com/vayunmathur/contacts/sync/CalendarWorker.kt
- com/vayunmathur/contacts/sync/ConduitSyncTriggerReceiver.kt
- com/vayunmathur/contacts/sync/OpenOnPhoneReceiver.kt
### ui/ + ui/dialogs/ — list/detail/edit/import
- com/vayunmathur/contacts/ui/ContactsLoadingScreen.kt — startup `Route.Loading` screen keeping home search bar, toolbar actions, and FAB visible while `hasLoadedContacts` is false
- com/vayunmathur/contacts/ui/ContactListScreen.kt
- com/vayunmathur/contacts/ui/ContactList.kt
- com/vayunmathur/contacts/ui/ContactSectionScroller.kt — slim fixed-size (`30×38dp`, `inverseSurface`, `titleLarge`) list fast-scroll badge; auto-hides after 1.5s of scroll inactivity, excludes system edge back gestures around the badge while visible, and reappears on scroll/drag; its travel and drag scale exclude the FAB zone (respecting `LocalHostOwnsBottomInsets` and `hasFab`) and map 0..1 across the padded/spaced list height via `ContactSectionScrollerMath.kt` so dragging reaches the true list end above the FAB
- com/vayunmathur/contacts/ui/ContactSectionScrollerMath.kt — pure FAB-zone travel, pointer-y mapping, and content-viewport/spacing-aware scroll progress/target helpers for `ContactSectionScroller`
- com/vayunmathur/contacts/ui/ContactItem.kt
- com/vayunmathur/contacts/ui/ContactListPick.kt
- com/vayunmathur/contacts/ui/ContactItemPick.kt
- com/vayunmathur/contacts/ui/GroupedContactSection.kt
- com/vayunmathur/contacts/ui/GroupsPage.kt
- com/vayunmathur/contacts/ui/GroupsScreen.kt
- com/vayunmathur/contacts/ui/FavoritesHeader.kt
- com/vayunmathur/contacts/ui/LetterHeader.kt
- com/vayunmathur/contacts/ui/AvatarColors.kt
- com/vayunmathur/contacts/ui/ContactUiHelpers.kt
- com/vayunmathur/contacts/ui/ContactDetailsPage.kt
- com/vayunmathur/contacts/ui/ContactDetailsScreen.kt
- com/vayunmathur/contacts/ui/ContactDetailsHeader.kt
- com/vayunmathur/contacts/ui/ContactDetailsRows.kt
- com/vayunmathur/contacts/ui/ContactDetailsSections.kt
- com/vayunmathur/contacts/ui/ContactDetailsComms.kt
- com/vayunmathur/contacts/ui/ContactDetailsFormat.kt
- com/vayunmathur/contacts/ui/EditContactPage.kt
- com/vayunmathur/contacts/ui/EditContactNameSection.kt
- com/vayunmathur/contacts/ui/EditContactPhotoSection.kt
- com/vayunmathur/contacts/ui/EditContactAccountSection.kt
- com/vayunmathur/contacts/ui/EditContactBirthday.kt
- com/vayunmathur/contacts/ui/EditContactDateDetails.kt
- com/vayunmathur/contacts/ui/EditContactDetailGroups.kt
- com/vayunmathur/contacts/ui/EditContactGroupSection.kt
- com/vayunmathur/contacts/ui/CropPhotoScreen.kt
- com/vayunmathur/contacts/ui/CropPhotoSection.kt
- com/vayunmathur/contacts/ui/NamePrefixChooser.kt
- com/vayunmathur/contacts/ui/NameSuffixChooser.kt
- com/vayunmathur/contacts/ui/ImportVcfScreen.kt
- com/vayunmathur/contacts/ui/InsertOrEditContactScreen.kt
- com/vayunmathur/contacts/ui/SettingsPage.kt
- com/vayunmathur/contacts/ui/dialogs/AddAccountDialog.kt
- com/vayunmathur/contacts/ui/dialogs/AddToGroupDialog.kt
- com/vayunmathur/contacts/ui/dialogs/EventDatePickerDialog.kt
- com/vayunmathur/contacts/ui/dialogs/EventDeleteConfirmDialog.kt
- com/vayunmathur/contacts/ui/dialogs/AddGroupDialog.kt
- com/vayunmathur/contacts/ui/dialogs/RenameGroupDialog.kt
- com/vayunmathur/contacts/ui/dialogs/DeleteGroupDialog.kt
- com/vayunmathur/contacts/ui/dialogs/DeleteSelectedContactsDialog.kt
### Watch experience (ui/ + data/ + sync/)
- com/vayunmathur/contacts/ui/WearMainActivity.kt — watch entry (WearShellActivity, exported=false)
- com/vayunmathur/contacts/ui/WearRoute.kt, WearContactsApp.kt, WearContactListScreen.kt, WearContactDetailScreen.kt
- com/vayunmathur/contacts/data/WearContactsStore.kt — watch snapshot store + reassembler
- com/vayunmathur/contacts/data/WearContactPhoto.kt — phone-side photo downscale into the snapshot caps
- com/vayunmathur/contacts/ui/WearContactAvatar.kt — watch photo/letter avatar (list + detail)
- com/vayunmathur/contacts/sync/WearContactsSync.kt — phone conduit client node; snapshot publish (platforms + photo per contact), watch-state receive, request/handoff handling (call/message/video/email, messenger-aware)
- com/vayunmathur/contacts/sync/WearLinkBridge.kt — watch conduit client node; snapshot receive into the store reassembler
- com/vayunmathur/contacts/sync/WearWatchStatePublisher.kt — watch state / request / handoff publisher over the conduit client
### intents/ — assistant IPC and intent validation
- com/vayunmathur/contacts/intents/GetIntent.kt
- com/vayunmathur/contacts/intents/InsertIntent.kt
- com/vayunmathur/contacts/intents/MainActivityIntentHelpers.kt

## Verify (this module only)
```
./gradlew :contacts:compileDevKotlin
./gradlew :contacts:lint :contacts:lintVitalRelease :contacts:testDevUnitTest
./gradlew :contacts:checkMetadata
```
