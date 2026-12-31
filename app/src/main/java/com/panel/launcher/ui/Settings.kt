package com.panel.launcher.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings as SystemSettings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.panel.launcher.LauncherViewModel
import com.panel.launcher.PickTarget
import com.panel.launcher.data.CalendarRepository
import com.panel.launcher.data.DockPosition
import com.panel.launcher.data.HeaderStyle
import com.panel.launcher.data.TileStyle
import com.panel.launcher.data.WeatherRepository
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.size

private val Subtle = Color(0xFF9A9AA0)
private val Blue = Color(0xFF0A84FF)

@Composable
fun BoxScope.SettingsScreen(
    visible: Boolean,
    vm: LauncherViewModel,
    onClose: () -> Unit,
    onPick: (PickTarget) -> Unit,
    requestLocation: () -> Unit,
    requestCalendar: () -> Unit,
    pickWallpaper: () -> Unit,
) {
    AnimatedVisibility(
        visible,
        enter = slideInVertically { it / 3 } + fadeIn(),
        exit = slideOutVertically { it / 3 } + fadeOut(),
    ) {
        Column(
            Modifier.fillMaxSize().background(Color.Black).statusBarsPadding().navigationBarsPadding().imePadding(),
        ) {
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Settings", color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                TextButton(onClick = onClose) { Text("Done", color = Blue, fontSize = 17.sp) }
            }
            Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
                SettingsBody(vm, onPick, requestLocation, requestCalendar, pickWallpaper)
            }
        }
    }
}

@Composable
private fun SettingsBody(
    vm: LauncherViewModel,
    onPick: (PickTarget) -> Unit,
    requestLocation: () -> Unit,
    requestCalendar: () -> Unit,
    pickWallpaper: () -> Unit,
) {
    val ctx = LocalContext.current
    val p = vm.prefs
    val isDefault = remember(vm.now) {
        ctx.packageManager.resolveActivity(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0,
        )?.activityInfo?.packageName == ctx.packageName
    }
    if (!isDefault) {
        Group(null) {
            ActionRow("Set Panel as your home app", "Makes the Home button open Panel", Blue) {
                vm.start(ctx, Intent(SystemSettings.ACTION_HOME_SETTINGS))
            }
        }
    }

    Group("Home screen") {
        ChoiceRow(
            "Top section",
            listOf("Boxes" to HeaderStyle.BOXES, "Glance" to HeaderStyle.GLANCE),
            p.headerStyle,
        ) { p.headerStyle = it }
        Divider()
        ChoiceRow("Box style", listOf("Glass" to TileStyle.GLASS, "Light" to TileStyle.LIGHT, "Dark" to TileStyle.DARK), p.tileStyle) { p.tileStyle = it }
        Divider()
        ChoiceRow(
            "Text on wallpaper",
            listOf("Auto" to "auto", "Dark text" to "light", "White text" to "dark"),
            p.wallpaperTone,
        ) { p.wallpaperTone = it }
        Divider()
        SliderRow("Grid columns", p.columns, 3..7, "${p.columns} across", steps = 3) { p.columns = it }
        Divider()
        SliderRow("Icon size", p.iconScale, 70..130, "${p.iconScale}%") { p.iconScale = it }
        Divider()
        SliderRow("Icon roundness", p.iconRoundness, 0..50, if (p.iconRoundness >= 50) "Circle" else "${p.iconRoundness}%") {
            p.iconRoundness = it
        }
        Divider()
        SwitchRow("Show app names", p.showLabels) { p.showLabels = it }
        Divider()
        ChoiceRow(
            "Dock",
            listOf("Left" to DockPosition.LEFT, "Right" to DockPosition.RIGHT, "Bottom" to DockPosition.BOTTOM),
            p.dockPosition,
        ) { p.dockPosition = it }
        if (p.dockPosition != DockPosition.BOTTOM) {
            Divider()
            SliderRow(
                "Dock height", p.dockHeight, 0..100,
                when {
                    p.dockHeight <= 2 -> "Top"
                    p.dockHeight >= 98 -> "Bottom"
                    else -> "${p.dockHeight}%"
                },
            ) { p.dockHeight = it }
        }
        Divider()
        SwitchRow("Show Up next box", p.showUpNext) { p.showUpNext = it }
        Divider()
        ChoiceRow(
            "Bottom bar",
            listOf("Panel" to "panel", "Google search" to "google", "Hidden" to "hidden"),
            p.bottomBar,
        ) { mode -> (ctx as? android.app.Activity)?.let { vm.setBottomBar(it, mode) } }
        Text(
            when (p.bottomBar) {
                "google" -> "Google's own search bar widget (with AI Mode, Lens and voice, as Google provides them). Long-press it for options."
                "hidden" -> "Swipe up or sideways for your apps and search; long-press empty space for settings and widgets."
                else -> "Settings, search and all apps in one glass bar."
            },
            color = Subtle, fontSize = 12.sp, modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
        )
        if (p.bottomBar == "panel") {
            Divider()
            ChoiceRow("Search opens", listOf("Google" to "google", "My apps" to "apps"), p.searchTarget) { p.searchTarget = it }
        }
        Divider()
        SwitchRow("Show battery, Wi-Fi & signal", p.showStatus) { p.showStatus = it; vm.refreshStatus() }
        Divider()
        SwitchRow("Hide status bar on home screen", p.hideStatusBar) { p.hideStatusBar = it }

        Text(
            "Android can't hide just the clock, so this hides the whole bar (battery and signal too) " +
                "while you're on the home screen. Swipe down from the top to peek at it.",
            color = Subtle, fontSize = 12.sp, modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
        )
        Divider()
        SwitchRow("Always portrait", p.lockPortrait) { p.lockPortrait = it }
        Divider()
        ChoiceRow(
            "Double-tap empty space",
            listOf("Nothing" to "none", "Torch" to "torch", "Google" to "google", "Lens" to "lens",
                "Apps" to "apps", "Notifications" to "notifications", "Agenda" to "agenda"),
            p.doubleTapAction,
        ) { p.doubleTapAction = it }
        Divider()
        SwitchRow("Swipe down for notifications", p.swipeDownShade) { p.swipeDownShade = it }
        Divider()
        SwitchRow("Swipe up for app panel", p.swipeUpPanel) { p.swipeUpPanel = it }
        Divider()
        ChoiceRow(
            "App animations",
            listOf("Off" to "off", "Quick" to "quick", "Fluid" to "fluid", "Cinematic" to "cinematic"),
            if (p.openAnimation) p.animationStyle else "off",
        ) { p.openAnimation = it != "off"; if (it != "off") p.animationStyle = it }
        val animationsOff = remember(vm.resumeTick) {
            fun scale(name: String) = SystemSettings.Global.getFloat(ctx.contentResolver, name, 1f)
            scale(SystemSettings.Global.ANIMATOR_DURATION_SCALE) == 0f || scale(SystemSettings.Global.TRANSITION_ANIMATION_SCALE) == 0f
        }
        if (animationsOff) Text(
            "Your phone's own animations are turned off, which hides these too. Look for \"Remove animations\" in " +
                "Accessibility settings, or the animation scales in Developer options.",
            color = Color(0xFFFF9F0A), fontSize = 12.sp, modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
        )
        Divider()
        ChoiceRow("App panel slides from", listOf("Left" to true, "Right" to false), p.sidebarOnLeft) { p.sidebarOnLeft = it }
        Divider()
        SwitchRow("Recent apps at top of app panel", p.showRecents) { p.showRecents = it }
        Divider()
        SwitchRow("Smart suggestions", p.smartSuggestions) { p.smartSuggestions = it }
        Text(
            "Learns which apps you open at which times of day (on your phone only) and suggests them at the top of the app panel.",
            color = Subtle, fontSize = 12.sp, modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
        )
        Divider()
        SwitchRow("Show next alarm", p.showAlarm) { p.showAlarm = it; vm.onResume() }
    }

    Group("Look") {
        SwitchRow("Pixel font (Google Sans)", p.pixelFont) { p.pixelFont = it }
        Divider()
        SwitchRow("Tilt effects", p.motionEffects) { p.motionEffects = it; if (it) vm.tiltSensor.start(vm) else vm.tiltSensor.stop(vm) }
        Text(
            "Your Panel wallpaper shifts behind the icons and light glints across the glass as you tilt the phone.",
            color = Subtle, fontSize = 12.sp, modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
        )
        Divider()
        SwitchRow("Rolling clock digits", p.rollingDigits) { p.rollingDigits = it }
        Divider()
        SwitchRow("Live weather effects", p.liveWeather) { p.liveWeather = it }
        if (p.liveWeather) {
            Divider()
            ChoiceRow(
                "Try it on home (25 seconds)",
                listOf("Rain" to 63, "Snow" to 75, "Storm" to 95, "Fog" to 45, "Clear" to 0),
                vm.previewCode ?: -1,
            ) { vm.previewWeather(it) }
        }
        Divider()
        SwitchRow("Living wallpaper", p.livingWallpaper) { p.livingWallpaper = it }
        Text(
            "Your Panel photo warms at sunrise and sunset and dims at night, following the real sun where you are.",
            color = Subtle, fontSize = 12.sp, modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
        )
        Divider()
        SwitchRow("Smart chips", p.smartChips) { p.smartChips = it; vm.refreshStatus() }
        Text(
            "Rain soon, directions or a meeting link for what's next, charge time, headphones, a copied link.",
            color = Subtle, fontSize = 12.sp, modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
        )
        Divider()
        SwitchRow("Bedside mode", p.bedsideMode) { p.bedsideMode = it; vm.refreshStatus() }
        Text(
            "Charging between 9 pm and 7 am turns home into a dim nightstand clock, which stays up over the " +
                "lock screen if the phone locks while it's showing. Tap to leave.",
            color = Subtle, fontSize = 12.sp, modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
        )
        Divider()
        ActionRow("Preview bedside clock", "See it now, without waiting for tonight", Blue) {
            vm.start(
                ctx,
                Intent(ctx, com.panel.launcher.BedsideActivity::class.java)
                    .putExtra(com.panel.launcher.BedsideActivity.EXTRA_PREVIEW, true),
            )
        }
        if (p.bedsideMode) {
            Divider()
            SwitchRow("Keep screen on in bedside mode", p.bedsideKeepOn) { p.bedsideKeepOn = it }
        }
        Divider()
        SliderRow("Frosted glass", p.glassFrost, 0..100, if (p.glassFrost == 0) "Clear" else "${p.glassFrost}%") { p.glassFrost = it }
        Text(
            "Makes the boxes, dock and pills more frosted so text stays readable over busy photos. " +
                "The bottom bar follows this too.",
            color = Subtle, fontSize = 12.sp, modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
        )
        Divider()
        Text(
            when {
                vm.wallpaper != null -> "Frosted glass is using your Panel wallpaper photo."
                vm.canReadSystemWallpaper -> "Frosted glass is using your phone's wallpaper."
                else -> "For real frosted glass, Panel needs to see your wallpaper. Either choose your " +
                    "wallpaper photo in Panel (Wallpaper photo, below; you can also set it as the " +
                    "phone's wallpaper from there), or allow Panel to read the phone's wallpaper. " +
                    "Android only allows that with \"All files access\"."
            },
            color = Subtle, fontSize = 13.sp, modifier = Modifier.padding(16.dp),
        )
        if (vm.wallpaper == null && !vm.canReadSystemWallpaper && android.os.Build.VERSION.SDK_INT >= 30) {
            Divider()
            ActionRow("Use phone wallpaper for glass", "Opens Android's \"All files access\" page for Panel", Blue) {
                vm.start(
                    ctx,
                    Intent(
                        SystemSettings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        Uri.parse("package:${ctx.packageName}"),
                    ),
                )
            }
        }
    }

    val hidden = p.hiddenApps.mapNotNull { vm.appsByKey[it] }
    if (hidden.isNotEmpty()) {
        Group("Hidden apps") {
            Text(
                "Hidden from the app panel's list and suggestions. Search still finds them.",
                color = Subtle, fontSize = 13.sp, modifier = Modifier.padding(16.dp),
            )
            hidden.forEach { app ->
                Divider()
                ActionRow(app.label, "Tap to show again", Blue) { vm.setHidden(app, false) }
            }
        }
    }

    Group("Icons") {
        ChoiceRow(
            "Icon style",
            listOf("Original" to "original", "Themed" to "themed", "Icon pack" to "pack"),
            p.iconStyle,
        ) { vm.setIconStyle(it) }
        Divider()
        SwitchRow("Icons in wallpaper colours", p.iconTint == "wallpaper") { p.iconTint = if (it) "wallpaper" else "off" }
        Divider()
        SliderRow("Pastel", p.iconPastel, 0..100, if (p.iconPastel == 0) "Off" else "${p.iconPastel}%") { p.iconPastel = it }
        Divider()
        ChoiceRow(
            "Shape",
            listOf("Rounded" to "rounded", "Squircle" to "squircle", "Circle" to "circle"),
            p.iconShape,
        ) { p.iconShape = it }
        Divider()
        SwitchRow("Soft backgrounds", p.softIconBackgrounds) {
            p.softIconBackgrounds = it
            vm.refreshApps()
        }
        Text(
            "Gives each icon's background (and the white plate behind older app icons) a gentle " +
                "tint of its own colour, so mismatched icons sit together better.",
            color = Subtle, fontSize = 12.sp, modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
        )
        if (p.iconStyle == "themed") {
            Text(
                "Pixel-style themed icons in your wallpaper colours. Apps that don't provide one keep their normal icon.",
                color = Subtle, fontSize = 12.sp, modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
            )
        }
        if (p.iconStyle == "pack") {
            val packs = remember { vm.iconPacks() }
            if (packs.isEmpty()) {
                Text(
                    "No icon packs installed. Get one from the Play Store (search \"icon pack\"; Nova/ADW " +
                        "compatible packs work), then pick it here.",
                    color = Subtle, fontSize = 12.sp, modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
                )
            }
            packs.forEach { pack ->
                Divider()
                ActionRow(
                    (if (p.iconPack == pack.packageName) "✓  " else "") + pack.label,
                    null, if (p.iconPack == pack.packageName) Blue else null,
                ) { vm.setIconStyle("pack", pack.packageName) }
            }
        }
    }

    if (p.headerStyle == HeaderStyle.GLANCE) {
        Group("Glance style") {
            SliderRow("Clock size", p.glanceClockSize, 40..140, "${p.glanceClockSize}") { p.glanceClockSize = it }
            Divider()
            ChoiceRow(
                "Weight",
                listOf("Thin" to 200, "Light" to 300, "Regular" to 400, "Medium" to 500, "Bold" to 700),
                p.glanceWeight,
            ) { p.glanceWeight = it }
            Divider()
            ChoiceRow("Font", ClockFonts.map { it.second to it.first }, p.glanceFont) {
                p.glanceFont = it
            }
            Divider()
            ChoiceRow("Alignment", listOf("Left" to "start", "Centre" to "center"), p.glanceAlign) { p.glanceAlign = it }
            Divider()
            ChoiceRow("Events shown", listOf("0" to 0, "1" to 1, "2" to 2, "3" to 3), p.glanceEvents) { p.glanceEvents = it }
            Divider()
            SwitchRow("Day ring", p.dayRing) { p.dayRing = it }
            Text(
                "Today as an arc around the clock: midnight to midnight, gold for daylight, a segment for each event, " +
                    "blue dots for rain. Drag along it to look through the day.",
                color = Subtle, fontSize = 12.sp, modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
            )
            Divider()
            SwitchRow("Show date", p.glanceShowDate) { p.glanceShowDate = it }
            Divider()
            SwitchRow("Show weather", p.glanceShowWeather) { p.glanceShowWeather = it }
            Divider()
            SwitchRow("Show next alarm", p.glanceShowAlarm) { p.glanceShowAlarm = it }
        }
    }

    Group("Time & date box numbers") {
        SliderRow("Size", p.boxNumberScale, 70..150, "${p.boxNumberScale}%") { p.boxNumberScale = it }
        Divider()
        ChoiceRow(
            "Weight",
            listOf("Light" to 300, "Regular" to 400, "Medium" to 500, "Bold" to 700, "Black" to 900),
            p.boxNumberWeight,
        ) { p.boxNumberWeight = it }
        Divider()
        ChoiceRow("Font", ClockFonts.map { it.second to it.first }, p.boxNumberFont) {
            p.boxNumberFont = it
        }
        Text(
            "Very large sizes shrink automatically so the time always fits its box.",
            color = Subtle, fontSize = 12.sp, modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
        )
    }

    Group("Wallpaper photo") {
        ActionRow(
            if (vm.wallpaper == null) "Choose wallpaper photo" else "Change wallpaper photo",
            vm.wallpaperStatus ?: "Needed for tilt, living wallpaper and the live lock screen. No storage permission.",
            Blue, pickWallpaper,
        )
        if (vm.wallpaper != null) {
            Divider()
            SwitchRow("Living photo", p.livingPhoto) { p.livingPhoto = it; vm.preparePhotoLayers() }
            Text(
                "Separates the people from the background, so rain falls behind them, snow settles on them and the light " +
                    "moves across them. Done on your phone; the photo is never uploaded.",
                color = Subtle, fontSize = 12.sp, modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
            )
            Divider()
            SwitchRow("Also set as phone wallpaper", p.syncPhoneWallpaper) { p.syncPhoneWallpaper = it; if (it) vm.useAsSystemWallpaper() }
            Divider()
            ActionRow("Remove photo", "Go back to your phone's wallpaper", Color(0xFFFF453A)) { vm.clearWallpaper() }
        }
    }

    Group("Lock screen") {
        val live = remember(vm.resumeTick) { com.panel.launcher.PanelWallpaperService.onLockScreen(ctx) }
        ActionRow(
            if (live) "Panel's live wallpaper is on your lock screen" else "Put Panel on your lock screen",
            when {
                vm.wallpaper == null -> "Choose a wallpaper photo above first, then come back here."
                live -> "Tap to change it. It follows the tilt, live weather and living wallpaper switches."
                else -> "Not on yet: your lock screen is showing a still picture. Tap here, then Set wallpaper › " +
                    "Home and lock screens. The shape, tilt, rain and text below only work once this is done."
            },
            if (live) null else Blue,
        ) { if (vm.wallpaper == null) pickWallpaper() else vm.openLiveWallpaperPicker(ctx) }
        Divider()
        ChoiceRow("Photo shape", LockScene.shapes.map { it.second to it.first }, p.lockShape) {
            p.lockShape = it
            if (it != "none" && vm.wallpaper != null) vm.previewLockShape()
        }
        if (p.lockShape != "none" && vm.wallpaper != null) ActionRow("Try the unlock animation", "Shows it on your home screen", Blue) { vm.previewLockShape() }
        Text(
            (if (!live) "Waiting for Panel's live wallpaper (above). " else "") +
                "Frames your photo in a shape while the phone is locked. When you unlock, it opens out into the home screen.",
            color = Subtle, fontSize = 12.sp, modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
        )
        Divider()
        SwitchRow("Show weather & next event", p.lockInfo) { p.lockInfo = it }
        Text(
            (if (p.lockInfo && !live) "Waiting for Panel's live wallpaper (above). " else "") +
                "Drawn on the live wallpaper and in bedside mode while the phone is locked. Anyone who picks up your phone can read it.",
            color = Subtle, fontSize = 12.sp, modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
        )
        if (p.lockInfo) {
            Divider()
            SliderRow("Position", p.lockInfoPosition, 25..85, "${p.lockInfoPosition}% down") { p.lockInfoPosition = it }
        }
        Divider()
        val askNotifications = androidx.activity.compose.rememberLauncherForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
        ) { ok ->
            vm.setNextUpNotification(ok)
            if (!ok) vm.toast("Allow notifications for Panel in Android's app settings first")
        }
        SwitchRow("Next event notification", p.nextUpNotification) { on ->
            when {
                on && !vm.hasCalendar -> requestCalendar()
                on && !com.panel.launcher.data.NextUpNotification.hasPermission(ctx) ->
                    askNotifications.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                else -> vm.setNextUpNotification(on)
            }
        }
        Text(
            "Silent, from an hour before a timed event until ten minutes in, with a countdown and a Join or Navigate button." +
                if (p.nextUpNotification) "\n" + (
                    vm.upNextEvents.firstOrNull { !it.allDay && it.begin + 10 * 60_000L > vm.now }?.let {
                        val from = it.begin - 60 * 60_000L
                        if (from <= vm.now) "Showing now: ${it.title}"
                        else "Next: ${it.title}, from ${Fmt.dayLabel(Fmt.day(from), Fmt.day(vm.now))} ${Fmt.shortTime(ctx, from)}"
                    } ?: "No timed events coming up."
                    ) else "",
            color = Subtle, fontSize = 12.sp, modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
        )
    }

    if (vm.calendars.isNotEmpty()) {
        Group("Up next calendars") {
            Text(
                "Choose which calendars appear in Up next. Turned-off calendars still show in the agenda" +
                    if (p.filterAgenda) " — unless the option at the bottom is on." else ".",
                color = Subtle, fontSize = 13.sp, modifier = Modifier.padding(16.dp),
            )
            val hidden = p.upNextHiddenCalendars.toSet()
            vm.calendars.groupBy { it.account }.forEach { (account, cals) ->
                Divider()
                Text(
                    account.ifBlank { "On this phone" }, color = Subtle, fontSize = 12.sp,
                    modifier = Modifier.padding(start = 16.dp, top = 10.dp, end = 16.dp),
                )
                cals.forEach { cal ->
                    Row(
                        Modifier.fillMaxWidth()
                            .clickable { vm.setCalendarInUpNext(cal.id, cal.id.toString() in hidden) }
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        androidx.compose.foundation.layout.Box(
                            Modifier.size(12.dp).clip(androidx.compose.foundation.shape.CircleShape)
                                .background(Color(cal.color or 0xFF000000.toInt())),
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(cal.name, color = Color.White, fontSize = 16.sp, modifier = Modifier.weight(1f))
                        Switch(
                            checked = cal.id.toString() !in hidden,
                            onCheckedChange = { vm.setCalendarInUpNext(cal.id, it) },
                        )
                    }
                }
            }
            Divider()
            SwitchRow("Show all-day events in Up next", p.upNextAllDay) { p.upNextAllDay = it }
            Divider()
            SwitchRow("Filter the agenda too", p.filterAgenda) { p.filterAgenda = it }
        }
    }

    Group("Notifications") {
        SwitchRow("Glow & previews on icons", p.showBadges) { p.showBadges = it }
        Divider()
        ActionRow(
            if (vm.hasNotificationAccess) "Notification access: on" else "Allow notification access",
            if (vm.hasNotificationAccess) "Icons glow, and long-press shows notifications you can open, reply to or clear. Tap to turn off."
            else "Needed for icon glow, previews and replies. Optional, and the kind of access some banking apps dislike.",
            if (vm.hasNotificationAccess) null else Blue,
        ) { vm.openNotificationAccess(ctx) }
        Text(
            "App shortcuts in the long-press sheet need no permission, only that Panel is your default home app. " +
                "If Android says \"Restricted setting\" when allowing access: App info › ⋮ › Allow restricted settings.",
            color = Subtle, fontSize = 12.sp, modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
        )
    }

    Group("Music") {
        SwitchRow("Show music controls", p.showMusic) { p.showMusic = it }
        Divider()
        Text(
            "Spotify (no extra permissions): in Spotify, open Settings and turn on " +
                "\"Device broadcast status\". Panel can then show the song and art, with " +
                "play/pause, next and previous.",
            color = Subtle, fontSize = 13.sp, modifier = Modifier.padding(16.dp),
        )
        if (vm.apps.any { it.packageName == com.panel.launcher.data.MediaRepository.SPOTIFY_PACKAGE }) {
            Divider()
            ActionRow("Open Spotify", "To turn on Device broadcast status", Blue) {
                vm.apps.firstOrNull { it.packageName == com.panel.launcher.data.MediaRepository.SPOTIFY_PACKAGE }
                    ?.let { vm.launch(it) }
            }
        }
        Divider()
        ActionRow(
            if (vm.hasNotificationAccess) "Full controls: on" else "Full controls for any music app",
            if (vm.hasNotificationAccess) "Using notification access. Tap to turn it off."
            else "Adds shuffle/like buttons and works with any app, but needs notification access, " +
                "which some banking apps dislike. Optional.",
            if (vm.hasNotificationAccess) null else Blue,
        ) {
            val component = android.content.ComponentName(ctx, com.panel.launcher.MediaListener::class.java)
            val detail = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                Intent(SystemSettings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                    .putExtra(SystemSettings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, component.flattenToString())
            } else null
            if (detail == null || !vm.start(ctx, detail)) {
                vm.start(ctx, Intent(SystemSettings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            }
        }
        if (!vm.hasNotificationAccess) {
            Text(
                "If Android says \"Restricted setting\" (it does for apps not from the Play Store): " +
                    "open Android app settings below, tap ⋮ › Allow restricted settings, then try again.",
                color = Subtle, fontSize = 12.sp, modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
            )
        }
    }

    Group("Weather") {
        ChoiceRow("Units", listOf("°C" to false, "°F" to true), p.fahrenheit) { p.fahrenheit = it }
        Divider()
        CityRow(vm)
        if (p.cityLat.isBlank() && !WeatherRepository.hasLocationPermission(ctx)) {
            Divider()
            ActionRow("Use my location", "Approximate location only, used just for the forecast", Blue, requestLocation)
        }
        Divider()
        ActionRow("Weather tile opens", vm.appsByKey[p.weatherApp]?.label ?: "Not chosen yet", null) { onPick(PickTarget.WEATHER) }
        Divider()
        val w = vm.weather
        ActionRow(
            "Refresh now",
            vm.weatherError ?: w?.let { "Updated ${Fmt.shortTime(ctx, it.fetchedAt)}" + (it.place.takeIf { s -> s.isNotBlank() }?.let { s -> " · $s" } ?: "") } ?: "—",
            Blue,
        ) { vm.refreshWeather(force = true) }
    }

    Group("What the boxes open") {
        ActionRow("Clock", vm.appsByKey[p.clockApp]?.label ?: "System default", null) { onPick(PickTarget.CLOCK) }
        Divider()
        ActionRow("Calendar", vm.appsByKey[p.calendarApp]?.label ?: "System default", null) { onPick(PickTarget.CALENDAR) }
    }

    Group("Permissions") {
        val cal = CalendarRepository.hasPermission(ctx)
        ActionRow("Calendar", if (cal) "Allowed — showing upcoming events" else "Tap to allow, for Up next & agenda", if (cal) null else Blue) {
            if (!cal) requestCalendar()
        }
        Divider()
        ActionRow("Open Android app settings", "Change or revoke Panel's permissions", null) {
            vm.start(ctx, Intent(SystemSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}")))
        }
    }

    Group("Backup") {
        val activity = ctx as? android.app.Activity
        val saver = androidx.activity.compose.rememberLauncherForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/json"),
        ) { uri -> uri?.let { vm.exportSettings(ctx, it) } }
        val opener = androidx.activity.compose.rememberLauncherForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
        ) { uri -> if (uri != null && activity != null) vm.importSettings(activity, uri) }
        ActionRow("Back up to a file", "Your layout, folders, dock and every setting", Blue) {
            saver.launch("panel-backup-${java.time.LocalDate.now()}.json")
        }
        Divider()
        ActionRow("Restore from a file", "Replaces your current setup, then restarts Panel", Blue) {
            opener.launch(arrayOf("application/json", "text/plain", "*/*"))
        }
        Text(
            "Widgets aren't included; add them again after restoring.",
            color = Subtle, fontSize = 12.sp, modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
        )
    }

    Group("Privacy") {
        Text(
            "Panel doesn't use an accessibility service or screen overlays, so banking apps that block " +
                "those keep working. It asks for calendar (Up next), approximate location (weather — or " +
                "type a city instead) and internet (weather, album art). Notification access is only " +
                "used if you turn on full music controls, and is off by default." +
                if (vm.hasNotificationAccess) " It is currently ON." else "",
            color = Subtle, fontSize = 13.sp, modifier = Modifier.padding(16.dp),
        )
    }
    Spacer(Modifier.height(24.dp))
}

@Composable
private fun CityRow(vm: LauncherViewModel) {
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf(vm.prefs.city) }
    var status by remember { mutableStateOf<String?>(null) }
    Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
        Text("City", color = Color.White, fontSize = 16.sp)
        Text("Leave empty to use your phone's location", color = Subtle, fontSize = 12.sp)
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = text, onValueChange = { text = it }, singleLine = true,
                placeholder = { Text("e.g. London") }, modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            TextButton(onClick = {
                scope.launch {
                    status = "Looking up…"
                    status = vm.setCity(text) ?: if (text.isBlank()) "Using your location" else "Saved: ${vm.prefs.city}"
                    if (text.isNotBlank()) text = vm.prefs.city
                }
            }) { Text("Save", color = Blue) }
        }
        status?.let { Text(it, color = Subtle, fontSize = 12.sp) }
    }
}

@Composable
private fun Group(title: String?, content: @Composable ColumnScope.() -> Unit) {
    if (title != null) {
        Text(
            title.uppercase(), color = Subtle, fontSize = 12.sp, letterSpacing = 0.6.sp,
            modifier = Modifier.padding(start = 16.dp, top = 18.dp, bottom = 6.dp),
        )
    } else Spacer(Modifier.height(8.dp))
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(SheetColor), content = content)
}

@Composable
private fun Divider() = HorizontalDivider(color = Color(0xFF38383A), thickness = 0.5.dp, modifier = Modifier.padding(start = 16.dp))

@Composable
private fun ActionRow(title: String, subtitle: String?, titleColor: Color?, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp)) {
        Text(title, color = titleColor ?: Color.White, fontSize = 16.sp)
        subtitle?.let { Text(it, color = Subtle, fontSize = 13.sp) }
    }
}

@Composable
private fun SliderRow(
    title: String,
    value: Int,
    range: IntRange,
    label: String,
    steps: Int = 0,
    onChange: (Int) -> Unit,
) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row {
            Text(title, color = Color.White, fontSize = 16.sp, modifier = Modifier.weight(1f))
            Text(label, color = Subtle, fontSize = 14.sp)
        }
        Slider(
            value = value.toFloat(),
            onValueChange = { onChange(it.roundToInt()) },
            valueRange = range.first.toFloat()..range.last.toFloat(),
            steps = steps,
        )
    }
}

@Composable
private fun SwitchRow(title: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, color = Color.White, fontSize = 16.sp, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun <T> ChoiceRow(title: String, options: List<Pair<String, T>>, current: T, onChange: (T) -> Unit) {
    val chips = @Composable {
        Row(
            Modifier.clip(RoundedCornerShape(9.dp)).background(Color(0xFF2C2C2E)).padding(2.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            options.forEach { (label, value) ->
                val selected = value == current
                Text(
                    label,
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    modifier = Modifier
                        .clip(RoundedCornerShape(7.dp))
                        .background(if (selected) Color(0xFF636366) else Color.Transparent)
                        .clickable { onChange(value) }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }
    }
    if (options.size > 3 || options.sumOf { it.first.length } > 18) {
        // Too many to sit beside the title: stack them underneath.
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
            Text(title, color = Color.White, fontSize = 16.sp)
            Spacer(Modifier.height(8.dp))
            chips()
        }
    } else {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title, color = Color.White, fontSize = 16.sp, modifier = Modifier.weight(1f))
            chips()
        }
    }
}
