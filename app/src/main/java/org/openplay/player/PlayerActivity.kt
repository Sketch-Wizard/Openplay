package org.openplay.player

import android.app.PictureInPictureParams
import android.content.ComponentName
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.provider.MediaStore
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.TextureView
import android.view.WindowManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.util.Rational
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.media3.common.*
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import java.util.Locale

/**
 * Background play OFF: the video plays in a plain in-app player, so no notification is ever shown.
 * Background play ON: playback runs in PlaybackService (media notification, keeps playing when you leave).
 */
class PlayerActivity : ComponentActivity() {
    private val ui = PlayerUiState()
    private var controller by mutableStateOf<Player?>(null)
    private var localPlayer: ExoPlayer? = null
    private var mediaController: MediaController? = null
    private var engineGen = 0
    private val resizeModes = intArrayOf(
        AspectRatioFrameLayout.RESIZE_MODE_FIT, AspectRatioFrameLayout.RESIZE_MODE_FILL,
        AspectRatioFrameLayout.RESIZE_MODE_ZOOM
    )
    private var items: List<PlItem> = emptyList()
    private var startIndex = 0
    private var source = "all"
    private var boost: Boost? = null
    private var audioRestoredFor: String? = null
    private var pendingExtSub = false
    private var playerView: PlayerView? = null
    private var extSubUri: Uri? = null
    private var extSubName = ""
    private var sleepRunnable: Runnable? = null
    private var sleepAtEnd = false
    private var abA = 0L
    private var abB = 0L
    private var bgBeforeAudioOnly = false
    private var resumeOnStart = false
    private val audioPrefs by lazy { getSharedPreferences("audio_choice", MODE_PRIVATE) }
    private var audioGroups: List<Tracks.Group> = emptyList()
    private var textGroups: List<Tracks.Group> = emptyList()
    private val handler = Handler(Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences("resume", MODE_PRIVATE) }
    private lateinit var sys: SystemControls
    private lateinit var actions: PlayerActions
    private val pickSubtitle = registerForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(::addSubtitle) }

    private val listener = object : Player.Listener {
        override fun onPlayerError(error: PlaybackException) {
            ui.error = getString(R.string.unsupported)
        }
        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_READY) ui.error = null
        }
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            ui.error = null
            ui.abState = 0; abRunnable?.let { handler.removeCallbacks(it) }
            extSubUri = null; ui.extSubActive = false; ui.subDelayMs = 0L
            if (sleepAtEnd && (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO || reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT)) {
                controller?.pause(); clearSleep()
            }
        }
        override fun onTracksChanged(tracks: Tracks) = refreshTracks(tracks)
        override fun onTrackSelectionParametersChanged(parameters: TrackSelectionParameters) {
            controller?.let { refreshTracks(it.currentTracks) }
        }
        override fun onVideoSizeChanged(videoSize: VideoSize) {
            if (ui.orientation == 0 && videoSize.width > videoSize.height) {
                applyOrientation(1, false)
            }
        }
    }

    private var abRunnable: Runnable? = null

    private val ticker = object : Runnable {
        override fun run() {
            controller?.let { c ->
                ui.playing = c.isPlaying
                ui.position = c.currentPosition
                ui.duration = c.duration.coerceAtLeast(0L)
                ui.index = c.currentMediaItemIndex
                items.getOrNull(ui.index)?.let { ui.title = titleOf(it) }
            }
            handler.postDelayed(this, 500)
        }
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(Locales.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val (list, idx) = intent.readPlaylist()
        if (list.isEmpty()) { finish(); return }
        items = list; startIndex = idx
        source = intent.getStringExtra("pl_src") ?: "all"
        enterImmersive()
        sys = SystemControls(this)
        ui.speed = Prefs.float(this, "speed", 1f)
        ui.orientation = Prefs.int(this, "orient", 0)
        ui.bgPlay = Prefs.bool(this, "bg", false)
        ui.decoder = Prefs.int(this, "decoder", 1)
        ui.swipeGain = floatArrayOf(0.6f, 1f, 1.5f)[Prefs.int(this, "swipe", 1).coerceIn(0, 2)]
        ui.resizeIndex = Prefs.int(this, "resize", 0).coerceIn(0, 2)
        ui.subSize = Prefs.int(this, "sub_size", 1).coerceIn(0, 3)
        ui.subColor = Prefs.int(this, "sub_color", 0).coerceIn(0, 3)
        if (ui.orientation != 0) applyOrientation(ui.orientation, false)

        actions = PlayerActions(
            onBack = { finish() },
            onTogglePlay = { controller?.let { if (it.isPlaying) it.pause() else it.play() } },
            onSeek = { controller?.seekTo(it) },
            onSeekBy = { d ->
                controller?.let { c ->
                    val dur = c.duration
                    val t = c.currentPosition + d
                    c.seekTo(if (dur > 0) t.coerceIn(0L, dur) else t.coerceAtLeast(0L))
                }
            },
            onGetPosition = { controller?.currentPosition ?: 0L },
            onSpeed = { controller?.setPlaybackSpeed(it); ui.speed = it },
            onBgToggle = {
                ui.bgPlay = !ui.bgPlay
                ui.hud = getString(if (ui.bgPlay) R.string.hud_bg_on else R.string.hud_bg_off)
                switchEngine(ui.bgPlay)
            },
            onRotate = {
                ui.orientation = (ui.orientation + 1) % 3
                applyOrientation(ui.orientation, false)
                val names = listOf(R.string.orient_auto, R.string.orient_landscape, R.string.orient_portrait).map { getString(it) }
                ui.hud = names[ui.orientation] + (if (ui.orientation != 0) " · " + getString(R.string.hud_locked) else "")
            },
            onRepeat = {
                ui.repeat = (ui.repeat + 1) % 3
                controller?.repeatMode = repeatModeOf(ui.repeat)
                ui.hud = getString(listOf(R.string.rep_off, R.string.rep_all, R.string.rep_one)[ui.repeat])
            },
            onShuffle = {
                ui.shuffle = !ui.shuffle
                controller?.shuffleModeEnabled = ui.shuffle
                ui.hud = getString(if (ui.shuffle) R.string.shuffle_on else R.string.shuffle_off)
            },
            onDecoder = { changeDecoder(it) },
            onAudio = { selectAudio(it) },
            onSub = { selectSub(it) },
            onLoadSub = { pickSubtitle.launch(arrayOf("*/*")) },
            onPlayItem = { controller?.let { c -> c.seekToDefaultPosition(it); c.play() } },
            onNext = { controller?.let { c -> c.seekToNextMediaItem(); c.play() } },
            onPrev = { controller?.let { c -> c.seekToPreviousMediaItem(); c.play() } },
            onResize = {
                if (ui.zoom != 1f) { ui.zoom = 1f; ui.panX = 0f; ui.panY = 0f; ui.hud = "100%" } else {
                ui.resizeIndex = (ui.resizeIndex + 1) % resizeModes.size
                ui.hud = getString(listOf(R.string.aspect_fit, R.string.aspect_fill, R.string.aspect_zoom)[ui.resizeIndex]) }
            },
            onBrightness = { ui.hud = sys.brightnessBy(it) },
            onVolumeSteps = { ui.hud = sys.volumeBy(it); boost?.set(Prefs.int(this, "boost", 100)) },
            onSaveDefaults = {
                Prefs.setFloat(this, "speed", ui.speed); Prefs.setInt(this, "orient", ui.orientation)
                Prefs.setBool(this, "bg", ui.bgPlay); Prefs.setInt(this, "resize", ui.resizeIndex)
                ui.hud = getString(R.string.hud_saved)
            },
            onHold = { on -> controller?.setPlaybackSpeed(if (on) 2f else ui.speed) },
            onSleep = { setSleep(it) },
            onAB = { toggleAB() },
            onMute = {
                ui.muted = !ui.muted
                controller?.volume = if (ui.muted) 0f else 1f
                ui.hud = getString(if (ui.muted) R.string.hud_muted else R.string.hud_unmuted)
            },
            onShot = { takeShot() },
            onInfo = { buildInfo() },
            onAudioOnly = { toggleAudioOnly() },
            onSubStyle = { size, color ->
                ui.subSize = size; ui.subColor = color
                Prefs.setInt(this, "sub_size", size); Prefs.setInt(this, "sub_color", color)
                applySubStyle()
            },
            onSubDelay = { shiftSub(it) },
            onOpenOther = { openOther() }
        )
        ui.playlist = items; ui.index = startIndex

        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Box(Modifier.fillMaxSize().background(Color.Black)) {
                    AndroidView(
                        factory = { ctx -> PlayerView(ctx).apply { useController = false }.also { playerView = it; applySubStyle() } },
                        update = {
                            it.player = controller
                            it.resizeMode = resizeModes[ui.resizeIndex]
                            it.scaleX = ui.zoom; it.scaleY = ui.zoom
                            it.translationX = ui.panX; it.translationY = ui.panY
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                    PlayerUi(ui, actions)
                }
            }
        }
        val resume = if (Prefs.bool(this, "resume", true)) prefs.getLong(items[startIndex].uri.toString(), 0L) else 0L
        startEngine(ui.bgPlay, startIndex, resume, true)
        handler.post(ticker)
    }

    // ---------- playback engine ----------

    private fun startEngine(bg: Boolean, index: Int, pos: Long, autoplay: Boolean) {
        val gen = ++engineGen
        audioRestoredFor = null
        if (bg) {
            val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
            val future = MediaController.Builder(this, token).buildAsync()
            future.addListener({
                if (gen != engineGen || isDestroyed) {
                    try { MediaController.releaseFuture(future) } catch (e: Exception) { /* ignore */ }
                    return@addListener
                }
                val c = future.get()
                mediaController = c
                prepare(c, index, pos, autoplay)
            }, ContextCompat.getMainExecutor(this))
        } else {
            val p = ExoPlayer.Builder(this)
                .setRenderersFactory(Decoders.factory(this))
                .setMediaSourceFactory(openPlaySources(this))
                .setAudioAttributes(
                    AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true
                )
                .setHandleAudioBecomingNoisy(true)
                .setSeekParameters(SeekParameters.CLOSEST_SYNC)   // snap to the nearest keyframe: seeks play instantly
                .build()
            localPlayer = p
            boost = Boost(p).also { it.set(Prefs.int(this, "boost", 100)) }
            prepare(p, index, pos, autoplay)
        }
    }

    private fun prepare(p: Player, index: Int, pos: Long, autoplay: Boolean) {
        p.addListener(listener)
        controller = p
        // default audio language from Settings (a track you chose for this exact video is applied once its tracks are known)
        val lang = Prefs.str(this, "audio_lang", "en")
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
            .apply { if (lang.isNotEmpty()) setPreferredAudioLanguage(lang) }.build()
        p.setMediaItems(items.map { MediaItem.fromUri(it.uri) }, index, pos)
        p.setPlaybackSpeed(ui.speed)
        p.repeatMode = repeatModeOf(ui.repeat)
        p.shuffleModeEnabled = ui.shuffle
        p.volume = if (ui.muted) 0f else 1f
        if (ui.audioOnly) {
            p.trackSelectionParameters = p.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true).build()
        }
        p.prepare()
        if (autoplay) p.play()
    }

    private fun releaseEngine() {
        engineGen++
        controller?.removeListener(listener)
        controller = null
        boost?.release(); boost = null
        mediaController?.release(); mediaController = null
        localPlayer?.release(); localPlayer = null
    }

    /** Hands the video over to the other engine (or rebuilds it after a decoder change) at the same position. */
    private fun switchEngine(bg: Boolean, decoderChanged: Boolean = false) {
        val c = controller ?: return
        val idx = c.currentMediaItemIndex
        val pos = c.currentPosition
        val playing = c.playWhenReady
        c.pause()
        if (decoderChanged) Prefs.setInt(this, "decoder", ui.decoder)   // the service rebuilds its player on this change
        if (mediaController != null && !bg) { mediaController?.stop(); mediaController?.clearMediaItems() }
        releaseEngine()
        startEngine(bg, idx, pos, playing)
    }

    private fun changeDecoder(mode: Int) {
        if (mode == ui.decoder) return
        ui.decoder = mode
        switchEngine(ui.bgPlay, decoderChanged = true)
    }

    // ---------- tracks / subtitles ----------

    private fun trackName(f: Format, i: Int): String =
        f.label ?: f.language?.let { l -> Locale(l).displayLanguage.ifBlank { l } } ?: "Track ${i + 1}"

    private fun refreshTracks(tracks: Tracks) {
        audioGroups = tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
        textGroups = tracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }
        ui.audioNames = audioGroups.mapIndexed { i, g -> trackName(g.getTrackFormat(0), i) }
        ui.audioSel = audioGroups.indexOfFirst { it.isSelected }
        ui.subNames = textGroups.mapIndexed { i, g -> trackName(g.getTrackFormat(0), i) }
        val off = controller?.trackSelectionParameters?.disabledTrackTypes?.contains(C.TRACK_TYPE_TEXT) == true
        ui.subSel = if (off) -1 else textGroups.indexOfFirst { it.isSelected }

        // a subtitle file loaded by hand is switched on automatically
        if (pendingExtSub) {
            val i = textGroups.indexOfFirst { it.getTrackFormat(0).id == "ext_sub" }
            if (i >= 0) { pendingExtSub = false; selectSub(i) }
        }
        // the audio track you picked for this exact video last time
        val key = currentKey()
        if (key != null && audioGroups.isNotEmpty() && audioRestoredFor != key) {
            audioRestoredFor = key
            audioPrefs.getString(key, null)?.let { restoreAudio(it) }
        }
    }

    private fun currentKey(): String? = controller?.let { items.getOrNull(it.currentMediaItemIndex)?.uri?.toString() }

    private fun restoreAudio(saved: String) {
        val p = saved.split("|")
        if (p.size < 3) return
        val lang = p[0]; val label = p[1]; val idx = p[2].toIntOrNull() ?: -1
        val formats = audioGroups.map { it.getTrackFormat(0) }
        var target = formats.indexOfFirst { (it.language ?: "") == lang && (it.label ?: "") == label }
        if (target < 0) target = formats.indexOfFirst { lang.isNotEmpty() && (it.language ?: "") == lang }
        if (target < 0 && idx in formats.indices) target = idx
        if (target >= 0 && target != ui.audioSel) selectAudio(target, save = false)
    }

    private fun selectAudio(i: Int, save: Boolean = true) {
        val c = controller ?: return
        val g = audioGroups.getOrNull(i) ?: return
        c.trackSelectionParameters = c.trackSelectionParameters.buildUpon()
            .setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, 0)).build()
        if (save) currentKey()?.let { key ->
            val f = g.getTrackFormat(0)
            audioPrefs.edit().putString(key, (f.language ?: "") + "|" + (f.label ?: "") + "|" + i).apply()
        }
    }

    private fun selectSub(i: Int) {
        val c = controller ?: return
        val b = c.trackSelectionParameters.buildUpon()
        if (i < 0) b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
        else {
            val g = textGroups.getOrNull(i) ?: return
            b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                .setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, 0))
        }
        c.trackSelectionParameters = b.build()
    }

    private fun addSubtitle(sub: Uri) {
        val name = contentResolver.query(sub, null, null, null, null)?.use {
            if (it.moveToFirst()) it.getString(it.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME)) else null
        } ?: ""
        val mime = when {
            name.endsWith(".vtt", true) -> MimeTypes.TEXT_VTT
            name.endsWith(".ass", true) || name.endsWith(".ssa", true) -> MimeTypes.TEXT_SSA
            else -> MimeTypes.APPLICATION_SUBRIP
        }
        extSubUri = sub; extSubName = name
        ui.subDelayMs = 0L
        ui.extSubActive = name.endsWith(".srt", true) || name.endsWith(".vtt", true)
        loadSub(sub, name, mime)
    }

    private fun loadSub(sub: Uri, name: String, mime: String) {
        val c = controller ?: return
        val i = c.currentMediaItemIndex
        val cur = c.currentMediaItem ?: return
        val cfg = MediaItem.SubtitleConfiguration.Builder(sub)
            .setId("ext_sub").setLabel(name.ifBlank { "Subtitle" })
            .setMimeType(mime).setSelectionFlags(C.SELECTION_FLAG_DEFAULT).build()
        val existing = cur.localConfiguration?.subtitleConfigurations?.filter { it.id != "ext_sub" } ?: emptyList()
        val pos = c.currentPosition
        pendingExtSub = true
        c.replaceMediaItem(i, cur.buildUpon().setSubtitleConfigurations(existing + cfg).build())
        c.seekTo(i, pos)
    }

    private fun shiftSub(delta: Long) {
        val src = extSubUri ?: return
        val total = ui.subDelayMs + delta
        val r = SubShift.shifted(this, src, total) ?: return
        ui.subDelayMs = total
        loadSub(r.first, extSubName, if (r.second) MimeTypes.TEXT_VTT else MimeTypes.APPLICATION_SUBRIP)
    }

    private fun applySubStyle() {
        val sv = playerView?.subtitleView ?: return
        val base = 0.0533f
        sv.setFractionalTextSize(base * floatArrayOf(0.75f, 1f, 1.4f, 1.9f)[ui.subSize.coerceIn(0, 3)])
        val colors = intArrayOf(android.graphics.Color.WHITE, android.graphics.Color.YELLOW, 0xFF7CFC00.toInt(), android.graphics.Color.CYAN)
        sv.setStyle(CaptionStyleCompat(colors[ui.subColor.coerceIn(0, 3)], android.graphics.Color.TRANSPARENT,
            android.graphics.Color.TRANSPARENT, CaptionStyleCompat.EDGE_TYPE_OUTLINE, android.graphics.Color.BLACK, null))
    }

    // ---------- extras: repeat, sleep timer, A-B, screenshot, info, audio only ----------

    private fun repeatModeOf(r: Int) = when (r) { 1 -> Player.REPEAT_MODE_ALL; 2 -> Player.REPEAT_MODE_ONE; else -> Player.REPEAT_MODE_OFF }

    private fun clearSleep() {
        sleepRunnable?.let { handler.removeCallbacks(it) }
        sleepRunnable = null; sleepAtEnd = false
        ui.sleepCode = 0; ui.sleepLabel = null
    }

    private fun setSleep(code: Int) {
        clearSleep()
        if (code == 0) { ui.hud = getString(R.string.sleep_off); return }
        ui.sleepCode = code
        val what = if (code < 0) getString(R.string.sleep_end) else getString(R.string.sleep_minutes, code)
        ui.sleepLabel = getString(R.string.sleep_set, what)
        ui.hud = ui.sleepLabel
        if (code < 0) { sleepAtEnd = true; return }
        val r = Runnable { controller?.pause(); clearSleep() }
        sleepRunnable = r
        handler.postDelayed(r, code * 60_000L)
    }

    private fun toggleAB() {
        val c = controller ?: return
        when (ui.abState) {
            0 -> { abA = c.currentPosition; ui.abState = 1; ui.hud = getString(R.string.ab_a_set) }
            1 -> {
                abB = c.currentPosition
                if (abB - abA < 500) { ui.abState = 0; ui.hud = getString(R.string.ab_off); return }
                ui.abState = 2; ui.hud = getString(R.string.ab_looping)
                val r = object : Runnable {
                    override fun run() {
                        controller?.let { p -> if (p.currentPosition >= abB) p.seekTo(abA) }
                        handler.postDelayed(this, 150)
                    }
                }
                abRunnable = r
                handler.post(r)
            }
            else -> {
                ui.abState = 0; abRunnable?.let { handler.removeCallbacks(it) }; abRunnable = null
                ui.hud = getString(R.string.ab_off)
            }
        }
    }

    private fun toggleAudioOnly() {
        ui.audioOnly = !ui.audioOnly
        controller?.let { c ->
            c.trackSelectionParameters = c.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, ui.audioOnly).build()
        }
        if (ui.audioOnly) {
            bgBeforeAudioOnly = ui.bgPlay
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            if (!ui.bgPlay) { ui.bgPlay = true; switchEngine(true) }   // the screen may turn off, so the service keeps playing
        } else {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            if (!bgBeforeAudioOnly && ui.bgPlay) { ui.bgPlay = false; switchEngine(false) }
        }
        ui.hud = getString(if (ui.audioOnly) R.string.hud_audio_only_on else R.string.hud_audio_only_off)
    }

    private fun takeShot() {
        val v = playerView?.videoSurfaceView
        try {
            when (v) {
                is SurfaceView -> {
                    if (v.width <= 0 || v.height <= 0) { shotFailed(); return }
                    val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
                    PixelCopy.request(v, bmp, { res -> if (res == PixelCopy.SUCCESS) saveShot(bmp) else shotFailed() }, handler)
                }
                is TextureView -> v.bitmap?.let { saveShot(it) } ?: shotFailed()
                else -> shotFailed()
            }
        } catch (e: Exception) { shotFailed() }
    }

    private fun shotFailed() { ui.hud = getString(R.string.shot_failed) }

    private fun saveShot(bmp: Bitmap) {
        Thread {
            val ok = try {
                val cv = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, "OpenPlay_" + System.currentTimeMillis() + ".png")
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    if (android.os.Build.VERSION.SDK_INT >= 29) put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/OpenPlay")
                }
                val u = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv)
                u != null && contentResolver.openOutputStream(u)?.use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) } == true
            } catch (e: Exception) { false }
            runOnUiThread { ui.hud = getString(if (ok) R.string.shot_saved else R.string.shot_failed) }
        }.start()
    }

    private fun buildInfo() {
        val c = controller ?: return
        val rows = ArrayList<Pair<String, String>>()
        val item = items.getOrNull(c.currentMediaItemIndex)
        item?.let {
            rows += getString(R.string.sort_name) to titleOf(it)
            val size = try {
                contentResolver.query(it.uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { q ->
                    if (q.moveToFirst()) q.getLong(0) else 0L
                } ?: 0L
            } catch (e: Exception) { 0L }
            if (size > 0) rows += getString(R.string.sort_size) to fmtSize(size)
        }
        if (c.duration > 0) rows += getString(R.string.sort_duration) to fmtTime(c.duration)
        val tracks = c.currentTracks.groups
        tracks.firstOrNull { it.type == C.TRACK_TYPE_VIDEO && it.isSelected }?.getTrackFormat(0)?.let { f ->
            if (f.width > 0) rows += getString(R.string.d_resolution) to "${f.width} × ${f.height}"
            rows += getString(R.string.info_video) to ((f.codecs ?: f.sampleMimeType ?: "").ifBlank { "?" })
            if (f.frameRate > 0) rows += getString(R.string.info_fps) to String.format(Locale.US, "%.2f fps", f.frameRate)
            if (f.bitrate > 0) rows += getString(R.string.info_bitrate) to (f.bitrate / 1000).toString() + " kbps"
        }
        tracks.firstOrNull { it.type == C.TRACK_TYPE_AUDIO && it.isSelected }?.getTrackFormat(0)?.let { f ->
            rows += getString(R.string.info_audio) to ((f.codecs ?: f.sampleMimeType ?: "").ifBlank { "?" } +
                (if (f.channelCount > 0) " · ${f.channelCount} ch" else "") + (if (f.sampleRate > 0) " · ${f.sampleRate} Hz" else ""))
        }
        if (rows.isEmpty()) rows += getString(R.string.info_none) to ""
        ui.info = rows
    }

    private fun openOther() {
        val uri = items.getOrNull(controller?.currentMediaItemIndex ?: ui.index)?.uri ?: return
        try {
            val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "video/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            val chooser = Intent.createChooser(view, getString(R.string.err_open_other))
                .putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(ComponentName(this, PlayerActivity::class.java)))
            startActivity(chooser)
        } catch (e: Exception) {
            Toast.makeText(this, getString(R.string.err_no_other), Toast.LENGTH_SHORT).show()
        }
    }

    // ---------- lifecycle ----------

    override fun onUserLeaveHint() {
        if (controller?.isPlaying == true) {
            enterPictureInPictureMode(PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9)).build())
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        ui.inPip = isInPictureInPictureMode
    }

    override fun onStop() {
        super.onStop()
        if (::sys.isInitialized) sys.saveVolume()
        val c = controller ?: return
        items.getOrNull(c.currentMediaItemIndex)?.let {
            prefs.edit().putLong(it.uri.toString(), c.currentPosition).apply()
            Recents.record(this, it.uri, titleOf(it), c.currentPosition, c.duration.coerceAtLeast(0L), source)
        }
        if (!isInPictureInPictureMode && !ui.bgPlay) { resumeOnStart = c.playWhenReady; c.pause() }
    }

    override fun onStart() {
        super.onStart()
        if (resumeOnStart) { resumeOnStart = false; controller?.play() }
    }

    override fun onDestroy() {
        handler.removeCallbacks(ticker)
        sleepRunnable?.let { handler.removeCallbacks(it) }
        abRunnable?.let { handler.removeCallbacks(it) }
        releaseEngine()   // background mode keeps playing in the service; otherwise the player is simply released
        super.onDestroy()
    }
}
