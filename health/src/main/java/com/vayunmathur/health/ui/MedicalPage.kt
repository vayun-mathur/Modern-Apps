package com.vayunmathur.health.ui

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.unit.dp
import androidx.health.connect.client.PermissionController
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.vayunmathur.health.R
import com.vayunmathur.health.Route
import com.vayunmathur.health.platform.MedicalViewModel
import com.vayunmathur.health.platform.PersonalHealthRecords
import com.vayunmathur.health.platform.importFromHealthConnect
import com.vayunmathur.health.platform.recordDoseTaken
import com.vayunmathur.health.platform.startLabPdfImport
import com.vayunmathur.health.ui.components.HealthRow
import com.vayunmathur.health.ui.components.MedicalStorageNotice
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.ExperimentalMaterial3ExpressiveApi
import com.vayunmathur.library.ui.FloatingActionButtonMenu
import com.vayunmathur.library.ui.FloatingActionButtonMenuItem
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.IconClose
import com.vayunmathur.library.ui.IconMedication
import com.vayunmathur.library.ui.IconMonitorHeart
import com.vayunmathur.library.ui.IconScience
import com.vayunmathur.library.ui.IconUpload
import com.vayunmathur.library.ui.IconVaccine
import com.vayunmathur.library.ui.IconWarning
import com.vayunmathur.library.ui.LazyListScaffold
import com.vayunmathur.library.ui.SwipeActionsBox
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.ToggleFloatingActionButton
import com.vayunmathur.library.ui.rememberMessenger
import com.vayunmathur.library.util.NavBackStack

private val StringListSaver = listSaver<List<String>, String>(
    save = { it },
    restore = { it },
)

/**
 * The Medical tab: every FHIR-backed log in one place, expanded in place.
 *
 * Each category is a tappable header — icon plus name, the same [HealthRow] kit the Today and Body
 * pages use — that opens into a vertical group of segmented rows in the contacts-groups manner.
 * Item rows are icon plus name with the record's date in the trailing slot; tapping one opens the
 * unchanged add/edit form for that entry. Medications folds in as a category with a nested
 * past-medications row (see [MedicalMedicationsSection]). About you sits at the top as an
 * expandable group of its own: one row per question, the question as the headline and the current
 * answer beneath it (see [MedicalAboutYouSection]).
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun MedicalPage(backStack: NavBackStack<Route>, viewModel: MedicalViewModel) {
    val vaccinations by viewModel.vaccinations.collectAsState()
    val allergies by viewModel.allergies.collectAsState()
    val conditions by viewModel.conditions.collectAsState()
    val labResults by viewModel.labResults.collectAsState()
    val medications by viewModel.medications.collectAsState()

    var phrGranted by remember { mutableStateOf(false) }
    var resumeEpoch by remember { mutableIntStateOf(0) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) resumeEpoch++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(viewModel.healthConnectAvailable, resumeEpoch) {
        if (viewModel.healthConnectAvailable) {
            phrGranted = PersonalHealthRecords.hasAllPermissions()
        }
    }
    val requestPhrPermissions = rememberLauncherForActivityResult(
        contract = PermissionController.createRequestPermissionResultContract(),
    ) { granted ->
        phrGranted = granted.containsAll(PersonalHealthRecords.PERMISSIONS)
        if (phrGranted) viewModel.importFromHealthConnect()
    }

    LaunchedEffect(Unit) { viewModel.importFromHealthConnect() }

    val messenger = rememberMessenger()
    val workingMessage = stringResource(R.string.lab_import_working)
    val pickerUnavailable = stringResource(R.string.picker_unavailable)
    val phrUnavailable = stringResource(R.string.phr_permission_unavailable)
    val labImportState by viewModel.labImportState.collectAsState()
    var labImportNavigated by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(labImportState.phase) {
        when (labImportState.phase) {
            MedicalViewModel.LabImportPhase.Review -> if (!labImportNavigated) {
                labImportNavigated = true
                backStack.add(Route.LabImportReview)
            }
            MedicalViewModel.LabImportPhase.Failed -> {
                labImportState.error?.let { messenger.show(it) }
                labImportNavigated = false
            }
            MedicalViewModel.LabImportPhase.Idle -> labImportNavigated = false
            MedicalViewModel.LabImportPhase.Working -> messenger.show(workingMessage)
        }
    }
    val pickLabPdf = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri -> if (uri != null) viewModel.startLabPdfImport(uri) }

    var expanded by rememberSaveable(stateSaver = StringListSaver) { mutableStateOf(emptyList()) }
    var pastMedsExpanded by rememberSaveable { mutableStateOf(false) }
    var fabExpanded by rememberSaveable { mutableStateOf(false) }

    var pendingVaccinationDeleteId by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingAllergyDeleteId by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingConditionDeleteId by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingLabDeleteId by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingMedicationDeleteId by rememberSaveable { mutableStateOf<String?>(null) }

    MedicalDeleteDialogs(
        viewModel = viewModel,
        pendingVaccinationDelete = pendingVaccinationDeleteId?.let { id -> vaccinations.firstOrNull { it.id == id } },
        onVaccinationDeleteChange = { pendingVaccinationDeleteId = it?.id },
        pendingAllergyDelete = pendingAllergyDeleteId?.let { id -> allergies.firstOrNull { it.id == id } },
        onAllergyDeleteChange = { pendingAllergyDeleteId = it?.id },
        pendingConditionDelete = pendingConditionDeleteId?.let { id -> conditions.firstOrNull { it.id == id } },
        onConditionDeleteChange = { pendingConditionDeleteId = it?.id },
        pendingLabDelete = pendingLabDeleteId?.let { id -> labResults.firstOrNull { it.id == id } },
        onLabDeleteChange = { pendingLabDeleteId = it?.id },
        pendingMedicationDelete = pendingMedicationDeleteId?.let { id -> medications.firstOrNull { it.id == id } },
        onMedicationDeleteChange = { pendingMedicationDeleteId = it?.id },
    )

    fun toggle(key: String, hasEntries: Boolean) {
        if (!hasEntries) return
        expanded = if (key in expanded) expanded - key else expanded + key
    }

    fun openAdd(edit: Route) {
        fabExpanded = false
        backStack.add(edit)
    }

    LazyListScaffold(
        horizontalPadding = 16.dp,
        verticalArrangement = Arrangement.spacedBy(8.dp),
        floatingActionButton = {
            FloatingActionButtonMenu(
                expanded = fabExpanded,
                button = {
                    ToggleFloatingActionButton(fabExpanded, { fabExpanded = it }) {
                        if (!fabExpanded) IconAdd() else IconClose()
                    }
                },
            ) {
                FloatingActionButtonMenuItem(
                    onClick = { viewModel.startVaccinationDraft(); openAdd(Route.EditVaccination()) },
                    text = { Text(stringResource(R.string.add_vaccination)) },
                    icon = { IconVaccine() },
                )
                FloatingActionButtonMenuItem(
                    onClick = { viewModel.startAllergyDraft(); openAdd(Route.EditAllergy()) },
                    text = { Text(stringResource(R.string.add_allergy)) },
                    icon = { IconWarning() },
                )
                FloatingActionButtonMenuItem(
                    onClick = { viewModel.startConditionDraft(); openAdd(Route.EditCondition()) },
                    text = { Text(stringResource(R.string.add_condition)) },
                    icon = { IconMonitorHeart() },
                )
                FloatingActionButtonMenuItem(
                    onClick = { viewModel.startLabDraft(); openAdd(Route.EditLabResult()) },
                    text = { Text(stringResource(R.string.add_lab_result)) },
                    icon = { IconScience() },
                )
                FloatingActionButtonMenuItem(
                    onClick = {
                        fabExpanded = false
                        try {
                            pickLabPdf.launch(arrayOf("application/pdf"))
                        } catch (e: ActivityNotFoundException) {
                            Log.status("MedicalPage", "No PDF picker available", e)
                            messenger.show(pickerUnavailable)
                        }
                    },
                    text = { Text(stringResource(R.string.import_lab_pdf)) },
                    icon = { IconUpload() },
                )
                FloatingActionButtonMenuItem(
                    onClick = { viewModel.startMedicationDraft(); openAdd(Route.EditMedication()) },
                    text = { Text(stringResource(R.string.add_medication)) },
                    icon = { IconMedication() },
                )
            }
        },
    ) {
        if (!viewModel.healthConnectAvailable) {
            item { MedicalStorageNotice() }
        } else if (!phrGranted) {
            item(key = "medical-phr-permission") {
                MedicalPhrPermissionCard(
                    onRequest = {
                        try {
                            requestPhrPermissions.launch(PersonalHealthRecords.PERMISSIONS)
                        } catch (e: ActivityNotFoundException) {
                            Log.status("MedicalPage", "No Health Connect permission handler available", e)
                            messenger.show(phrUnavailable)
                        }
                    },
                )
            }
        }

        item(key = "medical-about-you") {
            MedicalAboutYouSection(
                backStack = backStack,
                viewModel = viewModel,
                isExpanded = CATEGORY_ABOUT_YOU in expanded,
                onToggle = { toggle(CATEGORY_ABOUT_YOU, true) },
            )
        }

        item(key = "medical-vaccinations") {
            MedicalCategoryGroup(
                title = stringResource(R.string.vaccinations),
                icon = { modifier, tint -> IconVaccine(modifier, tint) },
                isExpanded = CATEGORY_VACCINATIONS in expanded,
                onToggle = { toggle(CATEGORY_VACCINATIONS, vaccinations.isNotEmpty()) },
                itemCount = vaccinations.size,
            ) { index ->
                val entry = vaccinations[index]
                val deleteLabel = stringResource(R.string.a11y_delete_vaccination)
                SwipeActionsBox(
                    enableStartToEnd = false,
                    onEndToStart = { pendingVaccinationDeleteId = entry.id },
                    accessibilityActions = listOf(
                        CustomAccessibilityAction(deleteLabel) { pendingVaccinationDeleteId = entry.id; true },
                    ),
                ) {
                    HealthRow(
                        headline = entry.displayName,
                        leadingIcon = { modifier, tint -> IconVaccine(modifier, tint) },
                        leadingTint = HealthColors.Medical,
                        trailing = { Text(medicalDateString(entry.occurredAt)) },
                        onClick = {
                            viewModel.startVaccinationDraft(entry.id)
                            backStack.add(Route.EditVaccination(entry.id))
                        },
                    )
                }
            }
        }

        item(key = "medical-allergies") {
            MedicalCategoryGroup(
                title = stringResource(R.string.allergies),
                icon = { modifier, tint -> IconWarning(modifier, tint) },
                isExpanded = CATEGORY_ALLERGIES in expanded,
                onToggle = { toggle(CATEGORY_ALLERGIES, allergies.isNotEmpty()) },
                itemCount = allergies.size,
            ) { index ->
                val entry = allergies[index]
                val deleteLabel = stringResource(R.string.a11y_delete_allergy)
                SwipeActionsBox(
                    enableStartToEnd = false,
                    onEndToStart = { pendingAllergyDeleteId = entry.id },
                    accessibilityActions = listOf(
                        CustomAccessibilityAction(deleteLabel) { pendingAllergyDeleteId = entry.id; true },
                    ),
                ) {
                    HealthRow(
                        headline = entry.displayName,
                        leadingIcon = { modifier, tint -> IconWarning(modifier, tint) },
                        leadingTint = HealthColors.Medical,
                        trailing = { entry.onsetAt?.let { Text(medicalDateString(it)) } },
                        onClick = {
                            viewModel.startAllergyDraft(entry.id)
                            backStack.add(Route.EditAllergy(entry.id))
                        },
                    )
                }
            }
        }

        item(key = "medical-conditions") {
            MedicalConditionsSection(
                entries = conditions,
                isExpanded = CATEGORY_CONDITIONS in expanded,
                onToggle = { toggle(CATEGORY_CONDITIONS, conditions.isNotEmpty()) },
                onEdit = { id ->
                    viewModel.startConditionDraft(id)
                    backStack.add(Route.EditCondition(id))
                },
                onDelete = { pendingConditionDeleteId = it.id },
            )
        }

        item(key = "medical-labs") {
            MedicalLabSection(
                entries = labResults,
                isExpanded = CATEGORY_LABS in expanded,
                onToggle = { toggle(CATEGORY_LABS, labResults.isNotEmpty()) },
                onEdit = { id ->
                    viewModel.startLabDraft(id)
                    backStack.add(Route.EditLabResult(id))
                },
                onDelete = { pendingLabDeleteId = it.id },
            )
        }

        item(key = "medical-medications") {
            MedicalMedicationsSection(
                entries = medications,
                isExpanded = CATEGORY_MEDICATIONS in expanded,
                onToggle = { toggle(CATEGORY_MEDICATIONS, medications.isNotEmpty()) },
                pastExpanded = pastMedsExpanded,
                onTogglePast = { pastMedsExpanded = !pastMedsExpanded },
                onEdit = { id ->
                    viewModel.startMedicationDraft(id)
                    backStack.add(Route.EditMedication(id))
                },
                onDelete = { pendingMedicationDeleteId = it.id },
                onTakeDose = { viewModel.recordDoseTaken(it) },
            )
        }
    }
}

private const val CATEGORY_VACCINATIONS = "vaccinations"
private const val CATEGORY_ALLERGIES = "allergies"
