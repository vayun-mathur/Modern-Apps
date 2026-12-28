package com.vayunmathur.auto.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vayunmathur.auto.domain.CarUiFormatters
import com.vayunmathur.library.ui.IconChat
import com.vayunmathur.library.ui.IconPerson
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text

/**
 * Deterministic Coolwalk contact monogram avatar circle with an optional
 * overlapping messaging-app source badge at the bottom-end corner.
 */
@Composable
fun CarContactAvatar(
    displayName: String,
    modifier: Modifier = Modifier,
    size: Dp = 52.dp,
    badgeLabel: String? = null,
    badgePackageName: String? = null,
    badgeBorderColor: Color = LocalCarPalette.current.cardSurface,
    ringColor: Color? = null,
) {
    val bgColor = contactAvatarColor(displayName)
    val initials = CarUiFormatters.monogramInitials(displayName)
    val showBadge = !badgeLabel.isNullOrBlank() || !badgePackageName.isNullOrBlank()

    Box(modifier = modifier.size(size)) {
        Surface(
            shape = CircleShape,
            color = bgColor,
            border = ringColor?.let { BorderStroke(2.dp, it) },
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(contentAlignment = Alignment.Center) {
                if (initials.isNotEmpty()) {
                    val fontSize =
                        when {
                            size >= 96.dp -> 38.sp
                            size >= 72.dp -> 28.sp
                            size >= 52.dp -> 20.sp
                            else -> 16.sp
                        }
                    Text(
                        text = initials,
                        fontSize = fontSize,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                        maxLines = 1,
                    )
                } else {
                    IconPerson(modifier = Modifier.size(size * 0.5f), tint = Color.White)
                }
            }
        }
        if (showBadge) {
            val badgeSize = (size * 0.42f).coerceIn(18.dp, 26.dp)
            val badgeColor =
                Color(
                    CarUiFormatters.messagingAppBadgeArgb(
                        packageName = badgePackageName.orEmpty(),
                        appLabel = badgeLabel.orEmpty(),
                    ),
                )
            val badgeInitial = badgeLabel?.trim()?.firstOrNull { it.isLetterOrDigit() }?.uppercaseChar()
            Box(
                modifier =
                    Modifier
                        .align(Alignment.BottomEnd)
                        .size(badgeSize)
                        .clip(CircleShape)
                        .background(badgeBorderColor),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier =
                        Modifier
                            .size(badgeSize - 3.dp)
                            .clip(CircleShape)
                            .background(badgeColor),
                    contentAlignment = Alignment.Center,
                ) {
                    if (badgeInitial != null) {
                        Text(
                            text = badgeInitial.toString(),
                            fontSize = if (badgeSize >= 22.dp) 11.sp else 9.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            maxLines = 1,
                        )
                    } else {
                        IconChat(modifier = Modifier.size(badgeSize * 0.55f), tint = Color.White)
                    }
                }
            }
        }
    }
}

/** Deterministic high-contrast Coolwalk avatar color for [seed]. */
internal fun contactAvatarColor(seed: String): Color =
    CAR_AVATAR_PALETTE[CarUiFormatters.avatarColorIndex(seed, CAR_AVATAR_PALETTE.size)]

private val CAR_AVATAR_PALETTE =
    listOf(
        Color(0xFF0277BD),
        Color(0xFFD84315),
        Color(0xFF00695C),
        Color(0xFF7B1FA2),
        Color(0xFF2E7D32),
        Color(0xFF283593),
        Color(0xFFC62828),
        Color(0xFF00838F),
    )
