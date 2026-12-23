package com.vayunmathur.auto.platform

import com.vayunmathur.library.carhost.HostTemplate

/**
 * Host-side mirror of the car-app 5-template task quota (SPEC §2.2).
 *
 * The host cannot see pushes/pops directly — only successive `getTemplate`
 * results. Heuristic: a Navigation template resets the count (quota-reset
 * view); an identical-kind repeat is a refresh (not counted); anything else
 * pushes. Over-counting only risks a false error pane, never a crash — the
 * app's own stack stays authoritative. `resetApp` (rebind) clears the mirror.
 */
internal class HostTaskStack {
    private var depth = 0
    private var lastKind: String? = null

    @Synchronized
    fun record(template: HostTemplate) {
        val kind = template.javaClass.simpleName
        if (template is HostTemplate.Navigation) {
            depth = 1
            lastKind = kind
            return
        }
        if (kind == lastKind) return
        lastKind = kind
        depth += 1
    }

    @Synchronized
    fun isAllowed(template: HostTemplate): Boolean {
        if (depth <= MAX_TASK_TEMPLATES) return true
        return template is HostTemplate.Navigation ||
            template is HostTemplate.Pane ||
            template is HostTemplate.Message
    }

    @Synchronized
    fun reset() {
        depth = 0
        lastKind = null
    }

    private companion object {
        const val MAX_TASK_TEMPLATES = 5
    }
}
