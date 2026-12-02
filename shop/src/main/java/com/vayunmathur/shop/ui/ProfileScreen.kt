package com.vayunmathur.shop.ui

import androidx.compose.runtime.Composable
import com.vayunmathur.shop.platform.ShopViewModel

/** Buyer profile. With [required] it is the first-run gate and the rest of the app stays locked until saved. */
@Composable
fun ProfileScreen(viewModel: ShopViewModel, required: Boolean) {
    ProfileContent(
        profile = viewModel.profile,
        required = required,
        onSave = { viewModel.saveProfile(it) },
    )
}
