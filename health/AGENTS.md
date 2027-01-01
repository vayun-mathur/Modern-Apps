# AGENTS.md — health/ (':health')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `health/` + allowed shared modules. Do not root-scan.

_Install: ./install health (dev by default)._
- Gradle: :health / dir: health/
- Package roots present: ui, data, domain, platform, service, notifications, intents, sync
- Entry files: MainActivity.kt, Route.kt (sealed nav destinations incl. DialogPage dialog routes), Navigation.kt + ui/NavigationEntries.kt
- Deps: :library:room, :library:xr, :sdk:openassistant
- Metadata: metadata_data/health.md (present)
- Rust: no / screenshotTest: yes

## Overview
**Purpose:** Offline health-metric manager (Google Fit replacement) — activity/vitals/body/exercise/sleep/hydration/nutrition plus FHIR medical records, backed by Health Connect. No account, no cloud sync.
**Key features:**
- Per-metric dashboards with charts/history (`GenericLineChart`/`GenericBarChart`, hypnogram for sleep), screen-level `Available` / `All` toggle on Today (`TodayFilterToggle`, defaulting to `Available` so empty/zero metrics and sections stay hidden until `All` is selected), and wide-screen two-column/grid layouts on expanded windows (`isExpandedWidth()` / `DesktopMaxWidthContainer`)
- Medications carry their own dosage timing (dose times/repeat) and an optional planned end date (shown only while Taking), with reminders as an on/off toggle on the medication record (`DoseScheduler`, `DoseSoundService`, boot-rescheduled; reminders fire per the medication timing and stop after its planned end date — there is no separate reminder schedule/end date); vaccinations from bundled CVX, drugs/conditions/labs from bundled `ReferenceCatalog` (RxNorm/ICD-10-CM/LOINC); card attachments (PDF/photo)
- Food logging against a bundled offline database (`FoodDatabase` / `FoodSearchAPI`); lab PDF import via on-device OpenAssistant vision extraction; platform backup via `AppBackupAgent`
**Architecture / data-flow:** Dialogs that act on a record/metric are `Route.…Dialog` destinations (`DialogPage()` entries in `ui/NavigationEntries.kt`) pushed from clicks, with stateless content under `ui/dialogs/`; the ingredient search→quantity chain in `RecipeEditorPage` is the one local exception (see its `DIALOG LOCAL EXCEPTION` marker). Screenshot coverage lives in `src/screenshotTest` `MetadataPreviews` (stateless screens: Today/Nutrition/Body/metric detail/nutrition breakdown/recipe list+editor/sleep/exercise + date-time and simple dialog routes); VM-draft routes are exempted per-route in `Route.kt`. `ui/` Today + record pages → `platform/HealthViewModel` and `platform/MedicalViewModel` (+ per-area `Medical*Ops`) → `data/HealthRepository` over Room (`Record`, `MedicalRecords`; dosage timing/planned end/reminder toggle are columns on `MedicationEntry`) synced with Health Connect (`sync/HealthSyncWorker`, `data/HealthAPI`, `platform/PersonalHealthRecords`); `data/HealthPrefs` is the single preferences owner (`"sync"` SharedPreferences + Health Connect changes token in DataStore, with corruption recovery); `domain/` holds pure FHIR (Observations, Medication, Immunization, Allergy/Condition), `LabExtraction` + `LabTestCatalog`, `MeasuredValues`, and `DoseSchedule`; `intents/` holds `GetMetricSummaryIntent` and `HealthIntentContract` (validated intent and storage-filename contracts); reminders flow `DoseScheduler` (armed per medication) → receivers (`DoseReceiver`, `DoseActionReceiver`, `HealthBootReceiver`, each bounding `goAsync()` with a 9 s timeout and cancelling its scope in `finally`) → `DoseReminderActivity` + `service/DoseSoundService`. DB is v14 (migration 13→14 adds `LabDocument`, `LabTestCatalogEntry` and `LabResultEntry.sourceDocumentId/sourcePage/panel`). Lab PDF import: Medical tab FAB → `MedicalLabImportOps.startLabPdfImport` stores the PDF in `files/lab_documents/` (backed up via `AppBackupAgent`), renders pages health-locally with platform `PdfRenderer` (`LabPdfRenderer` into `cache/lab_import_pages/`, narrowed in `res/xml/file_paths.xml`), renders at 1024 px, caps at 50 pages with the cap reported in review failures, extracts per page via `sdk:openassistant` `generateJsonWithImages` + `domain/LabExtraction` schema/clamping, and writes only on confirm in `Route.LabImportReview` (dedupe by normalized test+date+value; unmatched tests become `LabTestCatalogEntry` rows). Deleting a PDF keeps its results, whose source link then reports it gone.
**Entry points + reading order:** `MainActivity.kt` → `ui/TodayPage.kt` → `platform/MedicalViewModel.kt` → `data/HealthRepository.kt` → `domain/FhirRecords.kt` → `platform/DoseScheduler.kt`.
**Gotchas:**
- Day views use half-open local-calendar ranges (`HealthChartData.dayRange`, DAO `startTime in [start, end)`, bucketed by start): DST days are 23/25h, midnight point records belong to the new day, and intervals crossing midnight count on their start day. Day-tab line metrics average their hourly averages; bar metrics sum their hourly sums; basal metabolic rate (stored kcal/day) is an averaged line metric, while Today hydration converts stored litres to ml. Week views, weekly date-range headers, weekly chart/history slots, monthly weekly buckets (`HealthAPI.PeriodType.Weekly`), and medication weekly day-of-week toggles follow the locale/regional first day of the week via `:library`'s `localeFirstDayOfWeek(locale)` (`HealthChartData.firstDayOfWeekOffset` / `startOfWeek`), while `DoseSchedule`'s persisted `daysOfWeek` bitmask stays bit 0 = Sunday. Month/year tabs bucket bar metrics into weekly/monthly sums; across week/month/year tabs, bar-metric per-day averages divide the period total by elapsed calendar days up through `today` (`HealthChartData.elapsedDaysInPeriod`: full period for past periods, inclusive elapsed days for the current period, 0 for future periods), future (`date > today`) history rows and bar-chart active slots (`HealthChartData.activeSlotCount` / `GenericBarChart.activeBarCount`) are omitted while full calendar X-axis labels stay readable, and weekly/monthly history-row goals scale the daily goal by the elapsed days each bucket covers (line metrics keep averaging and comparing bucket averages directly).
- `util/` is NOT a closed package root — all files live under the closed roots (`data/`, `domain/`, `platform/`, `sync/`, `service/`, `notifications/`, `intents/`, `ui/`).
- Medical data is dual-homed (Room + Health Connect) — writes must update both or they diverge.
- Dose reminders need the boot path re-armed like clock alarms; sound runs through a foreground service.
- `data/HealthPrefs` is the only preferences owner; never open `SharedPreferences` or `DataStoreUtils` directly elsewhere in `health/`.

## Android XR (same APK on headsets)
The build-logic app convention injects `android.software.xr.api.spatial` plus the XR controller/hand-tracking/eye-tracking input features, all `required="false"`, and `PROPERTY_XR_ACTIVITY_START_MODE=XR_ACTIVITY_START_MODE_FULL_SPACE_MANAGED` into the merged manifest (nothing XR is hand-written in this module's manifest). `MainActivity.Content` wraps `Navigation` in `:library:xr`'s `SpatialAppHost`: on headsets with spatial UI the health UI renders in a spatial panel; everywhere else it renders directly, unchanged.

## Key files
### Root — entry
- com/vayunmathur/health/MainActivity.kt
- com/vayunmathur/health/Route.kt — `Loading` startup route plus Today/Nutrition/Body/Medical, detail, and `DialogPage` dialog destinations
- com/vayunmathur/health/Navigation.kt — `rememberLoadingNavBackStack` startup `Route.Loading` gated on `HealthViewModel.hasLoaded` (resolves to `Route.Today`), `SwipeRouteHost(loadingRoute = Route.Loading)` recipe-tab host, and `HealthBottomBar` shown only on top-level routes (hidden on pushed detail/editor routes)
### data/ — Room entities, prefs, catalogs, repository
- com/vayunmathur/health/data/HealthPrefs.kt — single preferences owner (`"sync"` SharedPreferences PHR data source cache, `"ui"` SharedPreferences Today Available/All filter preference, + DataStore Health Connect changes token) with corruption recovery
- com/vayunmathur/health/data/HealthRepository.kt
- com/vayunmathur/health/data/HealthDatabase.kt — `HealthDatabase`, migrations, `DB_NAME` (`passwords-db`), and `healthDbConfigs` shared by the backup agent
- com/vayunmathur/health/data/Record.kt — `Record`, `RecordType`, embedded payloads, and `HealthDao`
- com/vayunmathur/health/data/HealthConverters.kt — non-throwing Room type converters (`Converters`)
- com/vayunmathur/health/data/HealthAPI.kt — Health Connect fitness mirror + period aggregation
- com/vayunmathur/health/data/HealthConnectRecords.kt — Health Connect permissions + record class list
- com/vayunmathur/health/data/StoredUnit.kt + TypedRecords.kt — unit-safe typed scalar record factories
- com/vayunmathur/health/data/NutritionScaling.kt
- com/vayunmathur/health/data/MedicalRecords.kt
- com/vayunmathur/health/data/FoodModels.kt
- com/vayunmathur/health/data/FoodDatabase.kt + FoodSearchAPI.kt — offline bundled Open Food Facts database
- com/vayunmathur/health/data/ReferenceCatalog.kt — offline bundled RxNorm/ICD-10-CM/LOINC catalogue
- com/vayunmathur/health/data/VaccineCatalog.kt — offline bundled CVX vaccine catalogue
### domain/ — pure FHIR, lab extraction, units, dose schedule (no Android)
- com/vayunmathur/health/domain/FhirRecords.kt
- com/vayunmathur/health/domain/FhirObservations.kt
- com/vayunmathur/health/domain/FhirMedication.kt
- com/vayunmathur/health/domain/FhirImmunization.kt
- com/vayunmathur/health/domain/FhirAllergyCondition.kt
- com/vayunmathur/health/domain/FhirJson.kt
- com/vayunmathur/health/domain/LabExtraction.kt + LabTestCatalog.kt
- com/vayunmathur/health/domain/MeasuredValues.kt
- com/vayunmathur/health/domain/DoseSchedule.kt
- com/vayunmathur/health/domain/SocialHistoryQuestions.kt
### platform/ — ViewModels, medical ops, stores, reminders, backup
- com/vayunmathur/health/platform/HealthViewModel.kt + HealthViewModelState.kt + HealthUiContract.kt + HealthChartData.kt + Utils.kt — `ensureInitialLoad` gates `hasLoaded` on three batched Room queries for `Route.Today` (grouped daily scalar aggregates, combined nutrition summary, and Today's four visible vitals: sleep, blood pressure, SpO2, resting HR), while the remaining 11 Body-tab/secondary point-in-time metrics load in a separate background query
- com/vayunmathur/health/platform/HealthConnectAvailability.kt — SDK availability probe and store installer routing
- com/vayunmathur/health/platform/MedicalViewModel.kt + MedicalMirror.kt
- com/vayunmathur/health/platform/MedicalClinicalOps.kt
- com/vayunmathur/health/platform/MedicalImportOps.kt
- com/vayunmathur/health/platform/MedicalLabImportOps.kt
- com/vayunmathur/health/platform/MedicalMedicationOps.kt
- com/vayunmathur/health/platform/MedicalProfileOps.kt
- com/vayunmathur/health/platform/MedicalVaccinationOps.kt
- com/vayunmathur/health/platform/PersonalHealthRecords.kt
- com/vayunmathur/health/platform/AttachmentStore.kt + LabDocumentStore.kt + LabPdfRenderer.kt
- com/vayunmathur/health/platform/DoseScheduler.kt
- com/vayunmathur/health/platform/DoseReceiver.kt + DoseActionReceiver.kt + HealthBootReceiver.kt
- com/vayunmathur/health/platform/DoseReminderActivity.kt
- com/vayunmathur/health/platform/AppBackupAgent.kt — platform backup: `SqlCipherDbCodec` re-keys `passwords-db` into the backup payload (raw encrypted file, wrapped passphrase, `sync.xml`, and regenerable food/medical catalogs are excluded by `res/xml/data_extraction_rules.xml` on both channels) and carries `files/medical_attachments/` and `files/lab_documents/` as extra files
### sync/ — Health Connect background sync
- com/vayunmathur/health/sync/HealthSyncWorker.kt
### intents/ — assistant IPC & entry-point validation
- com/vayunmathur/health/intents/HealthIntentContract.kt — validated intent/action/extra and storage-filename contracts for rationale, alarm, boot, and cross-app `ACTION_LOG_MEAL` (`LogMealContract`) entry points
- com/vayunmathur/health/intents/GetMetricSummaryIntent.kt — OpenAssistant `health_get_metric_summary`: validated metric/range over a recent local-calendar window, SQL aggregates only; no raw records cross in the `library.intents.health` DTO
### notifications/ + service/ — channels and dose sound
- com/vayunmathur/health/notifications/DoseNotification.kt
- com/vayunmathur/health/notifications/MedicationChannels.kt
- com/vayunmathur/health/service/DoseSoundService.kt
### ui/ + ui/components/ + ui/dialogs/ — Today, records, charts, logging
- com/vayunmathur/health/ui/NavigationEntries.kt — `HealthBottomBar` (highlights Today while `Route.Loading` is active), `LoadingPage()` entry, and fitness/medical route entries
- com/vayunmathur/health/ui/HealthLoadingScreen.kt + HealthConnectRequiredPage.kt
- com/vayunmathur/health/ui/TodayPage.kt + TodayScreen.kt + TodayHero.kt
- com/vayunmathur/health/ui/BodyPage.kt + BodyScreen.kt + BodyLoggingDialog.kt
- com/vayunmathur/health/ui/NutritionPage.kt + NutritionScreen.kt + NutritionDetailsPage.kt + NutritionComponents.kt + FoodLoggingDialogs.kt + LogMealDialog.kt + FoodDatabaseCard.kt
- com/vayunmathur/health/ui/RecipesPage.kt + IngredientsPage.kt + RecipeEditorPage.kt + IngredientSearchDialog.kt + IngredientQuantityDialog.kt
- com/vayunmathur/health/ui/BarChartDetails.kt + BarChartDetailsScreen.kt + GenericBarChart.kt + GenericLineChart.kt + ChartAxes.kt + MetricChartHeader.kt + MetricDashboardData.kt
- com/vayunmathur/health/ui/SleepDetailsPage.kt + SleepStageGraph.kt + SleepStageComponents.kt + SleepSummaryHeader.kt + StageRow.kt
- com/vayunmathur/health/ui/ExerciseDetailsPage.kt + ExerciseSessionCard.kt
- com/vayunmathur/health/ui/MedicalPage.kt + MedicalCategoryGroup.kt + MedicalSections.kt + MedicalAboutYouSection.kt + MedicalDeleteDialogs.kt + MedicalPhrPermissionCard.kt
- com/vayunmathur/health/ui/AddAllergyPage.kt + AddConditionPage.kt + AddLabResultPage.kt + AddMedicationPage.kt + AddVaccinationPage.kt + CatalogPickerPage.kt + LabImportReviewPage.kt
- com/vayunmathur/health/ui/DoseReminderScreen.kt + PermissionsRationaleActivity.kt
- com/vayunmathur/health/ui/HealthColors.kt + HealthFormat.kt + HealthMetricConfig.kt
- com/vayunmathur/health/ui/dialogs/AboutYouOptionDialog.kt + LogBodyMetricDialogContent.kt + LogHydrationDialogContent.kt + RenameIngredientDialogContent.kt + ExternalLogMealDialogContent.kt
- com/vayunmathur/health/ui/components/HealthComponents.kt + MetricRow.kt + MetricRing.kt + ActivityRingsTrio.kt + TodayFilterToggle.kt + Sparkline.kt + DeltaChip.kt + HealthHypnogram.kt + AttachmentChip.kt + MedicalStorageNotice.kt + PickerField.kt + DosageTimingSection.kt + ReminderToggleSection.kt + SectionLabel.kt + AnswerPickerDialog.kt

## Verify (this module only)
```
./gradlew :health:compileDevKotlin
./gradlew :health:lint
./gradlew :health:lintVitalRelease
./gradlew :health:testDevUnitTest
```
