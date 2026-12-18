package org.openplay.player

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private const val REPO = "https://github.com/Sketch-Wizard/Openplay"
private const val VERSION = "0.10.0"
private val audioLangs = listOf(
    "en" to "English", "es" to "Español", "ar" to "العربية", "hi" to "हिन्दी", "bn" to "বাংলা", "pt" to "Português",
    "ru" to "Русский", "ja" to "日本語", "fr" to "Français", "de" to "Deutsch", "id" to "Bahasa Indonesia",
    "zh" to "中文", "ko" to "한국어", "it" to "Italiano", "tr" to "Türkçe", "ur" to "اردو"
)
private val speedValues = listOf(0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)

@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    BackHandler(onBack = onBack)
    var dialog by remember { mutableStateOf<String?>(null) }
    var orient by remember { mutableIntStateOf(Prefs.int(ctx, "orient", 0)) }
    var speed by remember { mutableFloatStateOf(Prefs.float(ctx, "speed", 1f)) }
    var resize by remember { mutableIntStateOf(Prefs.int(ctx, "resize", 0)) }
    var decoder by remember { mutableIntStateOf(Prefs.int(ctx, "decoder", 1)) }
    var swipe by remember { mutableIntStateOf(Prefs.int(ctx, "swipe", 1)) }
    var audioLang by remember { mutableStateOf(Prefs.str(ctx, "audio_lang", "en")) }
    var bg by remember { mutableStateOf(Prefs.bool(ctx, "bg", false)) }
    var resume by remember { mutableStateOf(Prefs.bool(ctx, "resume", true)) }
    var lang by remember { mutableStateOf(Prefs.str(ctx, "lang", "")) }
    var af by remember { mutableStateOf(AllFiles.granted(ctx)) }
    var hiddenSet by remember { mutableStateOf(Hidden.get(ctx)) }
    var bio by remember { mutableStateOf(Prefs.bool(ctx, "bio", false)) }
    val bioOk = remember { Bio.available(ctx) }
    val activity = ctx as? ComponentActivity
    DisposableEffect(Unit) {
        val o = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) af = AllFiles.granted(ctx) }
        activity?.lifecycle?.addObserver(o)
        onDispose { activity?.lifecycle?.removeObserver(o) }
    }
    val themes = listOf(R.string.theme_system, R.string.theme_light, R.string.theme_dark).map { stringResource(it) }
    val orients = listOf(R.string.orient_auto, R.string.orient_landscape, R.string.orient_portrait).map { stringResource(it) }
    val resizes = listOf(R.string.aspect_fit, R.string.aspect_fill, R.string.aspect_zoom).map { stringResource(it) }
    val decoders = listOf(R.string.dec_hw, R.string.dec_hwplus, R.string.dec_sw).map { stringResource(it) }
    val sysDefault = stringResource(R.string.system_default)
    val audioFile = stringResource(R.string.audio_lang_file)
    val audioName = audioLangs.firstOrNull { it.first == audioLang }?.second ?: audioFile
    val sens = listOf(R.string.sens_low, R.string.sens_med, R.string.sens_high).map { stringResource(it) }
    val langName = Locales.all.firstOrNull { it.first == lang }?.second ?: sysDefault

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().statusBarsPadding().padding(start = 6.dp, end = 6.dp, top = 6.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) { Icon(Icons.Rounded.ArrowBack, null) }
            Text(stringResource(R.string.settings), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.ExtraBold)
        }
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Section(stringResource(R.string.appearance))
            Group {
                ValueRow(Icons.Rounded.Palette, stringResource(R.string.theme), themes[AppState.theme]) { dialog = "theme" }
                ValueRow(Icons.Rounded.Language, stringResource(R.string.language), langName) { dialog = "lang" }
            }
            Section(stringResource(R.string.playback_defaults))
            Group {
                ValueRow(Icons.Rounded.Memory, stringResource(R.string.decoder), decoders[decoder].substringBefore(" ")) { dialog = "decoder" }
                Text(
                    stringResource(if (Decoders.available(ctx)) R.string.dec_status_ok else R.string.dec_status_missing),
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                    modifier = Modifier.padding(start = 56.dp, bottom = 6.dp)
                )
                ValueRow(Icons.Rounded.ScreenRotation, stringResource(R.string.video_orientation), orients[orient]) { dialog = "orient" }
                ValueRow(Icons.Rounded.Speed, stringResource(R.string.playback_speed), "${speed}x") { dialog = "speed" }
                ValueRow(Icons.Rounded.TouchApp, stringResource(R.string.swipe_sens), sens[swipe]) { dialog = "swipe" }
                ValueRow(Icons.Rounded.Audiotrack, stringResource(R.string.audio_lang), audioName) { dialog = "audiolang" }
                ValueRow(Icons.Rounded.AspectRatio, stringResource(R.string.aspect_ratio), resizes[resize]) { dialog = "resize" }
                SwitchRow(Icons.Rounded.Headphones, stringResource(R.string.bg_play), stringResource(R.string.bg_play_sub), bg) {
                    bg = it; Prefs.setBool(ctx, "bg", it)
                }
                SwitchRow(Icons.Rounded.History, stringResource(R.string.resume), stringResource(R.string.resume_sub), resume) {
                    resume = it; Prefs.setBool(ctx, "resume", it)
                }
            }
            Text(
                stringResource(R.string.settings_tip), fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 6.dp)
            )
            Section(stringResource(R.string.nav_private))
            Group {
                if (bioOk) SwitchRow(Icons.Rounded.Fingerprint, stringResource(R.string.bio_unlock), stringResource(R.string.bio_sub), bio) {
                    bio = it; Prefs.setBool(ctx, "bio", it)
                }
                ValueRow(Icons.Rounded.VisibilityOff, stringResource(R.string.hidden_folders), hiddenSet.size.toString()) { dialog = "hidden" }
                if (AllFiles.supported()) {
                    ValueRow(Icons.Rounded.FolderOpen, stringResource(R.string.allfiles_title), stringResource(if (af) R.string.on else R.string.off)) {
                        ctx.startActivity(AllFiles.settingsIntent(ctx))
                    }
                }
                ValueRow(Icons.Rounded.DeleteSweep, stringResource(R.string.clear_history), "") {
                    Recents.clear(ctx); Toast.makeText(ctx, ctx.getString(R.string.history_cleared), Toast.LENGTH_SHORT).show()
                }
            }
            Section(stringResource(R.string.help))
            Group {
                ValueRow(Icons.Rounded.Feedback, stringResource(R.string.feedback), stringResource(R.string.feedback_sub)) {
                    try { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("$REPO/issues"))) }
                    catch (e: Exception) { Toast.makeText(ctx, ctx.getString(R.string.no_browser), Toast.LENGTH_SHORT).show() }
                }
                ValueRow(Icons.Rounded.Info, stringResource(R.string.about), "") { dialog = "about" }
            }
            Spacer(Modifier.navigationBarsPadding().height(24.dp))
        }
    }

    when (dialog) {
        "theme" -> ChoiceDialog(stringResource(R.string.theme), themes, AppState.theme, {
            AppState.theme = it; Prefs.setInt(ctx, "theme", it); dialog = null
        }, { dialog = null })
        "lang" -> ChoiceDialog(
            stringResource(R.string.language), listOf(sysDefault) + Locales.all.map { it.second },
            if (lang.isEmpty()) 0 else Locales.all.indexOfFirst { it.first == lang } + 1,
            { i ->
                val tag = if (i == 0) "" else Locales.all[i - 1].first
                dialog = null
                if (tag != lang) { lang = tag; Prefs.setStr(ctx, "lang", tag); (ctx as? Activity)?.recreate() }
            }, { dialog = null })
        "decoder" -> ChoiceDialog(stringResource(R.string.decoder), decoders, decoder, {
            decoder = it; Prefs.setInt(ctx, "decoder", it); dialog = null
        }, { dialog = null })
        "orient" -> ChoiceDialog(stringResource(R.string.video_orientation), orients, orient, {
            orient = it; Prefs.setInt(ctx, "orient", it); dialog = null
        }, { dialog = null })
        "speed" -> ChoiceDialog(stringResource(R.string.playback_speed), speedValues.map { "${it}x" }, speedValues.indexOf(speed), {
            speed = speedValues[it]; Prefs.setFloat(ctx, "speed", speed); dialog = null
        }, { dialog = null })
        "audiolang" -> ChoiceDialog(
            stringResource(R.string.audio_lang), listOf(audioFile) + audioLangs.map { it.second },
            if (audioLang.isEmpty()) 0 else audioLangs.indexOfFirst { it.first == audioLang } + 1,
            { i ->
                audioLang = if (i == 0) "" else audioLangs[i - 1].first
                Prefs.setStr(ctx, "audio_lang", audioLang); dialog = null
            }, { dialog = null })
        "swipe" -> ChoiceDialog(stringResource(R.string.swipe_sens), sens, swipe, {
            swipe = it; Prefs.setInt(ctx, "swipe", it); dialog = null
        }, { dialog = null })
        "resize" -> ChoiceDialog(stringResource(R.string.aspect_ratio), resizes, resize, {
            resize = it; Prefs.setInt(ctx, "resize", it); dialog = null
        }, { dialog = null })
        "hidden" -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text(stringResource(R.string.hidden_folders)) },
            text = {
                if (hiddenSet.isEmpty()) Text(stringResource(R.string.hidden_none))
                else Column(Modifier.verticalScroll(rememberScrollState())) {
                    hiddenSet.sorted().forEach { k ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(Hidden.name(k), fontWeight = FontWeight.Medium)
                                Text(k, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f))
                            }
                            TextButton(onClick = { hiddenSet = hiddenSet - k; Hidden.set(ctx, hiddenSet) }) { Text(stringResource(R.string.show_again)) }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { dialog = null }) { Text(stringResource(R.string.close)) } }
        )
        "about" -> AlertDialog(
            onDismissRequest = { dialog = null },
            text = {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Image(painterResource(R.drawable.logo), null, Modifier.size(72.dp))
                    Spacer(Modifier.height(10.dp))
                    Text("OpenPlay", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.ExtraBold)
                    Spacer(Modifier.height(4.dp))
                    Text(stringResource(R.string.dev_by), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(10.dp))
                    Text("v$VERSION", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f))
                }
            },
            confirmButton = { TextButton(onClick = { dialog = null }) { Text(stringResource(R.string.close)) } }
        )
        else -> {}
    }
}

@Composable
private fun Group(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.padding(horizontal = 12.dp).fillMaxWidth().clip(RoundedCornerShape(26.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer).padding(vertical = 4.dp),
        content = content
    )
}

@Composable
private fun Section(title: String) {
    Text(title, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, fontSize = 13.sp,
        modifier = Modifier.padding(start = 26.dp, top = 18.dp, bottom = 6.dp))
}

@Composable
private fun ValueRow(icon: ImageVector, title: String, value: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(16.dp))
        Text(title, Modifier.weight(1f), fontSize = 16.sp)
        Text(value, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
    }
}

@Composable
private fun SwitchRow(icon: ImageVector, title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(horizontal = 20.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 16.sp)
            Text(subtitle, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
