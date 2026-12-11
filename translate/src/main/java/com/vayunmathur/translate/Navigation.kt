package com.vayunmathur.translate

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.vayunmathur.library.util.DialogPage
import com.vayunmathur.library.util.FullscreenPage
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.rememberNavBackStack
import com.vayunmathur.translate.data.TranslationRecord
import com.vayunmathur.translate.platform.SharedImageArrival
import com.vayunmathur.translate.platform.TranslateViewModel
import com.vayunmathur.translate.ui.CameraTranslateScreen
import com.vayunmathur.translate.ui.HistoryPage
import com.vayunmathur.translate.ui.ImageTranslatePage
import com.vayunmathur.translate.ui.LanguagePickerPage
import com.vayunmathur.translate.ui.SharedImageEffect
import com.vayunmathur.translate.ui.TextTranslatePage

/**
 * [sharedImage] is an image handed over by Share / Open with; once acted on,
 * [onSharedImageConsumed] clears it. A ready image replaces the stack with
 * Text → Image, the same shape the in-app picker leaves, so Back lands on Text.
 * [pendingProcessText] carries validated text from a new `ACTION_PROCESS_TEXT`
 * intent delivered to a running instance.
 */
@Composable
fun Navigation(
    viewModel: TranslateViewModel,
    initialText: String,
    sharedImage: SharedImageArrival? = null,
    onSharedImageConsumed: () -> Unit = {},
    pendingProcessText: String? = null,
    onProcessTextConsumed: () -> Unit = {},
) {
    val backStack = rememberNavBackStack<Route>(Route.Text)
    var reuseRequest by remember { mutableStateOf<TranslationRecord?>(null) }
    val popBack: () -> Unit = { backStack.pop() }
    val openPicker: (Boolean) -> Unit = { backStack.add(Route.LanguagePicker(it)) }

    LaunchedEffect(pendingProcessText) {
        if (pendingProcessText != null && backStack.backStack.lastOrNull() != Route.Text) {
            backStack.reset(Route.Text)
        }
    }

    MainNavigation(backStack) {
        entry<Route.Text> {
            TextTranslatePage(
                viewModel = viewModel,
                initialText = initialText,
                reuseRequest = reuseRequest,
                onReuseConsumed = { reuseRequest = null },
                onOpenCamera = { backStack.add(Route.Camera) },
                onOpenImage = { backStack.add(Route.Image(it)) },
                onOpenHistory = { backStack.add(Route.History) },
                onOpenLanguagePicker = openPicker,
                incomingText = pendingProcessText,
                onIncomingTextConsumed = onProcessTextConsumed,
            )
        }
        entry<Route.History> {
            HistoryPage(
                viewModel = viewModel,
                onReuse = { record ->
                    reuseRequest = record
                    backStack.pop()
                },
                onBack = popBack,
            )
        }
        entry<Route.Camera>(metadata = FullscreenPage()) {
            CameraTranslateScreen(viewModel, popBack, openPicker)
        }
        entry<Route.Image>(metadata = FullscreenPage()) { route ->
            ImageTranslatePage(
                viewModel = viewModel,
                imageUri = route.imageUri,
                onReplaceImage = { backStack.setLast(Route.Image(it)) },
                onBack = popBack,
                onOpenLanguagePicker = openPicker,
            )
        }
        entry<Route.LanguagePicker>(metadata = DialogPage()) { route ->
            LanguagePickerPage(viewModel, route.forSource, popBack)
        }
    }
    // After MainNavigation so its message drain is already collecting when a
    // rejection is posted on the first frame.
    SharedImageEffect(sharedImage, backStack, onSharedImageConsumed)
}
