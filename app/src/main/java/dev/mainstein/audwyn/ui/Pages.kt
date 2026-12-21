package dev.mainstein.audwyn.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.background
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.mainstein.audwyn.R
import dev.mainstein.audwyn.S

/** A page opened from a tab (a tool, a settings group): a back arrow and a title over the usual scrolling column. */
@Composable
fun SubPage(title: String, onBack: () -> Unit, trailing: @Composable () -> Unit = {}, content: @Composable () -> Unit) {
    val p = LocalPalette.current
    BackHandler(onBack = onBack)
    Screen {
        Row(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(44.dp).clip(CircleShape).clickable(onClickLabel = S(R.string.back), onClick = onBack),
                contentAlignment = Alignment.Center,
            ) { Icon(R.drawable.ic_back, p.text, 24.dp, S(R.string.back)) }
            Spacer(Modifier.width(4.dp))
            Text(title, Modifier.weight(1f), fontSize = 22.sp, fontWeight = FontWeight.Bold, color = p.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            trailing()
        }
        content()
    }
}

/** A rounded square behind an icon, tinted with the icon's colour. */
@Composable
fun IconBadge(icon: Int, tint: Color, size: androidx.compose.ui.unit.Dp = 40.dp) {
    Box(Modifier.size(size).clip(RoundedCornerShape(size * 0.32f)).background(tint.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
        Icon(icon, tint, size * 0.5f)
    }
}

/** A section label above a group of cards. */
@Composable
fun SectionLabel(text: String) {
    Text(
        text.uppercase(), Modifier.padding(start = 6.dp, top = 6.dp), fontSize = 12.sp, letterSpacing = 0.6.sp,
        fontWeight = FontWeight.Bold, color = LocalPalette.current.muted,
    )
}

/** Tool colours: four blues, from sky to navy, so the tools stay in the app's blue family. */
object ToolColors {
    val blue = Color(0xFF3A7BD5)
    val sky = Color(0xFF1C9AD6)
    val indigo = Color(0xFF4A5FD0)
    val steel = Color(0xFF2D6AA8)
}
