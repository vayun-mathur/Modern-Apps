package com.vayunmathur.email.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import com.vayunmathur.email.Route
import com.vayunmathur.email.data.UnsubscribeMethod
import com.vayunmathur.email.platform.MessageThreadActions
import com.vayunmathur.email.ui.dialogs.MessageDetailsDialogContent
import com.vayunmathur.email.ui.dialogs.UnsubscribeDialogContent
import com.vayunmathur.library.util.DialogPage
import com.vayunmathur.library.util.EntryProviderScope
import com.vayunmathur.library.util.NavBackStack

/** Dialog destinations for email: DialogPage routes with stateless contents. */
internal fun EntryProviderScope<Route>.emailDialogEntries(
    backStack: NavBackStack<Route>,
    actions: MessageThreadActions,
    onCompose: (String, String) -> Unit,
) {
    entry<Route.UnsubscribeDialog>(metadata = DialogPage()) { route ->
        UnsubscribeDialogHost(backStack, route, actions, onCompose)
    }
    entry<Route.MessageDetailsDialog>(metadata = DialogPage()) { route ->
        MessageDetailsDialogContent(
            accountEmail = route.accountEmail,
            senderName = route.senderName,
            senderEmail = route.senderEmail,
            date = route.date,
            folderName = route.folderName,
            toEmail = route.toEmail,
            onDismiss = { backStack.pop() },
        )
    }
}

@Composable
private fun UnsubscribeDialogHost(
    backStack: NavBackStack<Route>,
    route: Route.UnsubscribeDialog,
    actions: MessageThreadActions,
    onCompose: (String, String) -> Unit,
) {
    val context = LocalContext.current
    val method = when (route.kind) {
        "one-click" -> UnsubscribeMethod.OneClickPost(route.target)
        "send-mail" -> UnsubscribeMethod.SendMail(route.target)
        else -> UnsubscribeMethod.OpenWeb(route.target)
    }
    UnsubscribeDialogContent(
        method = method,
        onDismiss = { backStack.pop() },
        onConfirm = {
            backStack.pop()
            performUnsubscribe(method, context, actions, onCompose)
        },
    )
}

/** Route for the unsubscribe method detected on a message. */
internal fun unsubscribeRoute(method: UnsubscribeMethod): Route.UnsubscribeDialog =
    when (method) {
        is UnsubscribeMethod.OneClickPost -> Route.UnsubscribeDialog("one-click", method.url)
        is UnsubscribeMethod.OpenWeb -> Route.UnsubscribeDialog("open-web", method.url)
        is UnsubscribeMethod.SendMail -> Route.UnsubscribeDialog("send-mail", method.address)
    }
