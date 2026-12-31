package com.example.ui.theme

import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.font.FontFamily
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/**
 * Built-in font choices plus a user-supplied .ttf/.otf file.
 *
 * "Like Telegram" is the default: Telegram on Android keeps the platform
 * sans (Roboto), which is precisely the crisp neutral face the owner asked for.
 */
enum class AppFont(val id: String, val ruLabel: String, val enLabel: String) {
    TELEGRAM("telegram", "Как в Telegram", "Like Telegram"),
    ONEST("onest", "Onest", "Onest"),
    SERIF("serif", "С засечками", "Serif"),
    MONO("mono", "Моноширинный", "Monospace"),
    CUSTOM("custom", "Свой шрифт", "Custom font")
}

data class AppFontState(
    val font: AppFont = AppFont.TELEGRAM,
    val customPath: String? = null
)

/**
 * Process-wide font selection, persisted in plain SharedPreferences next to
 * the theme ("hexshard_profile"), so it survives logout and is not a secret.
 */
object FontManager {
    private const val PREFS_NAME = "hexshard_profile"
    private const val KEY_FONT = "app_font"
    private const val KEY_FONT_PATH = "app_font_path"
    private const val MAX_FONT_BYTES = 8L * 1024 * 1024
    private const val CUSTOM_FILE = "custom_font.ttf"

    private val _state = MutableStateFlow(AppFontState())
    val state: StateFlow<AppFontState> = _state.asStateFlow()

    private var appContext: Context? = null

    @Volatile
    private var cachedCustomPath: String? = null

    @Volatile
    private var cachedCustomFamily: FontFamily? = null

    fun init(context: Context) {
        val ctx = context.applicationContext
        appContext = ctx
        val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val stored = AppFont.entries.firstOrNull { it.id == prefs.getString(KEY_FONT, null) } ?: AppFont.TELEGRAM
        val customPath = prefs.getString(KEY_FONT_PATH, null)
        val customOk = customPath != null && File(customPath).let { it.isFile && it.length() in 1..MAX_FONT_BYTES }
        _state.value = AppFontState(
            font = if (stored == AppFont.CUSTOM && !customOk) AppFont.TELEGRAM else stored,
            customPath = if (customOk) customPath else null
        )
    }

    fun select(context: Context, font: AppFont) {
        if (font == AppFont.CUSTOM && _state.value.customPath == null) return
        if (_state.value.font == font) return
        _state.value = _state.value.copy(font = font)
        persist(context)
    }

    /**
     * Copies the picked document into app storage, validates it as a typeface
     * and selects it. Returns a failure (without changing state) for non-font files.
     */
    fun setCustom(context: Context, uri: Uri): Result<Unit> = runCatching {
        val ctx = context.applicationContext
        val dir = File(ctx.filesDir, "fonts").apply { mkdirs() }
        val target = File(dir, CUSTOM_FILE)
        val tmp = File(dir, "custom_font.tmp")
        val input = ctx.contentResolver.openInputStream(uri) ?: error("Cannot open font file")
        input.use { src ->
            tmp.outputStream().use { dst ->
                val buf = ByteArray(16 * 1024)
                var total = 0L
                while (true) {
                    val n = src.read(buf)
                    if (n <= 0) break
                    total += n
                    if (total > MAX_FONT_BYTES) error("Font file is too large")
                    dst.write(buf, 0, n)
                }
            }
        }
        if (tmp.length() <= 0L) {
            tmp.delete()
            error("Empty font file")
        }
        // Typeface.createFromFile throws for a file that is not a valid font.
        Typeface.createFromFile(tmp)
        if (target.exists()) target.delete()
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
        cachedCustomPath = null
        cachedCustomFamily = null
        _state.value = AppFontState(font = AppFont.CUSTOM, customPath = target.absolutePath)
        persist(ctx)
        Unit
    }

    fun clearCustom(context: Context) {
        val ctx = context.applicationContext
        _state.value.customPath?.let { runCatching { File(it).delete() } }
        cachedCustomPath = null
        cachedCustomFamily = null
        _state.value = AppFontState(font = AppFont.TELEGRAM, customPath = null)
        persist(ctx)
    }

    private fun persist(context: Context) {
        val s = _state.value
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_FONT, s.font.id)
            .putString(KEY_FONT_PATH, s.customPath)
            .apply()
    }

    /** Font family for a choice; CUSTOM falls back to the system face until a file is loaded. */
    fun familyFor(font: AppFont, customPath: String? = _state.value.customPath): FontFamily = when (font) {
        AppFont.TELEGRAM -> FontFamily.SansSerif
        AppFont.ONEST -> OnestFamily
        AppFont.SERIF -> FontFamily.Serif
        AppFont.MONO -> FontFamily.Monospace
        AppFont.CUSTOM -> customFamily(customPath)
    }

    private fun customFamily(path: String?): FontFamily {
        val p = path ?: return FontFamily.SansSerif
        val cached = cachedCustomFamily
        if (cached != null && cachedCustomPath == p) return cached
        val family = runCatching {
            val file = File(p)
            if (!file.isFile) FontFamily.SansSerif else FontFamily(Typeface.createFromFile(file))
        }.getOrDefault(FontFamily.SansSerif)
        cachedCustomPath = p
        cachedCustomFamily = family
        return family
    }
}

/** The active font family, provided by MyApplicationTheme. */
val LocalHexFontFamily = staticCompositionLocalOf<FontFamily> { FontFamily.SansSerif }

/** Token every screen reads instead of a hardcoded family. */
val HexFontFamily: FontFamily
    @Composable get() = LocalHexFontFamily.current
