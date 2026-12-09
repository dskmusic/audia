package com.dskmusic.audia.settings

import android.content.Context
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf

/** Ajustes de la app (SharedPreferences) con estado de Compose para que la UI reaccione. */
class Prefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("audia", Context.MODE_PRIVATE)

    private val _lang = mutableIntStateOf(sp.getInt("lang", 0))             // 0 automático (idioma del sistema), 1 español, 2 inglés
    private val _theme = mutableIntStateOf(sp.getInt("theme", 0))            // 0 auto, 1 claro, 2 oscuro, 3 OLED
    private val _accent = mutableIntStateOf(sp.getInt("accent", 0xFFFF7A59.toInt()))
    private val _tutorial = mutableStateOf(sp.getBoolean("tutorialDone", false))
    private val _wifiOnly = mutableStateOf(sp.getBoolean("wifiOnly", true))
    private val _hintScroll = mutableStateOf(sp.getBoolean("hintScroll", true))
    private val _accel = mutableStateOf(sp.getBoolean("accel2", false))
    private val _vibrate = mutableStateOf(sp.getBoolean("vibrateDone", true))
    private val _translate = mutableStateOf(sp.getBoolean("translatePrompts", true))
    private val _countdown = mutableStateOf(sp.getBoolean("recordCountdown", true))
    private val _exportFormat = mutableIntStateOf(sp.getInt("exportFormat", 0))   // 0 WAV, 1 M4A (AAC)
    private val _exportQuality = mutableIntStateOf(sp.getInt("exportQuality", 192)) // kbps (solo M4A)
    private val _recents = mutableStateOf(sp.getString("recents", "")!!.split(',').mapNotNull { it.toLongOrNull()?.toInt() })
    // Modelo elegido por función (se recuerda entre sesiones): group → id.
    private val models = mutableStateMapOf<String, String>().apply {
        sp.all.forEach { (k, v) -> if (k.startsWith("model_") && v is String) put(k.removePrefix("model_"), v) }
    }

    var lang: Int get() = _lang.intValue; set(v) { _lang.intValue = v; sp.edit().putInt("lang", v).apply() }
    var theme: Int get() = _theme.intValue; set(v) { _theme.intValue = v; sp.edit().putInt("theme", v).apply() }
    var accent: Int get() = _accent.intValue; set(v) { _accent.intValue = v; sp.edit().putInt("accent", v).apply() }
    var tutorialDone: Boolean get() = _tutorial.value; set(v) { _tutorial.value = v; sp.edit().putBoolean("tutorialDone", v).apply() }
    /** Descargar modelos solo con Wi-Fi (en datos móviles se pregunta antes). */
    var wifiOnly: Boolean get() = _wifiOnly.value; set(v) { _wifiOnly.value = v; sp.edit().putBoolean("wifiOnly", v).apply() }
    /** Aceleración XNNPACK (experimental): en algunos móviles aborta el proceso al crear la sesión, por eso va desactivada. */
    var accel: Boolean get() = _accel.value; set(v) { _accel.value = v; sp.edit().putBoolean("accel2", v).apply() }
    var exportFormat: Int get() = _exportFormat.intValue; set(v) { _exportFormat.intValue = v; sp.edit().putInt("exportFormat", v).apply() }
    var exportQuality: Int get() = _exportQuality.intValue; set(v) { _exportQuality.intValue = v; sp.edit().putInt("exportQuality", v).apply() }
    /** Pequeño rebote al abrir pantallas con scroll, para indicar que hay más contenido. */
    var hintScroll: Boolean get() = _hintScroll.value; set(v) { _hintScroll.value = v; sp.edit().putBoolean("hintScroll", v).apply() }
    /** Vibrar al terminar un trabajo largo (también con el móvil en silencio: se usa el canal de alarmas). */
    var vibrateDone: Boolean get() = _vibrate.value; set(v) { _vibrate.value = v; sp.edit().putBoolean("vibrateDone", v).apply() }
    /** Cuenta atrás 3-2-1 con pitidos antes de empezar a grabar. */
    var translatePrompts: Boolean get() = _translate.value; set(v) { _translate.value = v; sp.edit().putBoolean("translatePrompts", v).apply() }
    var recordCountdown: Boolean get() = _countdown.value; set(v) { _countdown.value = v; sp.edit().putBoolean("recordCountdown", v).apply() }
    val recents: List<Int> get() = _recents.value

    fun addRecent(c: Int) {
        val l = (listOf(c) + _recents.value.filter { it != c }).take(12)
        _recents.value = l
        sp.edit().putString("recents", l.joinToString(",") { (it.toLong() and 0xFFFFFFFFL).toString() }).apply()
    }

    /** Id del modelo elegido para [group] ("" = el de por defecto). */
    fun model(group: String): String = models[group] ?: ""
    fun setModel(group: String, id: String) { models[group] = id; sp.edit().putString("model_$group", id).apply() }
}
