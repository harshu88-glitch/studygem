package ai.antigem.ui.donate

import ai.antigem.i18n.L
import ai.antigem.ui.settings.SettingsSection
import ai.antigem.ui.settings.search.SearchableSetting
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Settings → Donate: a big warm card, the ways to donate, and the free ways to help. */
@Composable
internal fun DonatePage(cardBg: Color, cardBorder: BorderStroke) {
    val context = LocalContext.current
    val P = L.donate.page
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 40.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        SearchableSetting(SettingsSection.DONATE, L.donate.page.heroTitle, keywords = "donate sponsor support momo money tip buymemomo") {
            HeroCard(cardBg) { Donate.open(context, Donate.links.first().url) }
        }

        SectionLabel(P.whereToDonate)
        Donate.links.forEach { link ->
            OptionRow(link.emoji, link.name(), link.note, cardBg, cardBorder) { Donate.open(context, link.url) }
        }
        OptionRow("✨", P.moreWays, P.moreWaysText, cardBg, cardBorder, onClick = null)

        SectionLabel(P.freeWays)
        SearchableSetting(SettingsSection.DONATE, L.donate.page.tellFriend, hint = L.donate.page.tellFriendText, keywords = "share recommend") {
            OptionRow("📣", P.tellFriend, P.tellFriendText, cardBg, cardBorder) { Donate.shareApp(context) }
        }
        SearchableSetting(SettingsSection.DONATE, L.donate.page.reportBug, hint = L.donate.page.reportBugText, keywords = "issue github problem") {
            OptionRow("🐞", P.reportBug, P.reportBugText, cardBg, cardBorder) { Donate.open(context, Donate.ISSUES_URL) }
        }
        SearchableSetting(SettingsSection.DONATE, L.donate.page.madeWithHelp, hint = L.donate.page.madeWithHelpText, keywords = "contributors credits thanks github") {
            OptionRow("💛", P.madeWithHelp, P.madeWithHelpText, cardBg, cardBorder) { Donate.open(context, Donate.CONTRIBUTORS_URL) }
        }
    }
}

/** The top card: a slowly flowing warm border, hearts floating up, a steaming momo, the note and the big button. */
@Composable
private fun HeroCard(cardBg: Color, onDonate: () -> Unit) {
    val motion = motionOn()
    val transition = rememberInfiniteTransition(label = "donateHero")
    val flow = transition.animateFloat(0f, 1f, infiniteRepeatable(tween(6000, easing = LinearEasing)), label = "border")
    val float = transition.animateFloat(0f, 1f, infiniteRepeatable(tween(7000, easing = LinearEasing)), label = "hearts")
    var burst by remember { mutableIntStateOf(0) }
    val borderColors = remember { listOf(DonatePink, DonateOrange, DonateViolet, DonatePink) }
    Box(
        Modifier
            .fillMaxWidth()
            .drawBehind {
                val shift = if (motion) flow.value * size.width * 2f else 0f
                drawRoundRect(
                    brush = Brush.linearGradient(
                        borderColors, start = Offset(shift, 0f), end = Offset(shift + size.width, size.height),
                        tileMode = TileMode.Mirror
                    ),
                    cornerRadius = CornerRadius(22.dp.toPx())
                )
            }
            .padding(2.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(cardBg)
    ) {
        if (motion) FloatingHearts({ float.value }, Modifier.matchParentSize())
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            SteamingMomo(64.dp)
            Spacer(Modifier.height(6.dp))
            Text(
                L.donate.page.heroTitle, fontSize = 20.sp, fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface, textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(8.dp))
            Text(
                L.donate.page.heroText, fontSize = 13.5.sp, lineHeight = 20.sp, textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(16.dp))
            GradientButton(L.donate.ask.buyMomo) {
                burst++
                onDonate()
            }
        }
        EmojiBurst(burst, "🥟", Modifier.align(Alignment.BottomCenter).padding(bottom = 30.dp))
    }
}

/** Seven small hearts drifting up the card, each at its own pace; drawn without recomposing. */
@Composable
private fun FloatingHearts(time: () -> Float, modifier: Modifier) {
    val hearts = remember {
        List(7) { i ->
            // x (share of the width), speed, offset, size, colour
            floatArrayOf(0.08f + (i * 0.13f) % 0.84f, 0.8f + (i % 3) * 0.25f, i / 7f, 10f + (i % 3) * 3f, (i % 3).toFloat())
        }
    }
    val colors = listOf(DonatePink, DonateOrange, DonateViolet)
    BoxWithConstraints(modifier) {
        val width = constraints.maxWidth.toFloat()
        val height = constraints.maxHeight.toFloat()
        hearts.forEach { h ->
            Icon(
                Icons.Filled.Favorite, null, tint = colors[h[4].toInt()],
                modifier = Modifier.size(h[3].dp).graphicsLayer {
                    val p = (time() * h[1] + h[2]) % 1f
                    translationX = h[0] * width + kotlin.math.sin(p * 6.28f) * 8f
                    translationY = height - p * (height + 40f)
                    alpha = 0.55f * kotlin.math.sin(p * 3.14f)
                }
            )
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text.uppercase(), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.8.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 4.dp, top = 10.dp, bottom = 2.dp)
    )
}

/** One way to donate or help. [onClick] null: a dashed "more coming" placeholder. */
@Composable
private fun OptionRow(
    emoji: String,
    title: String,
    note: String,
    cardBg: Color,
    cardBorder: BorderStroke,
    onClick: (() -> Unit)?
) {
    val interaction = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(16.dp)
    val dashColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.pressBounce(interaction) else Modifier.graphicsLayer { alpha = 0.6f })
            .clip(shape)
            .background(cardBg)
            .then(
                if (onClick != null) Modifier.border(cardBorder, shape).clickable(interactionSource = interaction, indication = null, onClick = onClick)
                else Modifier.drawBehind {
                    drawRoundRect(
                        dashColor, cornerRadius = CornerRadius(16.dp.toPx()),
                        style = Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 9f)))
                    )
                }
            )
            .padding(13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(42.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(Brush.linearGradient(listOf(DonatePink.copy(alpha = 0.18f), DonateViolet.copy(alpha = 0.18f)))),
            contentAlignment = Alignment.Center
        ) {
            Text(emoji, fontSize = 21.sp)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
            Text(note, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (onClick != null) {
            Icon(Icons.Outlined.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
