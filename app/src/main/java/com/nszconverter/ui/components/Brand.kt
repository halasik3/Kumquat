package com.nszconverter.ui.components

import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nszconverter.R
import com.nszconverter.ui.theme.Fredoka

/** The fruit mark next to "Kumquat" in Fredoka — for top bars. */
@Composable
fun KumquatWordmark(modifier: Modifier = Modifier, size: Dp = 28.dp) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(size * 0.3f)) {
        Image(painterResource(R.drawable.kumquat_mark), contentDescription = null, modifier = Modifier.height(size).aspectRatio(300f / 394f))
        Text(
            stringResource(R.string.ui_kumquat),
            fontFamily = Fredoka, fontWeight = FontWeight.SemiBold, fontSize = (size.value * 0.86f).sp,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

/** The app icon as a tile (fruit on the dark slate), for the welcome screen and About. */
@Composable
fun KumquatIconTile(size: Dp, modifier: Modifier = Modifier) {
    Box(
        modifier.size(size).clip(androidx.compose.foundation.shape.RoundedCornerShape(size * 0.22f)).background(Color(0xFF1A1C22)),
        contentAlignment = Alignment.Center,
    ) {
        Image(painterResource(R.drawable.kumquat_mark), contentDescription = "Kumquat", modifier = Modifier.height(size * 0.72f).aspectRatio(300f / 394f))
    }
}

/** Icon tile, the name large, and a line under it. */
@Composable
fun KumquatHero(tagline: String, modifier: Modifier = Modifier, icon: Dp = 112.dp) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        KumquatIconTile(icon)
        Text(stringResource(R.string.ui_kumquat), style = MaterialTheme.typography.displaySmall, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.padding(top = 16.dp))
        Text(tagline, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.padding(top = 4.dp).width(320.dp))
    }
}
