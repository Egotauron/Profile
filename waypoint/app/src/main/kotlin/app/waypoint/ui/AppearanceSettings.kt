package app.waypoint.ui

import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.TurnLeft
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.waypoint.data.AppSettings
import app.waypoint.data.BannerText
import app.waypoint.data.ButtonSize
import app.waypoint.data.DayMap
import app.waypoint.data.MarkerSize
import app.waypoint.data.NightMap
import app.waypoint.data.RouteWidth
import app.waypoint.data.Surfaces
import app.waypoint.data.ThemeMode

/** Settings, Colours and theme. */
@Composable
internal fun ColourSettings(s: AppSettings, update: ((AppSettings) -> AppSettings) -> Unit) {
    SettingsGroup("Theme") {
        ChoiceRow("Light or dark", ThemeMode.entries.map { it to it.label }, s.themeMode) { m -> update { it.copy(themeMode = m) } }
        ChoiceRow(
            "Backgrounds", Surfaces.entries.map { it to it.label }, s.surfaces,
            detail = when (s.surfaces) {
                Surfaces.GREY -> "Plain grey, no colour mixed in"
                Surfaces.TINTED -> "A touch of the accent colour"
                Surfaces.BLACK -> "True black in the dark theme; plain grey in the light one"
            },
        ) { b -> update { it.copy(surfaces = b) } }
    }
    SettingsGroup("Colours") {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            SwitchRow("Accent from your wallpaper", s.accentFromWallpaper) { v -> update { it.copy(accentFromWallpaper = v) } }
        }
        ColourSetting("Accent", if (s.accentFromWallpaper) null else s.accent, match = false, detail = "Buttons, highlights and the time left") { c ->
            update { it.copy(accentArgb = c, accentFromWallpaper = false) }
        }
        ColourSetting("Instruction banner", s.bannerArgb, match = true) { c -> update { it.copy(bannerArgb = c) } }
        ColourSetting("Route line", s.route, match = true) { c -> update { it.copy(routeArgb = c) } }
        ColourSetting("Your position", s.markerArgb, match = true) { c -> update { it.copy(markerArgb = c) } }
        ColourSetting("Stop numbers", s.stopArgb, match = true) { c -> update { it.copy(stopArgb = c) } }
    }
}

/** Settings, Map and buttons. */
@Composable
internal fun MapSettings(s: AppSettings, update: ((AppSettings) -> AppSettings) -> Unit) {
    SettingsGroup("Map") {
        ChoiceRow("In the light theme", DayMap.entries.map { it to it.label }, s.dayMap) { d -> update { it.copy(dayMap = d) } }
        ChoiceRow("In the dark theme", NightMap.entries.map { it to it.label }, s.nightMap) { n -> update { it.copy(nightMap = n) } }
        SwitchRow("Tilt the map while navigating", s.tiltedMap, "A 3D view of the road ahead") { v -> update { it.copy(tiltedMap = v) } }
    }
    SettingsGroup("Sizes") {
        ChoiceRow("Route line", RouteWidth.entries.map { it to it.label }, s.routeWidth) { w -> update { it.copy(routeWidth = w) } }
        ChoiceRow("Your position", MarkerSize.entries.map { it to it.label }, s.markerSize) { m -> update { it.copy(markerSize = m) } }
        ChoiceRow("Round buttons", ButtonSize.entries.map { it to it.label }, s.buttonSize) { b -> update { it.copy(buttonSize = b) } }
        ChoiceRow("Instruction text", BannerText.entries.map { it to it.label }, s.bannerText) { t -> update { it.copy(bannerText = t) } }
    }
    SettingsGroup("Show on the map") {
        SwitchRow("Home, Work and favourite buttons", s.showQuickButtons) { v -> update { it.copy(showQuickButtons = v) } }
        SwitchRow("Music button", s.showMusicButton) { v -> update { it.copy(showMusicButton = v) } }
        SwitchRow("Call button", s.showCallButton, "A call in progress always shows") { v -> update { it.copy(showCallButton = v) } }
    }
}

/** The banner, map and time left in the current choices; stays in sight while you change them. */
@Composable
internal fun AppearancePreview(s: AppSettings) {
    val look = LocalLook.current
    Surface(
        shape = RoundedCornerShape(20.dp), color = Color((if (NavColors.isDark()) s.nightMap else NightMap.DAY).background),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                Modifier.fillMaxWidth().background(look.banner, RoundedCornerShape(14.dp)).padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(Icons.Filled.TurnLeft, null, Modifier.size(32.dp), tint = look.onBanner)
                Text("200 yd", style = if (look.largeBannerText) MaterialTheme.typography.displaySmall else MaterialTheme.typography.headlineMedium, color = look.onBanner, fontWeight = FontWeight.Bold)
                Text("King's Road", style = if (look.largeBannerText) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.titleLarge, color = look.onBanner, maxLines = 1)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.weight(1f).height(44.dp)) {
                    Box(Modifier.align(Alignment.Center).fillMaxWidth().padding(horizontal = 12.dp).height((look.routeWidth * 1.4f).dp).background(look.route, RoundedCornerShape(6.dp)))
                    DrivePuck(true, Modifier.align(Alignment.CenterStart))
                    Box(Modifier.align(Alignment.CenterEnd)) { StopBadge(1, 28.dp) }
                }
                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surface, modifier = Modifier.size((look.buttonSize * 0.75f).dp)) {
                    Box(contentAlignment = Alignment.Center) { Icon(Icons.Filled.MusicNote, null, Modifier.size(20.dp)) }
                }
            }
            Row(
                Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface, RoundedCornerShape(16.dp)).padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("13 min", style = MaterialTheme.typography.headlineSmall.merge(Numbers), color = look.eta, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(10.dp))
                Text("3.2 mi · 10:42", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primary) {
                    Text("Start", Modifier.padding(horizontal = 16.dp, vertical = 6.dp), color = MaterialTheme.colorScheme.onPrimary, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}
