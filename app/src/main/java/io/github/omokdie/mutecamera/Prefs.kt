package io.github.omokdie.mutecamera

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

/** 앱이 기억하는 것들. 기본값은 '그냥 찍으면 가장 좋은 화질'이 되도록 정했다. */
class Prefs(context: Context) {
    val store: SharedPreferences = context.getSharedPreferences("camera", Context.MODE_PRIVATE)

    // ── 촬영 ──
    /** 사용자가 고른 비율. 고른 적이 없으면 null → 카메라마다 화소가 가장 많은 비율 */
    var ratio: Ratio?
        get() = store.getString("ratio", null)?.let { name -> Ratio.entries.firstOrNull { it.name == name } }
        set(v) = store.edit { putString("ratio", v?.name) }
    var flash by choice("flash", Flash.OFF)
    var timer by number("timer", 0)
    var grid by flag("grid", false)
    var volumeShutter by flag("volumeShutter", true)
    /** 찍는 순간 짧은 진동 (소리는 아니지만 조용히 찍고 싶을 때를 위해 기본은 끔) */
    var haptic by flag("haptic", false)
    /** 앞 카메라로 찍은 사진을 화면에 보이던 대로(좌우 반전) 저장 */
    var mirrorSelfie by flag("mirrorSelfie", false)

    // ── 화질 ──
    /** 최고 화질(압축 100) ↔ 용량 절약(95) */
    var bestQuality by flag("bestQuality", true)
    var ultraHdr by flag("ultraHdr", true)
    /** '그래도 소리가 나면': 사진 찍기가 아니라 미리보기로 요청해서 찍는 방식 */
    var quietRequest by flag("quietRequest", false)

    // ── 저장 ──
    var ownAlbum by flag("ownAlbum", false)

    // ── 업데이트 (Updater.kt) ──
    var autoUpdate by flag("autoUpdate", true)
    var updateCheckedAt by long("updateCheckedAt", 0)
    var updateSeen by number("updateSeen", 0)
    var updateFound by text("updateFound", "")

    // ── 그 밖 ──
    var welcomed by flag("welcomed", false)
    var lastCrash by text("lastCrash", "")
    var lastShot by text("lastShot", "")

    /** 고른 사진 크기는 카메라 · 비율마다 따로 기억한다. 비어 있으면 기본(센서를 다 쓰는 크기) */
    fun size(camera: String, ratio: Ratio): PhotoSize? = PhotoSize.parse(store.getString("size/$camera/$ratio", null))
    fun setSize(camera: String, ratio: Ratio, size: PhotoSize?) = store.edit {
        if (size == null) remove("size/$camera/$ratio") else putString("size/$camera/$ratio", "$size")
    }

    /** 이 폰에서 울트라 HDR 촬영이 실패한 카메라는 다음부터 보통 JPEG 으로 */
    fun ultraHdrBroken(camera: String) = store.getBoolean("noUltraHdr/$camera", false)
    fun setUltraHdrBroken(camera: String) = store.edit { putBoolean("noUltraHdr/$camera", true) }
    fun forgetUltraHdrBroken() = store.edit { store.all.keys.filter { it.startsWith("noUltraHdr/") }.forEach(::remove) }

    private fun flag(key: String, default: Boolean) = Item(key, { getBoolean(it, default) }, { k, v -> putBoolean(k, v) })
    private fun number(key: String, default: Int) = Item(key, { getInt(it, default) }, { k, v -> putInt(k, v) })
    private fun long(key: String, default: Long) = Item(key, { getLong(it, default) }, { k, v -> putLong(k, v) })
    private fun text(key: String, default: String) = Item(key, { getString(it, default)!! }, { k, v -> putString(k, v) })
    private inline fun <reified E : Enum<E>> choice(key: String, default: E) = Item(
        key,
        { k -> enumValues<E>().firstOrNull { it.name == getString(k, null) } ?: default },
        { k, v -> putString(k, v.name) },
    )

    private inner class Item<T>(
        private val key: String,
        private val get: SharedPreferences.(String) -> T,
        private val put: SharedPreferences.Editor.(String, T) -> Unit,
    ) : ReadWriteProperty<Any?, T> {
        override fun getValue(thisRef: Any?, property: KProperty<*>): T = store.get(key)
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: T) = store.edit { put(key, value) }
    }
}

enum class Flash { OFF, AUTO, ON }
