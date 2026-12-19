package com.vayunmathur.weather.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.material.Text
import com.vayunmathur.library.ui.IconArrowDownward
import com.vayunmathur.library.ui.IconArrowUpward
import com.vayunmathur.library.wearlink.weather.WearWeatherCurrent
import com.vayunmathur.library.wearlink.weather.WearWeatherDay
import com.vayunmathur.weather.R
import com.vayunmathur.weather.domain.WearTemperatureUnit
import com.vayunmathur.weather.domain.wearTemp

/**
 * Hero current-weather card matching Pixel Weather's watch home layout:
 * condition-tinted capsule card with condition label at top, weather glyph +
 * large current temperature + stacked high/low arrows across the center, and
 * feels-like temperature at the bottom.
 */
@Composable
fun WearCurrentWeatherCard(
    current: WearWeatherCurrent,
    today: WearWeatherDay?,
    tempUnit: WearTemperatureUnit,
    modifier: Modifier = Modifier,
) {
    val isLargeWatch = LocalConfiguration.current.screenWidthDp >= 225
    val cardHeight = if (isLargeWatch) 142.dp else 134.dp
    val tempSize = if (isLargeWatch) 36.sp else 30.sp
    val iconSize = if (isLargeWatch) 32.dp else 26.dp
    val highLowSize = if (isLargeWatch) 14.sp else 13.sp

    val baseSky = WearWeatherPalette.skyBaseColor(current.weatherCode, current.isDay)
    val glowSky = WearWeatherPalette.skyGlowColor(current.weatherCode, current.isDay)

    Box(
        modifier =
            modifier
                .fillMaxWidth(0.896f)
                .height(cardHeight)
                .clip(RoundedCornerShape(44.dp))
                .semantics(mergeDescendants = true) {},
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawRect(
                brush =
                    Brush.verticalGradient(
                        colors = listOf(glowSky, baseSky),
                    ),
            )
            drawCircle(
                brush =
                    Brush.radialGradient(
                        colors = listOf(Color.White.copy(alpha = 0.22f), Color.Transparent),
                        center = Offset(size.width * 0.22f, size.height * 0.22f),
                        radius = size.width * 0.55f,
                    ),
                center = Offset(size.width * 0.22f, size.height * 0.22f),
                radius = size.width * 0.55f,
            )
            drawCircle(
                brush =
                    Brush.radialGradient(
                        colors = listOf(Color.Black.copy(alpha = 0.16f), Color.Transparent),
                        center = Offset(size.width * 0.85f, size.height * 0.9f),
                        radius = size.width * 0.6f,
                    ),
                center = Offset(size.width * 0.85f, size.height * 0.9f),
                radius = size.width * 0.6f,
            )
        }

        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(horizontal = 8.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = stringResource(wearConditionStringRes(current.weatherCode)),
                color = WearWeatherPalette.TextPrimary,
                fontSize = 13.sp,
                lineHeight = 16.sp,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            )

            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.Center,
                ) {
                    WearConditionIcon(
                        code = current.weatherCode,
                        isDay = current.isDay,
                        size = iconSize,
                    )
                }

                Text(
                    text = wearTemp(current.temperatureC, tempUnit),
                    color = WearWeatherPalette.TextPrimary,
                    fontSize = tempSize,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )

                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.Center,
                ) {
                    if (today != null) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(1.dp),
                            horizontalAlignment = Alignment.Start,
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconArrowUpward(
                                    modifier = Modifier.size(15.dp),
                                    tint = WearWeatherPalette.HighTemp,
                                )
                                Spacer(Modifier.width(2.dp))
                                Text(
                                    text = wearTemp(today.temperatureMaxC, tempUnit),
                                    color = WearWeatherPalette.TextPrimary,
                                    fontSize = highLowSize,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                )
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconArrowDownward(
                                    modifier = Modifier.size(15.dp),
                                    tint = WearWeatherPalette.LowTemp,
                                )
                                Spacer(Modifier.width(2.dp))
                                Text(
                                    text = wearTemp(today.temperatureMinC, tempUnit),
                                    color = WearWeatherPalette.TextPrimary,
                                    fontSize = highLowSize,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }

            Text(
                text = stringResource(R.string.feels_like, wearTemp(current.apparentTemperatureC, tempUnit)),
                color = WearWeatherPalette.TextPrimary.copy(alpha = 0.92f),
                fontSize = 13.sp,
                lineHeight = 16.sp,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            )
        }
    }
}
