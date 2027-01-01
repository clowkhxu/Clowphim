package com.nuvio.app.features.settings

import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.app_brand_name
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun AppBrandWordmark(
    height: Dp,
    modifier: Modifier = Modifier,
) {
    Text(
        text = stringResource(Res.string.app_brand_name),
        modifier = modifier.height(height),
        style = MaterialTheme.typography.titleLarge.copy(
            fontSize = (height.value * 0.78f).sp,
            lineHeight = (height.value * 0.9f).sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.5).sp,
        ),
        color = MaterialTheme.colorScheme.primary,
    )
}
