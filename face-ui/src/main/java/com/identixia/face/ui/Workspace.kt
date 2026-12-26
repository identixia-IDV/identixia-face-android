package com.identixia.face.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.ScrollState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountBox
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Face
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.identixia.face.kit.FaceEngine
import com.identixia.face.kit.text
import kotlin.math.roundToInt

/** A workspace tab. */
enum class IdentixiaFeature(val title: String, val icon: ImageVector) {
    DETECT("Face Detection", IdentixiaIcons.Scan),
    TRACKER("Tracker", IdentixiaIcons.Focus),
    QUALITY("Quality", Icons.Rounded.Star),
    ATTRIBUTES("Attributes & Age", Icons.Rounded.AccountBox),
    AGE("Age Verification", IdentixiaIcons.Seal),
    VERIFY("1:1 Verification", IdentixiaIcons.People),
    IDENTITY("1:N Identity", IdentixiaIcons.People),
    LIVENESS("Liveness", IdentixiaIcons.Shield),
    ACTIVE("Active Liveness", Icons.Rounded.Face),
    DEVELOPER("Developer", IdentixiaIcons.Code),
    LICENSE("License", IdentixiaIcons.Key),
    SETTINGS("Settings", Icons.Rounded.Settings);

    /** True when the product's operations support this tab. */
    val available: Boolean
        get() = with(FaceEngine) {
            when (this@IdentixiaFeature) {
                DETECT -> allows("detectFaces")
                TRACKER -> allows("startSession") && allows("submitFrame")
                QUALITY -> allows("assessFaceQuality")
                ATTRIBUTES -> allows("getFaceAttributes") || allows("estimateAge")
                AGE -> allows("estimateAge")
                VERIFY -> allows("verifyFace") || allows("compareFaces")
                IDENTITY -> if (isRemote) allows("enrollFace") && (allows("identifyFace") || allows("searchFaces")) else allows("extractFaceTemplate") && allows("compareFaces")
                LIVENESS -> allows("detectPresentationAttack") || allows("detectDeepfake") || allows("assessLiveness")
                ACTIVE -> allows("estimateHeadPose") && allows("detectPresentationAttack")
                DEVELOPER, SETTINGS -> true
                LICENSE -> has("getLicenseStatus")
            }
        }

    companion object {
        private val tools = listOf(DEVELOPER, LICENSE, SETTINGS)

        /** The tabs of each edition, in order. The full edition offers every tab. */
        val editions: Map<String, List<IdentixiaFeature>> = mapOf(
            "recognition" to listOf(IDENTITY, VERIFY, TRACKER, ATTRIBUTES, AGE, QUALITY, DETECT),
            "liveness" to listOf(ACTIVE, LIVENESS, QUALITY, DETECT),
        ).mapValues { it.value + tools }

        fun of(edition: String): List<IdentixiaFeature> = editions[edition] ?: entries
    }
}

/** The Identixia evaluation workspace: the edition's tabs that the product's operations allow. Call [FaceEngine.init] first. */
@Composable
fun IdentixiaWorkspace(features: List<IdentixiaFeature> = IdentixiaFeature.of(FaceEngine.edition)) {
    val license by FaceEngine.license.collectAsState()
    val available = remember(features, license) { features.filter { it.available } }
    var revision by remember { mutableIntStateOf(0) }
    val route = remember { MobileRoute() }

    var splash by remember { mutableStateOf(true) }
    var loadProgress by remember { mutableFloatStateOf(0.08f) }
    var loadMessage by remember { mutableStateOf("Starting Identixia…") }
    var loadError by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        runCatching {
            FaceEngine.prepare { value, text -> loadProgress = value; loadMessage = text }
            FaceEngine.call("getLicenseStatus")
        }.onFailure { loadError = it.message ?: "The models could not load" }
        if (loadError == null) splash = false
    }

    Box(Modifier.fillMaxSize().background(IdentixiaColors.canvas)) {
        MobileShell(available, route) { feature, visible ->
            Screen(feature, visible, revision, openSettings = { route.show(IdentixiaFeature.SETTINGS) }, onSettingsChange = { revision++ })
        }
        if (splash) IdentixiaSplash(loadProgress, loadMessage, loadError)
    }
}

@Composable
private fun IdentixiaSplash(progress: Float, message: String, error: String?) {
    Box(Modifier.fillMaxSize().background(IdentixiaBrushes.night), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(18.dp), modifier = Modifier.padding(32.dp).widthIn(max = 320.dp)) {
            Box(Modifier.size(78.dp).background(IdentixiaBrushes.mark, CircleShape), contentAlignment = Alignment.Center) {
                Icon(IdentixiaIcons.Focus, null, tint = Color.White, modifier = Modifier.size(34.dp))
            }
            IdentixiaLogo(Modifier.height(28.dp), onDark = true)
            Text("Private face intelligence", fontSize = 15.sp, color = Color.White.copy(alpha = 0.72f))
            Box(Modifier.fillMaxWidth().height(8.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.12f))) {
                Box(Modifier.fillMaxWidth(progress.coerceIn(0.04f, 1f)).height(8.dp).background(IdentixiaBrushes.mark, CircleShape))
            }
            Text(error ?: message, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = if (error == null) Color.White.copy(alpha = 0.8f) else IdentixiaColors.warn)
        }
    }
}

@Composable
private fun Screen(feature: IdentixiaFeature, visible: Boolean, revision: Int, openSettings: () -> Unit, onSettingsChange: () -> Unit) {
    when (feature) {
        IdentixiaFeature.DETECT -> DetectScreen()
        IdentixiaFeature.TRACKER -> TrackerScreen(visible, revision, openSettings)
        IdentixiaFeature.QUALITY -> QualityScreen(revision, openSettings)
        IdentixiaFeature.ATTRIBUTES -> AttributesScreen(revision, openSettings)
        IdentixiaFeature.AGE -> AgeVerificationScreen()
        IdentixiaFeature.VERIFY -> VerifyScreen()
        IdentixiaFeature.IDENTITY -> IdentityScreen(visible)
        IdentixiaFeature.LIVENESS -> LivenessScreen()
        IdentixiaFeature.ACTIVE -> ActiveLivenessScreen(visible)
        IdentixiaFeature.DEVELOPER -> DeveloperScreen()
        IdentixiaFeature.LICENSE -> LicenseScreen()
        IdentixiaFeature.SETTINGS -> SettingsScreen(onSettingsChange)
    }
}

/** An activity that shows the Identixia workspace for the product configured in the app's assets. */
open class IdentixiaActivity : ComponentActivity() {
    /** The tabs to offer; by default the edition's tabs, of which the product's operations decide which appear. */
    open val features: List<IdentixiaFeature> get() = IdentixiaFeature.of(FaceEngine.edition)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        FaceEngine.init(this)
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        setContent { IdentixiaTheme { IdentixiaWorkspace(features) } }
    }
}
