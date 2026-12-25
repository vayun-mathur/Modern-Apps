package com.vayunmathur.contacts.ui

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.CircleShape
import com.vayunmathur.library.ui.ExternalIntents
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.core.content.FileProvider
import com.vayunmathur.contacts.R
import com.vayunmathur.contacts.data.Contact
import com.vayunmathur.contacts.data.ContactGroup
import com.vayunmathur.contacts.data.VcfUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Display name with optional nickname suffix (e.g. "Jane Doe (Janey)"). */
@Composable
fun contactDisplayName(contact: Contact): String =
    if (contact.nickname.value.isNotBlank())
        stringResource(R.string.name_nickname_format, contact.name.value, contact.nickname.value)
    else contact.name.value

/** Groups (with non-blank names) that [contact] belongs to, from [allGroups]. */
fun contactGroupsOf(contact: Contact, allGroups: List<ContactGroup>): List<ContactGroup> =
    allGroups.filter { group ->
        contact.details.groups.any { it.groupId == group.id } && group.name.trim().isNotEmpty()
    }

/** Sanitizes a caller-provided share filename so path separators or blank names cannot fail File creation. */
internal fun sanitizeVcfFilename(filename: String): String {
    val base = filename.removeSuffix(".vcf").removeSuffix(".VCF")
        .replace(Regex("[/\\\\:*?\"<>|\\r\\n]"), "_")
        .replace("..", "_")
        .trim('.', ' ', '_')
        .ifBlank { "contact" }
    return "$base.vcf"
}

/** Exports [contacts] to a VCF cache file and fires a share chooser. Runs I/O on [scope]. */
@Suppress("TooGenericExceptionCaught")
fun shareContactsAsVcf(
    scope: CoroutineScope,
    context: Context,
    contacts: List<Contact>,
    filename: String,
    chooserTitle: String,
    groupNames: Map<Long, String> = emptyMap(),
) {
    scope.launch(Dispatchers.IO) {
        try {
            val sharedDir = File(context.cacheDir, "shared_vcf").apply { mkdirs() }
            val vcfFile = File(sharedDir, sanitizeVcfFilename(filename))
            val resolved = contacts.map { contact ->
                if (contact.hasFullDetails || contact.id <= 0L) contact
                else Contact.getContact(context, contact.id) ?: contact
            }
            vcfFile.outputStream().use { out -> VcfUtils.exportContacts(resolved, out, groupNames) }
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.provider", vcfFile)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/x-vcard"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            withContext(Dispatchers.Main) {
                ExternalIntents.launch(context, Intent.createChooser(intent, chooserTitle))
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            com.vayunmathur.library.log.Log.error("ContactUiHelpers", "Failed to share VCF", e)
            com.vayunmathur.library.util.AppMessages.show(context.getString(R.string.share_failed))
        }
    }
}
