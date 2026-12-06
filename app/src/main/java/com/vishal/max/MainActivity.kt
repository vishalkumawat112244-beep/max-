package com.vishal.max

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlin.math.PI
import kotlin.math.sin

// ---------------------------------------------------------------
// System ki settings screens kholne ke liye (MaxActions bhi ise use karta hai)
// ---------------------------------------------------------------
fun openSystemScreen(context: Context, kind: String) {
    val pkg = Uri.parse("package:" + context.packageName)
    val intent = when (kind) {
        "overlay" -> Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, pkg)
        "write" -> Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, pkg)
        "accessibility" -> Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
        "notifications" -> Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
        "battery" -> Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        else -> Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg)
    }
    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    context.startActivity(intent)
}

// ---------------------------------------------------------------
// Activity
// ---------------------------------------------------------------
class MainActivity : ComponentActivity() {

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        if (hasMic()) {
            startMax()
        } else {
            MaxBus.status.value = "Mic ki permission chahiye"
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaxScreen({ toggleMax() })
        }
    }

    override fun onStart() {
        super.onStart()
        MaxBubble.hide(this)
    }

    override fun onStop() {
        super.onStop()
        if (MaxBus.listening.value) {
            MaxBubble.show(this)
        }
    }

    private fun hasMic(): Boolean {
        return ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    }

    private fun toggleMax() {
        if (MaxBus.listening.value) {
            stopService(Intent(this, MaxService::class.java))
            return
        }
        val wanted = ArrayList<String>()
        wanted.add(Manifest.permission.RECORD_AUDIO)
        wanted.add(Manifest.permission.READ_PHONE_STATE)
        wanted.add(Manifest.permission.READ_CALL_LOG)
        wanted.add(Manifest.permission.READ_CONTACTS)
        wanted.add(Manifest.permission.CALL_PHONE)
        wanted.add(Manifest.permission.ANSWER_PHONE_CALLS)
        if (Build.VERSION.SDK_INT >= 33) {
            wanted.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        val missing = wanted.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) {
            startMax()
        } else {
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    private fun startMax() {
        ContextCompat.startForegroundService(this, Intent(this, MaxService::class.java))
    }
}

// ---------------------------------------------------------------
// Glowing Cyan Wave Line (status text ke dono taraf)
// ---------------------------------------------------------------
@Composable
fun CyanWaveLine(
    modifier: Modifier = Modifier,
    phase: Float,
    amplitudeScale: Float,
    mirror: Boolean = false
) {
    Canvas(modifier = modifier.height(22.dp)) {
        val w = size.width
        val h = size.height
        val midY = h / 2f
        val amp = (h * 0.34f * amplitudeScale).coerceIn(2.5f, h * 0.45f)
        val path = Path()
        val steps = 48
        for (i in 0..steps) {
            val t = i.toFloat() / steps.toFloat()
            val x = if (mirror) w * (1f - t) else w * t
            val envelope = sin(t * PI.toFloat()).let { it * it }
            val wave = sin((t * 3.5f * 2f * PI.toFloat()) + phase)
            val y = midY + wave * amp * envelope
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(
            path = path,
            brush = Brush.horizontalGradient(
                colors = listOf(
                    Color(0xFF00E5FF).copy(alpha = 0.08f),
                    Color(0xFF3DA9FF),
                    Color(0xFF80F6FF)
                )
            ),
            style = Stroke(width = 3.2f, cap = StrokeCap.Round)
        )
    }
}

// ---------------------------------------------------------------
// Main screen: ladki ka avatar, glow ring, status, mic button
// ---------------------------------------------------------------
@Composable
fun MaxScreen(onMicClick: () -> Unit) {
    val listening by MaxBus.listening.collectAsState()
    val level by MaxBus.level.collectAsState()
    val status by MaxBus.status.collectAsState()
    var showSettings by remember { mutableStateOf(false) }

    val transition = rememberInfiniteTransition()
    val breathe by transition.animateFloat(
        0f, 1f, infiniteRepeatable(tween(2600), RepeatMode.Reverse)
    )
    val wavePhase by transition.animateFloat(
        0f, (2f * PI).toFloat(), infiniteRepeatable(tween(1400), RepeatMode.Restart)
    )

    val avatarScale = 1f + 0.015f * breathe + 0.04f * level
    val ringScale = 1f + 0.03f * breathe + 0.12f * level
    val waveAmp = if (listening) (0.55f + level * 1.4f) else (0.25f + 0.15f * breathe)

    Box(
        Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color(0xFF01070E),
                        Color(0xFF02111E),
                        Color(0xFF010811)
                    )
                )
            )
    ) {

        Box(
            Modifier
                .align(Alignment.TopStart)
                .padding(20.dp, 48.dp, 0.dp, 0.dp)
                .size(48.dp)
                .clip(CircleShape)
                .background(Color(0xFF0B1C2C).copy(alpha = 0.85f))
                .border(1.5.dp, Color(0xFF3DA9FF).copy(alpha = 0.85f), CircleShape)
                .clickable { showSettings = true },
            Alignment.Center
        ) {
            Text("👤", Modifier, Color.White, 20.sp)
        }

        Box(
            Modifier
                .align(Alignment.TopCenter)
                .padding(0.dp, 48.dp, 0.dp, 0.dp)
                .shadow(14.dp, RoundedCornerShape(28.dp), ambientColor = Color(0xFF00E5FF), spotColor = Color(0xFF3DA9FF))
                .clip(RoundedCornerShape(28.dp))
                .background(Color(0xFF051524))
                .border(2.dp, Brush.horizontalGradient(listOf(Color(0xFF1E88E5), Color(0xFF67F3FF), Color(0xFF1E88E5))), RoundedCornerShape(28.dp))
                .padding(horizontal = 32.dp, vertical = 8.dp),
            Alignment.Center
        ) {
            Text(
                "Max",
                Modifier,
                Color.White,
                26.sp,
                null,
                FontWeight.Bold
            )
        }

        Box(
            Modifier
                .align(Alignment.TopEnd)
                .padding(0.dp, 48.dp, 20.dp, 0.dp)
                .size(48.dp)
                .clip(CircleShape)
                .background(Color(0xFF0B1C2C).copy(alpha = 0.85f))
                .border(1.5.dp, Color(0xFF3DA9FF).copy(alpha = 0.85f), CircleShape)
                .clickable { showSettings = true },
            Alignment.Center
        ) {
            Text("⋮", Modifier, Color.White, 22.sp)
        }

        Box(Modifier.align(Alignment.Center), Alignment.Center) {
            Box(
                Modifier
                    .size(340.dp)
                    .graphicsLayer {
                        scaleX = ringScale
                        scaleY = ringScale
                    }
                    .shadow(18.dp, CircleShape, ambientColor = Color(0xFF00E5FF), spotColor = Color(0xFF3DA9FF))
                    .border(2.5.dp, Brush.sweepGradient(listOf(Color(0xFF00E5FF), Color(0xFF3DA9FF), Color(0xFF80F6FF), Color(0xFF1E88E5), Color(0xFF00E5FF))), CircleShape)
            )
            Image(
                painterResource(R.drawable.max_avatar),
                "Max",
                Modifier
                    .height(430.dp)
                    .graphicsLayer {
                        scaleX = avatarScale
                        scaleY = avatarScale
                        translationY = -8f * breathe
                        rotationZ = (level - 0.2f) * 3f
                    },
                Alignment.Center,
                ContentScale.Fit
            )
        }

    Row(
            Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .padding(horizontal = 16.dp, vertical = 166.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            CyanWaveLine(
                modifier = Modifier.weight(1f),
                phase = wavePhase,
                amplitudeScale = waveAmp,
                mirror = false
            )
            Spacer(Modifier.width(10.dp))
            Text(
                status,
                Modifier,
                Color.White,
                16.sp
            )
            Spacer(Modifier.width(10.dp))
            CyanWaveLine(
                modifier = Modifier.weight(1f),
                phase = wavePhase,
                amplitudeScale = waveAmp,
                mirror = true
            )
        }

        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .padding(0.dp, 0.dp, 0.dp, 56.dp)
                .size(88.dp)
                .clip(CircleShape)
                .background(if (listening) Color(0xFF1E88E5) else Color(0xFF182432))
                .border(2.dp, Color(0xFF3DA9FF), CircleShape)
                .clickable { onMicClick() },
            Alignment.Center
        ) {
            Canvas(Modifier.size(34.dp)) {
                val stroke = 3.2f
                val w = size.width
                val h = size.height
                drawRoundRect(
                    color = Color.White,
                    topLeft = Offset(w * 0.34f, h * 0.14f),
                    size = androidx.compose.ui.geometry.Size(w * 0.32f, h * 0.44f),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(w * 0.16f, w * 0.16f),
                    style = Stroke(width = stroke)
                )
                drawArc(
                    color = Color.White,
                    startAngle = 15f,
                    sweepAngle = 150f,
                    useCenter = false,
                    topLeft = Offset(w * 0.22f, h * 0.28f),
                    size = androidx.compose.ui.geometry.Size(w * 0.56f, h * 0.42f),
                    style = Stroke(width = stroke, cap = StrokeCap.Round)
                )
                drawLine(
                    color = Color.White,
                    start = Offset(w * 0.5f, h * 0.70f),
                    end = Offset(w * 0.5f, h * 0.86f),
                    strokeWidth = stroke,
                    cap = StrokeCap.Round
                )
                if (!listening) {
                    drawLine(
                        color = Color.White,
                        start = Offset(w * 0.22f, h * 0.20f),
                        end = Offset(w * 0.78f, h * 0.80f),
                        strokeWidth = stroke,
                        cap = StrokeCap.Round
                    )
                }
            }
        }

        if (showSettings) {
            SettingsPanel({ showSettings = false })
        }
    }
}

// ---------------------------------------------------------------
// Settings: naam, API keys, voice ID, memory aur permission buttons
// ---------------------------------------------------------------
@Composable
fun SettingField(value: String, label: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value,
        onChange,
        Modifier.fillMaxWidth(),
        true,
        false,
        TextStyle(Color.White),
        { Text(label) }
    )
}

@Composable
fun PermButton(label: String, onClick: () -> Unit) {
    Button(onClick, Modifier.fillMaxWidth()) {
        Text(label)
    }
}

@Composable
fun SettingsPanel(onClose: () -> Unit) {
    val context = LocalContext.current
    var name by remember { mutableStateOf(MaxPrefs.get(context, MaxPrefs.USER_NAME, "")) }
    var geminiKey by remember { mutableStateOf(MaxPrefs.get(context, MaxPrefs.GEMINI_KEY, "")) }
    var geminiModel by remember { mutableStateOf(MaxPrefs.get(context, MaxPrefs.GEMINI_MODEL, MaxPrefs.DEFAULT_GEMINI_MODEL)) }
    var cartesiaKey by remember { mutableStateOf(MaxPrefs.get(context, MaxPrefs.CARTESIA_KEY, "")) }
    var cartesiaVoice by remember { mutableStateOf(MaxPrefs.get(context, MaxPrefs.CARTESIA_VOICE, "")) }
    var cartesiaModel by remember { mutableStateOf(MaxPrefs.get(context, MaxPrefs.CARTESIA_MODEL, MaxPrefs.DEFAULT_CARTESIA_MODEL)) }
    var cartesiaVersion by remember { mutableStateOf(MaxPrefs.get(context, MaxPrefs.CARTESIA_VERSION, MaxPrefs.DEFAULT_CARTESIA_VERSION)) }
    var memory by remember { mutableStateOf(MaxPrefs.get(context, MaxPrefs.MEMORY, "")) }

    MaterialTheme(darkColorScheme()) {
        Column(
            Modifier
                .fillMaxSize()
                .background(Color(0xFF020B14))
                .verticalScroll(rememberScrollState())
                .padding(20.dp)
        ) {
            Spacer(Modifier.height(32.dp))
            Text("Max Settings", Modifier, Color.White, 22.sp, null, FontWeight.Bold)
            Spacer(Modifier.height(16.dp))

            SettingField(name, "Aapka naam", { name = it })
            Spacer(Modifier.height(10.dp))
            SettingField(geminiKey, "Gemini API key", { geminiKey = it })
            Spacer(Modifier.height(10.dp))
            SettingField(geminiModel, "Gemini model", { geminiModel = it })
            Spacer(Modifier.height(10.dp))
            SettingField(cartesiaKey, "Cartesia API key", { cartesiaKey = it })
            Spacer(Modifier.height(10.dp))
            SettingField(cartesiaVoice, "Cartesia voice ID", { cartesiaVoice = it })
            Spacer(Modifier.height(10.dp))
            SettingField(cartesiaModel, "Cartesia model", { cartesiaModel = it })
            Spacer(Modifier.height(10.dp))
            SettingField(cartesiaVersion, "Cartesia-Version", { cartesiaVersion = it })
            Spacer(Modifier.height(10.dp))
            SettingField(memory, "Memory notes (Max ko jo yaad rakhna hai)", { memory = it })
            Spacer(Modifier.height(16.dp))

            Button(
                {
                    MaxPrefs.put(context, MaxPrefs.USER_NAME, name.trim())
                    MaxPrefs.put(context, MaxPrefs.GEMINI_KEY, geminiKey.trim())
                    MaxPrefs.put(context, MaxPrefs.GEMINI_MODEL, geminiModel.trim())
                    MaxPrefs.put(context, MaxPrefs.CARTESIA_KEY, cartesiaKey.trim())
                    MaxPrefs.put(context, MaxPrefs.CARTESIA_VOICE, cartesiaVoice.trim())
                    MaxPrefs.put(context, MaxPrefs.CARTESIA_MODEL, cartesiaModel.trim())
                    MaxPrefs.put(context, MaxPrefs.CARTESIA_VERSION, cartesiaVersion.trim())
                    MaxPrefs.put(context, MaxPrefs.MEMORY, memory)
                    onClose()
                },
                Modifier.fillMaxWidth()
            ) {
                Text("Save")
            }

            Spacer(Modifier.height(24.dp))
            Text("Permissions (ek baar dena hai)", Modifier, Color.White, 16.sp, null, FontWeight.Bold)
            Spacer(Modifier.height(10.dp))
            PermButton("Bubble ke liye: Display over other apps", { openSystemScreen(context, "overlay") })
            Spacer(Modifier.height(8.dp))
            PermButton("Screen padhne aur control ke liye: Accessibility", { openSystemScreen(context, "accessibility") })
            Spacer(Modifier.height(8.dp))
            PermButton("Notifications padhne ke liye: Notification access", { openSystemScreen(context, "notifications") })
            Spacer(Modifier.height(8.dp))
            PermButton("Brightness ke liye: Write settings", { openSystemScreen(context, "write") })
            Spacer(Modifier.height(8.dp))
            PermButton("Peeche chalte rehne ke liye: Battery Unrestricted", { openSystemScreen(context, "battery") })
            Spacer(Modifier.height(8.dp))
            PermButton("App info (Allow restricted settings yahin se)", { openSystemScreen(context, "details") })
            Spacer(Modifier.height(24.dp))
            PermButton("Band karo", onClose)
            Spacer(Modifier.height(32.dp))
        }
    }
}
                       
