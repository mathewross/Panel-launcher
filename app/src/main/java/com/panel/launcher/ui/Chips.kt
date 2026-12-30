package com.panel.launcher.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BatteryChargingFull
import androidx.compose.material.icons.outlined.Directions
import androidx.compose.material.icons.outlined.FlashlightOn
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Umbrella
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.panel.launcher.LauncherViewModel

private class SmartChip(val icon: ImageVector, val text: String, val onClick: () -> Unit)

private val MeetingLink = Regex(
    "(https?://)?(meet\\.google\\.com|[a-z0-9.-]*zoom\\.us|teams\\.microsoft\\.com|teams\\.live\\.com)/\\S+",
    RegexOption.IGNORE_CASE,
)

/**
 * "At a glance", but more: chips that appear only when they're useful right now — rain soon,
 * directions or a meeting link for what's next, charge time, headphones, a copied link, torch.
 */
@Composable
fun SmartChips(vm: LauncherViewModel, modifier: Modifier = Modifier) {
    if (!vm.prefs.smartChips) return
    val ctx = LocalContext.current
    val now = vm.now
    val status = vm.status
    val clipReady = remember(vm.resumeTick, now, vm.clipTick) { vm.copiedLinkAvailable() }
    val chips = buildList {
        if (vm.torchOn) add(SmartChip(Icons.Outlined.FlashlightOn, "Torch on · turn off") { vm.toggleTorch() })
        vm.weather?.rainAt?.takeIf { it > now && it - now < 2 * 60 * 60_000L }?.let { at ->
            val mins = ((at - now) / 60_000).toInt()
            add(SmartChip(Icons.Outlined.Umbrella, if (mins < 60) "Rain in $mins min" else "Rain from ${Fmt.shortTime(ctx, at)}") {
                vm.openWeather()
            })
        }
        vm.upNextEvents.firstOrNull { !it.allDay && it.end > now && it.begin - now < 60 * 60_000L }?.let { e ->
            val link = MeetingLink.find(listOfNotNull(e.location, e.description).joinToString(" "))?.value
            when {
                link != null -> add(SmartChip(Icons.Outlined.Videocam, "Join ${e.title}") {
                    vm.openUrlIn(ctx, if (link.startsWith("http")) link else "https://$link")
                })
                !e.location.isNullOrBlank() -> add(SmartChip(Icons.Outlined.Directions, "Navigate to ${e.location}") {
                    vm.navigateTo(ctx, e.location ?: "")
                })
            }
        }
        if (status.charging && status.battery in 0..99) {
            add(SmartChip(
                Icons.Outlined.BatteryChargingFull,
                if (status.fullAt > now) "Full by ${Fmt.shortTime(ctx, status.fullAt)}" else "Charging · ${status.battery}%",
            ) { vm.start(ctx, android.content.Intent(android.content.Intent.ACTION_POWER_USAGE_SUMMARY)) })
        }
        if (status.headphones) add(SmartChip(Icons.Outlined.Headphones, "Headphones · play music") { vm.openMusic(ctx) })
        if (clipReady) add(SmartChip(Icons.Outlined.Link, "Open copied link") { vm.openCopiedLink(ctx) })
    }
    AnimatedVisibility(chips.isNotEmpty(), modifier, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
        val p = LocalTiles.current
        Row(
            Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            chips.forEach { c ->
                Row(
                    Modifier
                        .surface(RoundedCornerShape(50), p, frost = 0.55f)
                        .clip(RoundedCornerShape(50))
                        .clickable(onClick = c.onClick)
                        .padding(start = 12.dp, end = 14.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(c.icon, null, tint = p.fg, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(7.dp))
                    Text(c.text, color = p.fg, fontSize = 13.5.sp, fontWeight = FontWeight.Medium,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn220())
                }
            }
        }
    }
}

private fun Modifier.widthIn220() = this.then(Modifier.padding(0.dp)).widthIn(max = 220.dp)
