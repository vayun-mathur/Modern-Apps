package com.vayunmathur.health.platform

import android.content.Context
import androidx.lifecycle.viewModelScope
import com.vayunmathur.health.data.DoseEvent
import com.vayunmathur.health.data.MedicalKind
import com.vayunmathur.health.data.MedicationEntry
import com.vayunmathur.health.data.MedicationStatus
import kotlinx.coroutines.launch
import java.time.Instant
import kotlin.uuid.Uuid

fun MedicalViewModel.saveMedicationDraft() {
    val draft = medicationDraftState.value
    if (draft.ingredient.isBlank()) return
    viewModelScope.launch {
        val existing = draft.editingId?.let { repository.getMedication(it) }
        val detached = repository.detachIfForeign(
            MedicalKind.Medication,
            PersonalHealthRecords.medicationRequestResourceType,
            existing?.dataSourceId,
            existing?.fhirResourceId,
        )
        val active = draft.status == MedicationStatus.Active
        val edited = (existing ?: MedicationEntry(
            id = Uuid.random().toString(),
            displayName = "",
            startedAt = Instant.now(),
        )).copy(
            rxcui = draft.rxcui,
            displayName = draft.ingredient.trim(),
            strength = draft.strength,
            doseForm = draft.doseForm,
            status = draft.status,
            startedAt = draft.startedOn.toInstant(),
            // The end field is hidden while Active, so a date left over from before would
            // otherwise be saved without the user seeing it.
            endedAt = if (active) null else draft.endedOn?.toInstant(),
            // The planned end date is shown only while Taking; clear it
            // when the course is finished/stopped so no hidden date drives
            // reminders later.
            plannedEndDate = if (active) draft.plannedEndDate else null,
            // Dosage timing lives on the medication record itself.
            doseTimes = draft.times.sorted(),
            repeatUnit = draft.repeatUnit,
            doseInterval = draft.interval.coerceAtLeast(1),
            daysOfWeek = draft.daysOfWeek,
            scheduleAnchorDate = draft.anchorDate,
            // Reminders are literally just this toggle: on means fire per
            // the timing above until plannedEndDate; a course that is no
            // longer being taken never keeps reminders on.
            remindersEnabled = draft.remindersEnabled && active && draft.times.isNotEmpty(),
            dosageText = draft.dosage.blankToNull(),
            note = draft.note.blankToNull(),
        )
        val entry = if (detached) edited.copy(fhirResourceId = null, dataSourceId = null) else edited
        repository.upsertMedication(entry)
        // Re-arm (or cancel) from the stored row, so what fires is what was saved.
        val context: Context = getApplication()
        if (entry.remindersActive) {
            DoseScheduler.arm(context, entry)
        } else {
            DoseScheduler.cancel(context, entry.id)
        }
        repository.markPending(MedicalKind.Medication, entry.id)
        repository.mirrorMedication(entry.id)
    }
}

fun MedicalViewModel.deleteMedication(entry: MedicationEntry) {
    viewModelScope.launch {
        repository.deleteMedicationEverywhere(getApplication(), entry)
    }
}

/** Records that a dose was taken, now. Called from the medication list. */
fun MedicalViewModel.recordDoseTaken(medicationId: String, takenAt: Instant = Instant.now()) {
    viewModelScope.launch { repository.recordDose(medicationId, takenAt) }
}

fun MedicalViewModel.deleteDoseEvent(event: DoseEvent) {
    viewModelScope.launch {
        repository.deleteDoseEvent(event)
        repository.forgetRow(
            MedicalKind.Dose,
            event.id,
            PersonalHealthRecords.medicationStatementResourceType,
            event.dataSourceId,
            event.fhirResourceId,
        )
    }
}
