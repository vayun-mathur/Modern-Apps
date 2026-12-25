package com.vayunmathur.notes.ui

import androidx.compose.runtime.Composable
import com.vayunmathur.library.wearlink.WearShellActivity
import com.vayunmathur.notes.data.WearNotesStore
import com.vayunmathur.notes.sync.WearLinkBridge

/**
 * Watch notes entry: recent list, note view and quick-note creation,
 * rendered only from the locally stored snapshot so it works standalone
 * (phone absent, cold start). Watch-originated changes queue in the
 * store and flow back over the conduit; nothing here claims a phone write.
 */
class WearMainActivity : WearShellActivity<WearRoute, WearNotesStore>(WearRoute.NoteList) {

    override fun createStore() = WearNotesStore.get(this).also {
        WearLinkBridge.get(this)
        WearLinkBridge.publishWatchState(this)
    }

    @Composable
    override fun Screen(route: WearRoute, navigate: (WearRoute) -> Unit) {
        when (val current = route) {
            WearRoute.NoteList -> WearNotesListScreen(
                store = store,
                onOpenNote = { navigate(WearRoute.NoteView(it)) },
                onCreateNote = { navigate(WearRoute.CreateNote) },
            )
            is WearRoute.NoteView -> WearNoteScreen(
                store = store,
                syncId = current.syncId,
                onEdit = { navigate(WearRoute.EditNote(it)) },
                onRequestDelete = { navigate(WearRoute.DeleteNote(it)) },
            )
            WearRoute.CreateNote -> WearNoteEditorScreen(
                store = store,
                syncId = null,
                onDone = { navigate(WearRoute.NoteList) },
            )
            is WearRoute.EditNote -> WearNoteEditorScreen(
                store = store,
                syncId = current.syncId,
                onDone = { navigate(WearRoute.NoteView(current.syncId)) },
            )
            is WearRoute.DeleteNote ->
                WearDeleteNoteScreen(
                    store = store,
                    syncId = current.syncId,
                    onConfirmDelete = {
                        store.deleteNote(current.syncId)
                        navigate(WearRoute.NoteList)
                    },
                    onCancel = { navigate(WearRoute.NoteView(current.syncId)) },
                )
        }
    }
}
