package com.vayunmathur.desktop.notes.systemsinks.linux

import java.lang.foreign.Arena
import java.lang.foreign.FunctionDescriptor
import java.lang.foreign.Linker
import java.lang.foreign.SymbolLookup
import java.lang.foreign.ValueLayout

/**
 * Evolution Data Server (EDS) native bridge for the Linux system sinks.
 *
 * **STUB STATUS — file-backed stores are the active backend.** This object
 * declares the real `libecal-2.0` / `libebook-2.0` C entry points as JDK
 * Panama FFM [FunctionDescriptor]s (GObject handles as opaque
 * [ValueLayout.ADDRESS] pointers, `gboolean`/enums as [ValueLayout.JAVA_INT]),
 * plus [isAvailable] to probe for a linkable lib. Environments without EDS
 * installed cannot link EDS, so [isAvailable] returns false there and every
 * sink in this package persists to its file mirror instead — with the exact
 * EDS field mapping documented in that sink's KDoc so the native swap changes
 * storage, never semantics.
 *
 * Wiring the native path (needs a Linux host with `libecal-2.0` +
 * `libebook-2.0` + GObject introspection):
 *  1. `SymbolLookup.libraryLookup(System.mapLibraryName("ecal-2.0"), Arena.global())`
 *     and `ebook-2.0` succeed ([isAvailable]).
 *  2. Bind downcall handles via [linker] using the descriptors in [LibECal] /
 *     [LibEBook] and open the collection's client (`e_cal_client_new` /
 *     `e_book_client_new` on the account's `ESource`).
 *  3. Replace each sink's file read/write with the list/create/modify/remove
 *     calls below, keeping the (uid, stamp, vault) triple and the tombstone
 *     discipline identical.
 */
object EdsBridge {

    private const val LIB_ECAL = "ecal-2.0"
    private const val LIB_EBOOK = "ebook-2.0"

    /** Native C ABI linker for binding EDS downcall handles. */
    val linker: Linker = Linker.nativeLinker()

    @Volatile private var availability: Boolean? = null

    /**
     * True when both EDS client libs load in this process via Panama FFM
     * [SymbolLookup.libraryLookup]. False on hosts without EDS — sinks then
     * use their file mirrors. Never throws: a failed load is a normal "no
     * native provider" signal, not an error.
     */
    fun isAvailable(): Boolean {
        availability?.let { return it }
        val ok = try {
            SymbolLookup.libraryLookup(System.mapLibraryName(LIB_ECAL), Arena.global())
            SymbolLookup.libraryLookup(System.mapLibraryName(LIB_EBOOK), Arena.global())
            true
        } catch (_: IllegalArgumentException) {
            false
        } catch (_: UnsatisfiedLinkError) {
            false
        } catch (_: Throwable) {
            false
        }
        availability = ok
        return ok
    }

    /**
     * STUB — Panama FFM descriptors for the `libecal-2.0` calls the calendar +
     * task-list sinks will use. Real C signatures (GObject pointers opaque as
     * [ValueLayout.ADDRESS], `gboolean`/enums as [ValueLayout.JAVA_INT]):
     * - `ECalClient *e_cal_client_new(ESource *source, ECalClientSourceType source_type, GError **error)`
     * - `gboolean e_cal_client_get_object_list_sync(ECalClient *client, const gchar *sexp, GCancellable *cancellable, GSList **objects, GError **error)`
     * - `gboolean e_cal_client_create_objects_sync(ECalClient *client, const GSList *icalcomps, GCancellable *cancellable, GSList **uids, ECalOperationFlags flags, GError **error)`
     * - `gboolean e_cal_client_modify_objects_sync(ECalClient *client, const GSList *icalcomps, ECalObjModType mod, ECalOperationFlags flags, GCancellable *cancellable, GError **error)`
     * - `gboolean e_cal_client_remove_objects_sync(ECalClient *client, const GSList *ids, ECalObjModType mod, ECalOperationFlags flags, GCancellable *cancellable, GError **error)`
     *
     * `source_type` is `E_CAL_CLIENT_SOURCE_TYPE_EVENTS` (calendar) or
     * `E_CAL_CLIENT_SOURCE_TYPE_TASKS` (task list); `sexp` filters
     * (`"#t"` = all objects); components ride as `ECalComponent`/`ICalComponent`
     * pointers wrapping the same iCalendar text `core.format.ICalendar` emits.
     */
    object LibECal {
        val E_CAL_CLIENT_NEW: FunctionDescriptor = FunctionDescriptor.of(
            ValueLayout.ADDRESS,
            ValueLayout.ADDRESS,
            ValueLayout.JAVA_INT,
            ValueLayout.ADDRESS,
        )

        val E_CAL_CLIENT_GET_OBJECT_LIST_SYNC: FunctionDescriptor = FunctionDescriptor.of(
            ValueLayout.JAVA_INT,
            ValueLayout.ADDRESS,
            ValueLayout.ADDRESS,
            ValueLayout.ADDRESS,
            ValueLayout.ADDRESS,
            ValueLayout.ADDRESS,
        )

        val E_CAL_CLIENT_CREATE_OBJECTS_SYNC: FunctionDescriptor = FunctionDescriptor.of(
            ValueLayout.JAVA_INT,
            ValueLayout.ADDRESS,
            ValueLayout.ADDRESS,
            ValueLayout.ADDRESS,
            ValueLayout.ADDRESS,
            ValueLayout.JAVA_INT,
            ValueLayout.ADDRESS,
        )

        val E_CAL_CLIENT_MODIFY_OBJECTS_SYNC: FunctionDescriptor = FunctionDescriptor.of(
            ValueLayout.JAVA_INT,
            ValueLayout.ADDRESS,
            ValueLayout.ADDRESS,
            ValueLayout.JAVA_INT,
            ValueLayout.JAVA_INT,
            ValueLayout.ADDRESS,
            ValueLayout.ADDRESS,
        )

        val E_CAL_CLIENT_REMOVE_OBJECTS_SYNC: FunctionDescriptor = FunctionDescriptor.of(
            ValueLayout.JAVA_INT,
            ValueLayout.ADDRESS,
            ValueLayout.ADDRESS,
            ValueLayout.JAVA_INT,
            ValueLayout.JAVA_INT,
            ValueLayout.ADDRESS,
            ValueLayout.ADDRESS,
        )
    }

    /**
     * STUB — Panama FFM descriptors for the `libebook-2.0` calls the contacts
     * sink will use. Real C signatures (GObject pointers opaque as
     * [ValueLayout.ADDRESS], `gboolean` as [ValueLayout.JAVA_INT]):
     * - `EBookClient *e_book_client_new(ESource *source, GError **error)`
     * - `gboolean e_book_client_get_contacts_sync(EBookClient *client, const gchar *sexp, GSList **contacts, GCancellable *cancellable, GError **error)`
     * - `gboolean e_book_client_add_contact_sync(EBookClient *client, EContact *contact, GCancellable *cancellable, gchar **added_uid, GError **error)`
     * - `gboolean e_book_client_modify_contact_sync(EBookClient *client, EContact *contact, GCancellable *cancellable, GError **error)`
     * - `gboolean e_book_client_remove_contact_sync(EBookClient *client, const gchar *uid, GCancellable *cancellable, GError **error)`
     *
     * Contacts ride as `EContact` pointers wrapping the same vCard text
     * `core.format.VCard` emits; `E_CONTACT_UID` is the sync identity.
     */
    object LibEBook {
        val E_BOOK_CLIENT_NEW: FunctionDescriptor = FunctionDescriptor.of(
            ValueLayout.ADDRESS,
            ValueLayout.ADDRESS,
            ValueLayout.ADDRESS,
        )

        val E_BOOK_CLIENT_GET_CONTACTS_SYNC: FunctionDescriptor = FunctionDescriptor.of(
            ValueLayout.JAVA_INT,
            ValueLayout.ADDRESS,
            ValueLayout.ADDRESS,
            ValueLayout.ADDRESS,
            ValueLayout.ADDRESS,
            ValueLayout.ADDRESS,
        )

        val E_BOOK_CLIENT_ADD_CONTACT_SYNC: FunctionDescriptor = FunctionDescriptor.of(
            ValueLayout.JAVA_INT,
            ValueLayout.ADDRESS,
            ValueLayout.ADDRESS,
            ValueLayout.ADDRESS,
            ValueLayout.ADDRESS,
            ValueLayout.ADDRESS,
        )

        val E_BOOK_CLIENT_MODIFY_CONTACT_SYNC: FunctionDescriptor = FunctionDescriptor.of(
            ValueLayout.JAVA_INT,
            ValueLayout.ADDRESS,
            ValueLayout.ADDRESS,
            ValueLayout.ADDRESS,
            ValueLayout.ADDRESS,
        )

        val E_BOOK_CLIENT_REMOVE_CONTACT_SYNC: FunctionDescriptor = FunctionDescriptor.of(
            ValueLayout.JAVA_INT,
            ValueLayout.ADDRESS,
            ValueLayout.ADDRESS,
            ValueLayout.ADDRESS,
            ValueLayout.ADDRESS,
        )
    }

    /** `ESource` type selectors for [LibECal.E_CAL_CLIENT_NEW]. */
    object SourceType {
        const val EVENTS = 0 // E_CAL_CLIENT_SOURCE_TYPE_EVENTS
        const val TASKS = 1 // E_CAL_CLIENT_SOURCE_TYPE_TASKS
    }
}
