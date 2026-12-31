package com.anindra.messages.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import com.anindra.messages.R
import com.anindra.messages.ui.theme.AppMarkBlue
import com.anindra.messages.ui.theme.AppMarkGradientEnd
import com.anindra.messages.ui.theme.AppMarkGradientStart

/**
 * The app's own icon drawn inside a square plate: the glossy blue gradient or
 * the flat blue 1.0.38 icon. Used by the About screen so it always shows the
 * launcher mark currently selected.
 */
@Composable
internal fun AppIconArt(
    classic: Boolean,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(percent = 24)
    Box(
        modifier = modifier
            .clip(shape)
            .background(
                Brush.linearGradient(
                    if (classic) listOf(AppMarkBlue, AppMarkBlue)
                    else listOf(AppMarkGradientStart, AppMarkGradientEnd)
                )
            ),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_about_app),
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.fillMaxSize(0.65f)
        )
    }
}
