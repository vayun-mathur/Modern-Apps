package com.vayunmathur.shop.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.util.AndroidRuntimeException
import androidx.browser.customtabs.CustomTabColorSchemeParams
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.net.toUri
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.rememberMessenger
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.shop.R
import com.vayunmathur.shop.domain.MerchantUrls
import com.vayunmathur.shop.platform.ShopViewModel

private const val CART_TAG = "CartScreen"

/**
 * Cart: local lines grouped by shop, one checkout per shop at placement. Prices shown
 * are the add-time snapshot; the store re-prices authoritatively at checkout creation.
 */
@Composable
fun CartScreen(
    viewModel: ShopViewModel,
    onPayInApp: (platformId: String, shopDomain: String) -> Unit,
) {
    val messenger = rememberMessenger()
    // Persistence context hoisted once: rows stay stateless and context-free.
    val context = LocalContext.current
    val dark = isSystemInDarkTheme()
    AppScaffold(
        title = stringResource(R.string.cart),
        isRefreshing = viewModel.startingCheckout != null,
        refreshEnabled = false,
    ) { padding ->
        CartContent(
            cart = viewModel.cart,
            startingStore = viewModel.startingCheckout,
            onRemove = { viewModel.removeLine(it, context) },
            onCheckoutStore = { platformId, shop ->
                viewModel.checkoutStore(
                    platformId,
                    shop,
                    context,
                    dark,
                    onReady = { onPayInApp(platformId, shop) },
                    onError = messenger::show,
                )
            },
            modifier = Modifier.fillMaxSize().padding(padding),
        )
    }
}

/**
 * Opens a `continue_url` (or any merchant URL) in a Custom Tab, falling back to a plain
 * view intent. Used for checkout handoff and buy-by-URL fallback.
 */
fun openContinueUrl(
    context: Context,
    url: String,
) {
    val safeUrl = MerchantUrls.httpsUrl(url)
    if (safeUrl == null) {
        AppMessages.show(context.getString(R.string.payment_link_missing))
        return
    }
    val uri = safeUrl.toUri()
    try {
        val params = CustomTabColorSchemeParams.Builder().build()
        val intent =
            CustomTabsIntent
                .Builder()
                .setDefaultColorSchemeParams(params)
                .setShowTitle(true)
                .setShareState(CustomTabsIntent.SHARE_STATE_OFF)
                .build()
        if (context !is Activity) {
            intent.intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        intent.launchUrl(context, uri)
        return
    } catch (e: ActivityNotFoundException) {
        Log.status(CART_TAG, "custom tab unavailable; falling back to browser intent: ${e::class.simpleName}")
    } catch (e: SecurityException) {
        Log.status(CART_TAG, "custom tab denied; falling back to browser intent: ${e::class.simpleName}")
    } catch (e: AndroidRuntimeException) {
        Log.status(CART_TAG, "custom tab launch failed; falling back to browser intent: ${e::class.simpleName}")
    }
    try {
        val view =
            Intent(Intent.ACTION_VIEW, uri)
                .addCategory(Intent.CATEGORY_BROWSABLE)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(view)
    } catch (e: ActivityNotFoundException) {
        Log.status(CART_TAG, "no browser available for payment link: ${e::class.simpleName}")
        AppMessages.show(context.getString(R.string.payment_page_no_app))
    } catch (e: SecurityException) {
        Log.status(CART_TAG, "browser intent denied for payment link: ${e::class.simpleName}")
        AppMessages.show(context.getString(R.string.payment_page_no_app))
    }
}
