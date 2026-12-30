package com.superglobalpeq.app

import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import android.view.View
import com.yinyangeq.qudelixprobe.ScenicSurface
import com.yinyangeq.qudelixprobe.ThemePage
import kotlin.math.roundToInt

/**
 * The colors shared by the three YYEQ apps. [line] frames panels and [control] frames buttons. [main] fills the selected
 * section and the one main action. The left ear is red and the right ear blue. Mono draws the right ear in gray.
 */
internal data class PhoneAppearance(
    val background: Int, val panel: Int, val raised: Int, val active: Int,
    val line: Int, val control: Int, val grid: Int,
    val ink: Int, val muted: Int, val hint: Int,
    val main: Int, val mainInk: Int, val left: Int, val right: Int,
    val accent: Int, val warning: Int,
    val light: Boolean = false, val mono: Boolean = false, val art: Int = 0
) {
    /** A text field has no words on its edge, so the edge itself has to be easy to see. */
    val field get() = mix(control, muted, .5f)

    val style get() = when {
        mono -> if (light) R.style.PhoneMonoWhite else R.style.PhoneMono
        light -> R.style.PhoneLight
        else -> R.style.PhoneDark
    }

    /** These colors on the theme page. Its response lines are the two ears, as on this app's graph. */
    val look get() = ThemePage.Look(background, panel, line, control, grid, ink, muted, main, mainInk, accent,
        intArrayOf(left, right), light, art,
        art == R.drawable.theme_forest)

    /** The plain background, or the theme's artwork behind the top of the screen. */
    fun paint(screen: View) = if (art == 0) screen.setBackgroundColor(background)
        else screen.background = ScenicSurface(screen.context, look)

    companion object {
        const val RAIN = 0
        const val SYSTEM = ThemePage.SYSTEM
        const val DARK = ThemePage.DARK
        const val LIGHT = ThemePage.LIGHT

        fun name(index: Int): String = ThemePage.name(known(index))
        fun known(index: Int) = if (ThemePage.known(index)) index else SYSTEM

        /** A new install starts on System. A phone that was updated keeps Rain, the look it had before it chose a theme. */
        fun firstChoice(newInstall: Boolean) = if (newInstall) SYSTEM else RAIN

        fun saved(preferences: SharedPreferences, context: Context): Int {
            if (!preferences.contains(KEY)) {
                val app = context.packageManager.getPackageInfo(context.packageName, 0)
                preferences.edit().putInt(KEY, firstChoice(app.firstInstallTime == app.lastUpdateTime)).apply()
            }
            return known(preferences.getInt(KEY, SYSTEM))
        }

        fun save(preferences: SharedPreferences, index: Int) = preferences.edit().putInt(KEY, index).apply()

        fun of(index: Int, configuration: Configuration): PhoneAppearance {
            val night = configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK != Configuration.UI_MODE_NIGHT_NO
            return at(if (known(index) != SYSTEM) index else if (night) DARK else LIGHT)
        }

        fun at(index: Int): PhoneAppearance = when (index) {
            RAIN -> earlier(0x0e1628, 0x18243d, 0x46597e, 0xeff5fa, 0xb4c4dd, 0x6eaaff, 0xffb292, 0x263b61)
                .copy(art = R.drawable.theme_rain)
            1 -> earlier(0x000000, 0x0c0c0c, 0x474747, 0xfafafa, 0xbdbdbd, 0xa9d6ff, 0xffb59d, 0x192c3c)
            2 -> earlier(0xf8fafc, 0xffffff, 0xa2aaba, 0x172139, 0x4b586e, 0x254fa3, 0x973b32, 0xdfebff, light = true)
            3 -> earlier(0x151b15, 0x23342b, 0x687657, 0xf8f3df, 0xc2cfad, 0xefd189, 0xf6b298, 0x374b37)
                .copy(art = R.drawable.theme_forest)
            4 -> earlier(0x000000, 0x06140a, 0x1c5a2e, 0xe8ffec, 0x8fcf9e, 0x00e640, 0xff8a70, 0x0b3517)
            LIGHT -> PhoneAppearance(background = rgb(0xf3f5f8), panel = rgb(0xfafbfc), raised = rgb(0xffffff),
                active = rgb(0xffffff), line = rgb(0xd8dadf), control = rgb(0xbcc0c6), grid = rgb(0xd5dae2),
                ink = rgb(0x131722), muted = rgb(0x4a5262), hint = rgb(0x667085),
                main = rgb(0x3e4859), mainInk = rgb(0xffffff), left = rgb(0xa42f4c), right = rgb(0x145f9d),
                accent = rgb(0x145f9d), warning = rgb(0xb42318), light = true)
            8 -> mono(ground = 0x000000, ink = 0xffffff, active = 0x262626, line = 0x8c8c8c, grid = 0x4d4d4d,
                muted = 0xe0e0e0, hint = 0xbdbdbd, light = false)
            9 -> mono(ground = 0xffffff, ink = 0x000000, active = 0xd9d9d9, line = 0x6b6b6b, grid = 0xb3b3b3,
                muted = 0x262626, hint = 0x4a4a4a, light = true)
            else -> PhoneAppearance(background = rgb(0x090b10), panel = rgb(0x17181d), raised = rgb(0x141821),
                active = rgb(0x1f2125), line = rgb(0x24262a), control = rgb(0x3a3c40), grid = rgb(0x1f232c),
                ink = rgb(0xf1f3f7), muted = rgb(0xa8afbd), hint = rgb(0x8f97a6),
                main = rgb(0xd9dee8), mainInk = rgb(0x12161e), left = rgb(0xf56d78), right = rgb(0x8db4f0),
                accent = rgb(0x8db4f0), warning = rgb(0xff8a8a))
        }

        private const val KEY = "theme"

        private fun rgb(value: Int) = value or (0xff shl 24)

        private fun mix(from: Int, to: Int, part: Float): Int {
            fun channel(shift: Int): Int {
                val a = from shr shift and 0xff
                return (a + ((to shr shift and 0xff) - a) * part).roundToInt() shl shift
            }
            return rgb(channel(16) or channel(8) or channel(0))
        }

        /** The five earlier themes keep their own colors. Only the ear colors are shared. */
        private fun earlier(background: Int, panel: Int, line: Int, ink: Int, muted: Int, accent: Int, warning: Int,
                            active: Int, light: Boolean = false) =
            PhoneAppearance(rgb(background), rgb(panel), rgb(panel), rgb(active), rgb(line), mix(line, muted, .44f),
                rgb(line), rgb(ink), rgb(muted), rgb(muted), rgb(accent), rgb(background),
                rgb(if (light) 0xa42f4c else 0xf56d78), rgb(if (light) 0x145f9d else 0x8db4f0),
                rgb(accent), rgb(warning), light)

        private fun mono(ground: Int, ink: Int, active: Int, line: Int, grid: Int, muted: Int, hint: Int, light: Boolean) =
            PhoneAppearance(rgb(ground), rgb(ground), rgb(ground), rgb(active), rgb(line), rgb(ink), rgb(grid),
                rgb(ink), rgb(muted), rgb(hint), rgb(ink), rgb(ground), rgb(ink), rgb(line), rgb(ink), rgb(ink),
                light, mono = true)
    }
}
