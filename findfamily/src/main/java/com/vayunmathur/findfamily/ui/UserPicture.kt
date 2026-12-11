package com.vayunmathur.findfamily.ui

import android.content.Context
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.vayunmathur.findfamily.data.User
import com.vayunmathur.library.image.ImageRequest
import com.vayunmathur.library.image.compose.AsyncImage
import com.vayunmathur.library.image.util.sha256
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.invisibleClickable
import kotlin.io.encoding.Base64

@Composable
fun UserPicture(
    user: User,
    size: Dp,
    grayscale: Boolean = false,
    contentDescription: String? = null,
    onClick: (() -> Unit)? = null,
) {
    // A contact with no display name is stored with an empty name (the picker
    // maps a missing DISPLAY_NAME to ""); first() on it would throw and crash
    // every list/map render of that person. An absent initial just draws the
    // plain circle.
    UserPicture(user.photo, user.name.firstOrNull(), size, grayscale, contentDescription, onClick)
}

/**
 * Builds the cached request for a person's face icon.
 *
 * Scrolling the people list re-composes these icons constantly, so the
 * request must be stable and cacheable through `:library:image`:
 * - a stable SHA-256 key (not `String.hashCode()`) is used for BOTH the
 *   memory and disk caches, so a second render of the same face is served
 *   from memory, and after memory eviction from disk, without refetching
 *   or re-decoding the source;
 * - an explicit decode size (the icon's pixel size) is set, so the loader
 *   never decodes a full-size photo into a 40 dp circle and the cache key
 *   does not drift with layout constraints / measured size;
 * - callers `remember` the result, so the base64 decode below does not run
 *   on every recomposition.
 */
internal fun peopleFaceRequest(context: Context, userPhoto: String, sizePx: Int): ImageRequest {
    val data: Any = if (userPhoto.startsWith("data")) {
        val cleanString = userPhoto.substringAfter("base64,")
        // The photo string is persisted in Room; a malformed base64 payload
        // must fail into the image loader (which shows nothing) rather than
        // throwing IllegalArgumentException during composition.
        runCatching { Base64.UrlSafe.decode(cleanString) }.getOrElse { userPhoto }
    } else {
        userPhoto
    }
    val cacheKey = "people-face-" + userPhoto.sha256()
    return ImageRequest.Builder(context)
        .data(data)
        .memoryCacheKey(cacheKey)
        .diskCacheKey(cacheKey)
        .size(sizePx)
        .build()
}

@Composable
fun UserPicture(
    userPhoto: String?,
    firstChar: Char?,
    size: Dp,
    grayscale: Boolean,
    contentDescription: String? = null,
    onClick: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val baseModifier = Modifier
        .clip(CircleShape)
        .size(size)
        .border(2.dp, MaterialTheme.colorScheme.primary, CircleShape)
    val interactiveModifier = if (onClick != null) {
        baseModifier
            .semantics {
                if (contentDescription != null) this.contentDescription = contentDescription
                role = Role.Button
            }
            .invisibleClickable(onClick)
    } else if (contentDescription != null) {
        baseModifier.semantics { this.contentDescription = contentDescription }
    } else {
        baseModifier
    }
    if (userPhoto != null) {
        val sizePx = with(LocalDensity.current) { size.roundToPx() }.coerceAtLeast(1)
        val request = remember(userPhoto, sizePx) { peopleFaceRequest(context, userPhoto, sizePx) }
        AsyncImage(
            request,
            contentDescription,
            interactiveModifier,
            contentScale = ContentScale.FillWidth,
            colorFilter = if (grayscale) ColorFilter.GrayScale else null,
        )
    } else {
        GreenCircle(size, firstChar, grayscale, contentDescription = contentDescription, onClick = onClick)
    }
}
