package app.kept.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import app.kept.R
import app.kept.ui.components.ambientGlow
import app.kept.ui.components.keptClickable
import app.kept.ui.theme.Kept
import app.kept.ui.theme.KeptIcons

/** Covers everything while App Lock is locked. Nothing behind it is visible or reachable. */
@Composable
fun LockScreen(onUnlock: () -> Unit) {
    val k = Kept.colors
    Box(Modifier.fillMaxSize().background(k.background).ambientGlow(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(32.dp)) {
            Box(Modifier.size(96.dp).clip(RoundedCornerShape(28.dp)).background(Color(0xFF0F6E56)), contentAlignment = Alignment.Center) {
                Image(painterResource(R.drawable.ic_launcher_foreground), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.requiredSize(144.dp))
            }
            Spacer(Modifier.height(24.dp))
            Text("Kept is locked", style = MaterialTheme.typography.headlineSmall, color = k.ink)
            Text("Your receipts stay private.", style = MaterialTheme.typography.bodyMedium, color = k.muted, modifier = Modifier.padding(top = 6.dp))
            Spacer(Modifier.height(28.dp))
            Box(
                Modifier.height(56.dp).clip(CircleShape).background(k.accent).keptClickable(pressed = 0.95f, onClick = onUnlock).padding(horizontal = 28.dp),
                contentAlignment = Alignment.Center,
            ) {
                androidx.compose.foundation.layout.Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(KeptIcons.Lock, contentDescription = null, tint = k.onAccent, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.size(10.dp))
                    Text("Unlock", style = MaterialTheme.typography.titleSmall, color = k.onAccent)
                }
            }
        }
    }
}
