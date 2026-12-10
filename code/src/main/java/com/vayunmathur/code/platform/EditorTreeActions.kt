package com.vayunmathur.code.platform
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import com.vayunmathur.code.data.FileFiles
import com.vayunmathur.code.platform.CodeTreeActions
import com.vayunmathur.code.platform.EditorViewModel
import com.vayunmathur.code.platform.TreeNode

/** [CodeTreeActions] implementation, delegating tree storage to the ViewModel. */
internal class EditorTreeActions(private val vm: EditorViewModel) : CodeTreeActions {

    override fun toggleNode(index: Int) {
        val node = vm.nodes.getOrNull(index) ?: return
        if (!node.entry.isDirectory) {
            vm.openFile(node.entry.file)
            return
        }

        if (node.expanded) {
            node.loadGeneration++
            node.expanded = false
            node.loading = false
            vm.removeDescendants(index)
        } else {
            val gen = ++node.loadGeneration
            node.expanded = true
            node.loading = true
            vm.scope.launch {
                val children = withContext(Dispatchers.IO) { FileFiles.listChildren(node.entry.file) }
                if (node.loadGeneration != gen) return@launch
                node.loading = false
                // The row may have been collapsed/re-expanded while loading; only insert for the latest expand.
                val at = vm.nodes.indexOf(node)
                if (at >= 0 && node.expanded) {
                    vm.nodes.addAll(at + 1, children.map { TreeNode(it, node.depth + 1) })
                }
            }
        }
    }

    override fun createFile(parentIndex: Int?, name: String) = vm.createFileImpl(parentIndex, name)

    override fun createFolder(parentIndex: Int?, name: String) = vm.createFolderImpl(parentIndex, name)

    override fun renameNode(index: Int, newName: String) = vm.renameNodeImpl(index, newName)

    override fun deleteNode(index: Int) = vm.deleteNodeImpl(index)

    override fun openPath(path: String) = vm.openFile(File(path))

    override fun refreshProjectFiles() = vm.refreshProjectFilesImpl()
}
