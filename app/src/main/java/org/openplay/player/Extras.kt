package org.openplay.player

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.CancellationSignal
import androidx.compose.runtime.compositionLocalOf

/** Remembered play positions (written by the player), used for the thin progress bars and the NEW badge. */
object Progress {
    fun load(c: Context): Map<String, Long> {
        val out = HashMap<String, Long>()
        for ((k, v) in c.getSharedPreferences("resume", Context.MODE_PRIVATE).all) if (v is Long) out[k] = v
        return out
    }
}

val LocalProgress = compositionLocalOf<Map<String, Long>> { emptyMap() }

/** Folders the user chose to hide from the library. Keys are Video.folderKey values. */
object Hidden {
    private fun sp(c: Context) = c.getSharedPreferences("hidden", Context.MODE_PRIVATE)
    fun get(c: Context): Set<String> = sp(c).getStringSet("h", emptySet())?.toSet() ?: emptySet()
    fun set(c: Context, v: Set<String>) = sp(c).edit().putStringSet("h", HashSet(v)).apply()
    fun name(key: String) = key.trimEnd('/').substringAfterLast('/').ifEmpty { key }
}

/** Fingerprint / face unlock for the Private tab (Android 10 and newer, uses the system prompt). */
object Bio {
    fun available(c: Context): Boolean {
        if (Build.VERSION.SDK_INT < 29) return false
        return try {
            c.getSystemService(android.hardware.biometrics.BiometricManager::class.java)
                ?.canAuthenticate() == android.hardware.biometrics.BiometricManager.BIOMETRIC_SUCCESS
        } catch (e: Exception) { false }
    }

    fun prompt(c: Context, title: String, negative: String, onOk: () -> Unit) {
        if (Build.VERSION.SDK_INT < 28) return
        try {
            val ex = c.mainExecutor
            val p = android.hardware.biometrics.BiometricPrompt.Builder(c)
                .setTitle(title)
                .setNegativeButton(negative, ex) { _, _ -> }
                .build()
            p.authenticate(CancellationSignal(), ex, object : android.hardware.biometrics.BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: android.hardware.biometrics.BiometricPrompt.AuthenticationResult?) { onOk() }
            })
        } catch (e: Exception) { /* the PIN keypad is still there */ }
    }
}

/** Shifts the times of an .srt / .vtt subtitle file and writes the result to the cache folder. */
object SubShift {
    private val time = Regex("(\\d{1,2}):(\\d{2}):(\\d{2})[,.](\\d{1,3})")

    private fun ms(m: MatchResult): Long {
        val frac = m.groupValues[4].padEnd(3, '0').take(3).toLong()
        return ((m.groupValues[1].toLong() * 60 + m.groupValues[2].toLong()) * 60 + m.groupValues[3].toLong()) * 1000 + frac
    }

    private fun fmt(v: Long, sep: Char): String {
        val t = v.coerceAtLeast(0)
        return "%02d:%02d:%02d%c%03d".format(t / 3600000, t / 60000 % 60, t / 1000 % 60, sep, t % 1000)
    }

    /** Returns the new file and whether it is WebVTT, or null when the file can't be read. */
    fun shifted(c: Context, src: Uri, deltaMs: Long): Pair<Uri, Boolean>? {
        return try {
            val text = c.contentResolver.openInputStream(src)?.use { String(it.readBytes(), Charsets.UTF_8) } ?: return null
            val vtt = text.trimStart('\uFEFF', ' ', '\n', '\r').startsWith("WEBVTT")
            val sep = if (vtt) '.' else ','
            val body = text.lines().joinToString("\n") { line ->
                if (line.contains("-->")) time.replace(line) { m -> fmt(ms(m) + deltaMs, sep) } else line
            }
            c.cacheDir.listFiles()?.filter { it.name.startsWith("subshift_") }?.forEach { it.delete() }
            val f = java.io.File(c.cacheDir, "subshift_" + System.nanoTime() + if (vtt) ".vtt" else ".srt")
            f.writeText(body)
            Uri.fromFile(f) to vtt
        } catch (e: Exception) { null }
    }
}
