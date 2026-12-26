package com.identixia.face.ui

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import com.identixia.face.kit.FaceEngine

/** How the home screen groups the features. */
internal enum class FeatureGroup(val title: String, val caption: String, val colors: List<Color>) {
    LIVENESS("Liveness", "Prove a real person is present", listOf(hex(0x0EA371), hex(0x00C2C7))),
    RECOGNITION("Recognition", "Match and identify people", listOf(hex(0x6A3DF0), hex(0x3D7BFF))),
    ANALYSIS("Face analysis", "Read every face in a photo", listOf(hex(0x0036F0), hex(0x00B8F0))),
}

internal val IdentixiaFeature.subtitle: String
    get() = when (this) {
        IdentixiaFeature.DETECT -> "Boxes, landmarks, and head pose"
        IdentixiaFeature.TRACKER -> "Live camera tracking with IDs"
        IdentixiaFeature.QUALITY -> "Grade photos for enrollment"
        IdentixiaFeature.ATTRIBUTES -> "Age, gender, glasses, and more"
        IdentixiaFeature.AGE -> "Check a minimum age"
        IdentixiaFeature.VERIFY -> "Is this the same person?"
        IdentixiaFeature.IDENTITY -> "Find a person in your gallery"
        IdentixiaFeature.LIVENESS -> "Spot photos, screens, and masks"
        IdentixiaFeature.ACTIVE -> "Guided selfie with head turns"
        IdentixiaFeature.DEVELOPER -> "Send any request"
        IdentixiaFeature.LICENSE -> "Status and activation"
        IdentixiaFeature.SETTINGS -> "Thresholds and fields"
    }

internal val IdentixiaFeature.group: FeatureGroup?
    get() = when (this) {
        IdentixiaFeature.DETECT, IdentixiaFeature.TRACKER, IdentixiaFeature.QUALITY, IdentixiaFeature.ATTRIBUTES, IdentixiaFeature.AGE -> FeatureGroup.ANALYSIS
        IdentixiaFeature.VERIFY, IdentixiaFeature.IDENTITY -> FeatureGroup.RECOGNITION
        IdentixiaFeature.LIVENESS, IdentixiaFeature.ACTIVE -> FeatureGroup.LIVENESS
        else -> null
    }

internal val IdentixiaFeature.isTool: Boolean get() = group == null

/** Where the phone layout is: a tool tab, or home with an optional feature page on top. */
internal class MobileRoute {
    var root by mutableStateOf<IdentixiaFeature?>(null)
    var page by mutableStateOf<IdentixiaFeature?>(null)

    fun show(feature: IdentixiaFeature) {
        if (feature.isTool) root = feature else { root = null; page = feature }
    }
}

/** The phone layout: a home screen of features, tools in the bottom bar, and each feature on its own page. */
@Composable
internal fun MobileShell(
    available: List<IdentixiaFeature>,
    route: MobileRoute,
    screen: @Composable (feature: IdentixiaFeature, visible: Boolean) -> Unit,
) {
    val features = available.filter { !it.isTool }
    val tools = available.filter { it.isTool }
    BackHandler(route.page != null) { route.page = null }
    BackHandler(route.page == null && route.root != null) { route.root = null }

    AnimatedContent(
        targetState = route.page,
        transitionSpec = {
            if (targetState != null) (slideInHorizontally(tween(280)) { it } + fadeIn()) togetherWith (slideOutHorizontally(tween(280)) { -it / 4 } + fadeOut())
            else (slideInHorizontally(tween(280)) { -it / 4 } + fadeIn()) togetherWith (slideOutHorizontally(tween(280)) { it } + fadeOut())
        },
        label = "page",
    ) { page ->
        if (page != null) {
            StatusBarIcons(dark = true)
            FeaturePage(page, onBack = { route.page = null }) { screen(page, true) }
        } else {
            Scaffold(
                containerColor = IdentixiaColors.canvas,
                contentWindowInsets = WindowInsets(0),
                bottomBar = { BottomBar(tools, route) },
            ) { padding ->
                Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
                    val root = route.root
                    if (root == null) {
                        StatusBarIcons(dark = false)
                        MobileHome(features) { route.show(it) }
                    } else {
                        StatusBarIcons(dark = true)
                        FeaturePage(root, onBack = null) { screen(root, true) }
                    }
                }
            }
        }
    }
}

@Composable
private fun BottomBar(tools: List<IdentixiaFeature>, route: MobileRoute) {
    NavigationBar(containerColor = IdentixiaColors.surface, tonalElevation = 0.dp, modifier = Modifier.shadow(16.dp)) {
        val colors = NavigationBarItemDefaults.colors(
            selectedIconColor = IdentixiaColors.brand, selectedTextColor = IdentixiaColors.brand,
            indicatorColor = IdentixiaColors.brand.copy(alpha = 0.1f),
            unselectedIconColor = IdentixiaColors.inkSoft, unselectedTextColor = IdentixiaColors.inkSoft,
        )
        NavigationBarItem(route.root == null, { route.root = null }, { Icon(Icons.Rounded.Home, null) },
            label = { Text("Home", fontWeight = FontWeight.SemiBold) }, colors = colors)
        tools.forEach { tool ->
            NavigationBarItem(route.root == tool, { route.root = tool }, { Icon(tool.icon, null) },
                label = { Text(tool.title, fontWeight = FontWeight.SemiBold) }, colors = colors)
        }
    }
}

/** Dark status bar icons over light pages, light ones over the home header. */
@Composable
private fun StatusBarIcons(dark: Boolean) {
    val view = LocalView.current
    if (view.isInEditMode) return
    SideEffect {
        val window = (view.context as? Activity)?.window ?: return@SideEffect
        WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = dark
    }
}

/** One feature, full screen, under a large title that collapses as the page scrolls. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FeaturePage(feature: IdentixiaFeature, onBack: (() -> Unit)?, content: @Composable () -> Unit) {
    val behavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(rememberTopAppBarState())
    Scaffold(
        modifier = Modifier.fillMaxSize().nestedScroll(behavior.nestedScrollConnection),
        containerColor = IdentixiaColors.canvas,
        topBar = {
            LargeTopAppBar(
                title = { Text(feature.title, fontWeight = FontWeight.Bold, color = IdentixiaColors.ink, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    if (onBack != null) IconButton(onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", tint = IdentixiaColors.ink) }
                },
                colors = TopAppBarDefaults.largeTopAppBarColors(containerColor = IdentixiaColors.canvas, scrolledContainerColor = IdentixiaColors.surface),
                scrollBehavior = behavior,
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding().verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp).padding(top = 4.dp, bottom = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(Modifier.widthIn(max = 720.dp)) { content() }
        }
    }
}

// Home

@Composable
private fun MobileHome(features: List<IdentixiaFeature>, open: (IdentixiaFeature) -> Unit) {
    val haptics = LocalHapticFeedback.current
    val go: (IdentixiaFeature) -> Unit = { haptics.performHapticFeedback(HapticFeedbackType.LongPress); open(it) }
    val order = when (FaceEngine.edition) {
        "recognition" -> listOf(FeatureGroup.RECOGNITION, FeatureGroup.ANALYSIS, FeatureGroup.LIVENESS)
        "liveness" -> listOf(FeatureGroup.LIVENESS, FeatureGroup.ANALYSIS, FeatureGroup.RECOGNITION)
        else -> listOf(FeatureGroup.LIVENESS, FeatureGroup.RECOGNITION, FeatureGroup.ANALYSIS)
    }
    val groups = order.filter { g -> features.any { it.group == g } }
    val preferred = if (FaceEngine.edition == "recognition") listOf(IdentixiaFeature.IDENTITY, IdentixiaFeature.VERIFY, IdentixiaFeature.DETECT)
        else listOf(IdentixiaFeature.ACTIVE, IdentixiaFeature.VERIFY, IdentixiaFeature.IDENTITY, IdentixiaFeature.LIVENESS, IdentixiaFeature.DETECT)
    val featured = preferred.firstOrNull { it in features } ?: features.firstOrNull()

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(28.dp)) {
        Hero(featured, go)
        groups.forEach { group -> Section(group, features.filter { it.group == group }, go) }
        Row(Modifier.fillMaxWidth().padding(bottom = 24.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Lock, null, tint = IdentixiaColors.pass, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(if (FaceEngine.isRemote) "Photos go only to the server set in Settings." else "Photos never leave this device.",
                fontSize = 13.sp, fontWeight = FontWeight.Medium, color = IdentixiaColors.inkSoft)
        }
    }
}

@Composable
private fun Hero(featured: IdentixiaFeature?, open: (IdentixiaFeature) -> Unit) {
    val title = FaceEngine.name.removePrefix("Identixia ").ifEmpty { FaceEngine.name }
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(bottomStart = 32.dp, bottomEnd = 32.dp)).background(IdentixiaBrushes.night)) {
        Box(Modifier.size(260.dp).align(Alignment.TopEnd).padding(start = 40.dp).blur(70.dp).background(IdentixiaColors.cyan.copy(alpha = 0.25f), CircleShape))
        Column(
            Modifier.statusBarsPadding().padding(horizontal = 20.dp).padding(top = 12.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IdentixiaLogo(Modifier.width(108.dp).height(24.dp), onDark = true)
                Spacer(Modifier.weight(1f))
                MobileLicensePill()
            }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(title, fontSize = 32.sp, fontWeight = FontWeight.Bold, color = Color.White, lineHeight = 38.sp)
                Text(if (FaceEngine.isRemote) "Faces found on this phone, checked by your server" else "Private face intelligence, on this phone",
                    fontSize = 15.sp, color = Color.White.copy(alpha = 0.72f))
            }
            featured?.let { feature ->
                val source = remember { MutableInteractionSource() }
                val pressed by source.collectIsPressedAsState()
                Row(
                    Modifier.fillMaxWidth().scale(if (pressed) 0.97f else 1f).clip(RoundedCornerShape(24.dp))
                        .background(Color.White.copy(alpha = 0.12f)).border(1.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(24.dp))
                        .clickable(source, null) { open(feature) }.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Box(Modifier.size(52.dp).background(Color.White, CircleShape), contentAlignment = Alignment.Center) {
                        Icon(feature.icon, null, tint = IdentixiaColors.brand, modifier = Modifier.size(26.dp))
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(if (feature == IdentixiaFeature.ACTIVE) "Start a liveness check" else feature.title,
                            fontSize = 17.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(feature.subtitle, fontSize = 13.sp, color = Color.White.copy(alpha = 0.75f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Box(Modifier.size(36.dp).background(IdentixiaColors.cyan, CircleShape), contentAlignment = Alignment.Center) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowForward, null, tint = IdentixiaColors.night, modifier = Modifier.size(20.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun Section(group: FeatureGroup, items: List<IdentixiaFeature>, open: (IdentixiaFeature) -> Unit) {
    Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(group.title, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = IdentixiaColors.ink)
            Text(group.caption, fontSize = 14.sp, color = IdentixiaColors.inkSoft)
        }
        items.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { Tile(it, group, open, Modifier.weight(1f)) }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun Tile(feature: IdentixiaFeature, group: FeatureGroup, open: (IdentixiaFeature) -> Unit, modifier: Modifier) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val shape = RoundedCornerShape(24.dp)
    Column(
        modifier.scale(if (pressed) 0.97f else 1f).heightIn(min = 150.dp)
            .shadow(12.dp, shape, ambientColor = IdentixiaColors.ink.copy(alpha = 0.05f), spotColor = IdentixiaColors.ink.copy(alpha = 0.08f))
            .clip(shape).background(IdentixiaColors.surface).clickable(source, null) { open(feature) }.padding(16.dp),
    ) {
        Box(Modifier.size(44.dp).background(Brush.linearGradient(group.colors), RoundedCornerShape(14.dp)), contentAlignment = Alignment.Center) {
            Icon(feature.icon, null, tint = Color.White, modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.weight(1f).heightIn(min = 14.dp))
        Text(feature.title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = IdentixiaColors.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(feature.subtitle, fontSize = 13.sp, color = IdentixiaColors.inkSoft, maxLines = 2, minLines = 2, lineHeight = 17.sp,
            modifier = Modifier.padding(top = 3.dp))
    }
}

@Composable
private fun MobileLicensePill() {
    val s by FaceEngine.license.collectAsState()
    val ok = FaceEngine.isLicensed
    val expiry = com.identixia.face.kit.text(s["expiry"])
    val label = when {
        s.isEmpty() -> "Checking license"
        ok -> expiry?.let { if (it == "PERPETUAL") "Perpetual" else "Until $it" } ?: "Licensed"
        com.identixia.face.kit.text(s["reason"]) == "expired" -> "License expired"
        else -> "Not activated"
    }
    val color = if (s.isEmpty()) IdentixiaColors.inkFaint else if (ok) IdentixiaColors.pass else IdentixiaColors.warn
    Row(
        Modifier.clip(CircleShape).background(Color.White.copy(alpha = 0.12f)).padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(7.dp).background(color, CircleShape))
        Text(label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 1)
    }
}
