package com.rommyapps.empiredroid

import android.content.Context
import android.util.Log
import com.droiddeck.launcher.input.InputAction
import com.droiddeck.launcher.input.InputButtonShape
import com.droiddeck.launcher.input.InputControl
import com.droiddeck.launcher.input.InputElementKind
import com.droiddeck.launcher.input.InputLayoutScreen
import com.droiddeck.launcher.input.InputLibraries
import com.droiddeck.launcher.input.InputLibrary
import com.droiddeck.launcher.input.InputPart
import com.droiddeck.launcher.input.InputProfile
import com.droiddeck.launcher.input.InputRole
import com.droiddeck.launcher.input.InputSurfaceElement
import com.droiddeck.launcher.input.InputSurfaceStyle
import com.droiddeck.launcher.input.SavedInputBindings
import com.droiddeck.launcher.input.SavedInputLayout
import org.json.JSONArray
import org.json.JSONObject

/** Touch layouts from the launcher's editor, stored as DroidDeck input profiles. */
object EmpireControls {
    const val FOOT = "empire.foot"
    const val CAR = "empire.car"
    const val LAYOUT_VERSION = 4

    private const val W = 17; private const val A = 30; private const val S = 31; private const val D = 32
    private const val LMB = 272; private const val RMB = 273

    private val ACTIONS: Map<String, InputAction> = mapOf(
        "fire" to InputAction.MouseButton(LMB), "aim" to InputAction.MouseButton(RMB),
        "cover" to InputAction.Keys(listOf(16)), "jump" to InputAction.Keys(listOf(57)),
        "act" to InputAction.Keys(listOf(18)), "melee" to InputAction.Keys(listOf(33)),
        "reload" to InputAction.Keys(listOf(19)), "run" to InputAction.Keys(listOf(42)),
        "map" to InputAction.Keys(listOf(15)), "pause" to InputAction.Keys(listOf(1)),
        "crouch" to InputAction.Keys(listOf(29)),
        "gas" to InputAction.Keys(listOf(W)), "brake" to InputAction.Keys(listOf(S)),
        "hand" to InputAction.Keys(listOf(57)), "horn" to InputAction.Keys(listOf(35)),
        "exit" to InputAction.Keys(listOf(18)), "limit" to InputAction.Keys(listOf(29)),
        "lights" to InputAction.Keys(listOf(38)), "radio" to InputAction.Keys(listOf(19)),
        "left" to InputAction.Keys(listOf(A)), "right" to InputAction.Keys(listOf(D)),
        "wnext" to InputAction.Scroll(1f), "wprev" to InputAction.Scroll(-1f),
    )
    private fun name(id: String) = if (Lang.english) EN_NAMES[id] ?: id else NAMES[id] ?: id

    private val EN_NAMES = mapOf(
        "fire" to "Fire", "aim" to "Aim", "cover" to "Cover", "jump" to "Jump", "act" to "Action",
        "melee" to "Melee", "reload" to "Reload", "run" to "Sprint", "map" to "Map",
        "pause" to "Pause", "crouch" to "Crouch", "gas" to "Gas", "brake" to "Brake", "hand" to "Handbrake",
        "horn" to "Horn", "exit" to "Exit car", "limit" to "Limiter", "lights" to "Lights", "radio" to "Radio",
        "left" to "Left", "right" to "Right", "wnext" to "Next weapon", "wprev" to "Previous weapon",
    )
    private val NAMES = mapOf(
        "fire" to "Огонь", "aim" to "Прицел", "cover" to "Укрытие", "jump" to "Прыжок", "act" to "Действие",
        "melee" to "Удар", "reload" to "Перезарядка", "run" to "Бег", "map" to "Карта",
        "pause" to "Пауза", "crouch" to "Присесть", "gas" to "Газ", "brake" to "Тормоз", "hand" to "Ручник",
        "horn" to "Гудок", "exit" to "Выйти", "limit" to "Лимит", "lights" to "Фары", "radio" to "Радио",
        "left" to "Влево", "right" to "Вправо", "wnext" to "След. оружие", "wprev" to "Пред. оружие",
    )

    internal const val DEF_FOOT = """[{"id":"fire","x":87,"y":71,"s":21},{"id":"aim","x":73.5,"y":84,"s":14},{"id":"cover","x":85,"y":40,"s":13},{"id":"jump","x":74.5,"y":56,"s":13},{"id":"act","x":63,"y":46,"s":12},{"id":"melee","x":62,"y":74,"s":12},{"id":"reload","x":95,"y":40,"s":11},{"id":"wnext","x":94,"y":17,"s":11},{"id":"wprev","x":84.5,"y":17,"s":10},{"id":"run","x":9,"y":40,"s":13},{"id":"map","x":7,"y":11,"s":9},{"id":"pause","x":13,"y":11,"s":9},{"id":"crouch","x":20,"y":40,"s":12}]"""
    internal const val DEF_CAR = """[{"id":"gas","x":87,"y":71,"s":21},{"id":"brake","x":73.5,"y":84,"s":15},{"id":"hand","x":74.5,"y":56,"s":13},{"id":"horn","x":85,"y":40,"s":12},{"id":"exit","x":63,"y":46,"s":12},{"id":"limit","x":95,"y":40,"s":10.5},{"id":"lights","x":92,"y":17,"s":10.5},{"id":"radio","x":62,"y":74,"s":11},{"id":"map","x":7,"y":11,"s":9},{"id":"pause","x":13,"y":11,"s":9},{"id":"left","x":9,"y":74,"s":20,"steer":1},{"id":"right","x":24,"y":74,"s":20,"steer":1}]"""

    /** Rebuilds both profiles from the saved editor layout and selects [active] for games. */
    /** Mouse counts per inch of swipe on the camera area, by the launcher's sensitivity setting. */
    val LOOK_SPEED = floatArrayOf(300f, 450f, 650f, 900f, 1200f)

    fun prepare(context: Context, layoutJson: String?, aspect: Float, look: Int = 2, active: String = FOOT) {
        val saved = runCatching { JSONObject(layoutJson ?: "{}") }.getOrDefault(JSONObject())
        val fresh = saved.optInt("v", 1) < LAYOUT_VERSION
        val steer = saved.optString("steer", "stick")
        val foot = withMissing((if (fresh) null else saved.optJSONArray("foot"))?.takeIf { it.length() > 0 }, DEF_FOOT)
        val car = withMissing((if (fresh) null else saved.optJSONArray("car"))?.takeIf { it.length() > 0 }, DEF_CAR)
        runCatching { copyIcons(context) }.onFailure { Log.w("EmpireControls", "icons", it) }
        runCatching { build(context, foot, car, steer, aspect, active, look) }.onFailure { Log.w("EmpireControls", "prepare", it) }
    }

    /** Buttons added in later versions keep their default place in a layout saved before them. */
    private fun withMissing(saved: JSONArray?, defaults: String): JSONArray {
        val def = JSONArray(defaults)
        if (saved == null) return def
        val have = (0 until saved.length()).mapNotNull { saved.optJSONObject(it)?.optString("id") }.toSet()
        for (i in 0 until def.length()) def.optJSONObject(i)?.takeIf { it.optString("id") !in have }?.let { saved.put(it) }
        return saved
    }

    internal fun build(context: Context, foot: JSONArray, car: JSONArray, steer: String, aspect: Float, active: String, look: Int = 2) {
        val speed = LOOK_SPEED[look.coerceIn(0, LOOK_SPEED.size - 1)]
        InputLibraries.update(context) { library ->
            var lib = install(library, FOOT, "Mafia II · Пешком", foot, true, aspect, speed)
            lib = install(lib, CAR, "Mafia II · За рулём", car, steer != "btn", aspect, speed)
            lib.selectProfile(false, active)
        }
    }

    private const val ICON_PREFIX = "empire_"

    /** DroidDeck draws a button's picture from its screen-key folder, so our glyphs are copied there. */
    private fun copyIcons(context: Context) {
        val dir = java.io.File(context.filesDir, "screenkeys").apply { mkdirs() }
        for (name in context.assets.list("empire/keys").orEmpty()) {
            val out = java.io.File(dir, ICON_PREFIX + name)
            context.assets.open("empire/keys/$name").use { input ->
                val bytes = input.readBytes()
                if (!out.isFile || out.length() != bytes.size.toLong()) out.writeBytes(bytes)
            }
        }
    }

    fun select(context: Context, id: String) {
        runCatching { InputLibraries.update(context) { it.selectProfile(false, id) } }
            .onFailure { Log.w("EmpireControls", "select", it) }
    }

    fun active(context: Context): String? = runCatching { InputLibraries.read(context).activeId(false) }.getOrNull()

    private fun install(library: InputLibrary, id: String, name: String, buttons: JSONArray, stick: Boolean, aspect: Float, lookSpeed: Float): InputLibrary {
        var lib = library
        if (lib.profiles.none { it.id == id }) lib = lib.duplicateProfile(InputProfile.GAME, name, id)
        val elements = ArrayList<InputSurfaceElement>()
        val actions = LinkedHashMap<String, InputAction>()
        val k = if (aspect > 0f) 1f / aspect else 9f / 20f
        // First in the list, so every button and the stick sit above it and keep their own touches.
        elements += InputSurfaceElement(InputControl.LEFT_PAD, .30f, 0f, .70f, 1f, id = "empire:look",
            kind = InputElementKind.TRACKPAD, name = if (Lang.english) "Camera" else "Камера", opacity = .01f, showLabel = false).bounded()
        actions["empire:look"] = InputAction.Pointer(lookSpeed)
        if (stick) {
            // A floating zone over the lower left: the stick appears under the thumb wherever it lands.
            elements += InputSurfaceElement(InputControl.LS, 0f, .47f, .38f, .53f,
                id = "empire:move", name = if (Lang.english) "Move" else "Движение", buttonShape = InputButtonShape.CIRCLE, showLabel = false,
                floating = true).bounded()
            actions["empire:move"] = InputAction.Directions(W, D, S, A)
        }
        for (i in 0 until buttons.length()) {
            val b = buttons.optJSONObject(i) ?: continue
            val bid = b.optString("id")
            if (b.optInt("steer", 0) == 1 && stick) continue
            val h = (b.optDouble("s", 10.0) * b.optDouble("sc", 100.0) / 10000.0).toFloat().coerceIn(.04f, .4f)
            val w = h * k
            val x = (b.optDouble("x", 50.0) / 100.0).toFloat() - w / 2
            val y = (b.optDouble("y", 50.0) / 100.0).toFloat() - h / 2
            val elementId = "empire:$bid"
            val action = ACTIONS[bid] ?: continue
            elements += InputSurfaceElement(InputControl.A, x, y, w, h, id = elementId, kind = InputElementKind.BUTTON,
                name = name(bid), buttonShape = InputButtonShape.CIRCLE, toggle = bid == "aim",
                image = ICON_PREFIX + "$bid.png", showLabel = false).bounded()
            actions[elementId] = action
        }
        val layout = SavedInputLayout("$id.layout", name, elements,
            style = InputSurfaceStyle(tint = 0xFFEFE9DF.toInt(), opacity = 80), screen = InputLayoutScreen.MAIN,
            aspect = if (aspect > 0f) aspect.coerceIn(.05f, 20f) else 0f)
        val keys = SavedInputBindings("$id.keys", name, false, layout.id, elements = actions)
        lib = lib.withLayout(layout).withPreset(keys)
        val profile = lib.profile(id)
        return lib.withProfile(profile.copy(name = name, parts = profile.parts + (InputRole.PRIMARY to InputPart(keys.id, layout.id))))
    }
}
