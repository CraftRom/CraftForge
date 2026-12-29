package com.craftforge.app.ui.theme

import android.app.Activity
import android.content.Context
import android.view.ContextThemeWrapper
import android.view.View
import android.view.animation.PathInterpolator
import androidx.annotation.StyleRes
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import com.craftforge.app.R
import com.craftforge.app.ui.intro.IntroState
import java.time.Duration
import java.time.Instant

private const val EXIT_MS = 220L
private const val EXIT_SCALE = 1.2f

private const val MAX_VISIBLE_DP = 220

/** Довше за саму анімацію емблеми чекати нема чого, хоч би що назвала прошивка. */
private const val MAX_WAIT_MS = 500L

/** Заставка з тим самим фоном, що й застосунок. Система запам'ятовує її для наступних запусків. */
@StyleRes
internal fun Appearance.splashTheme(): Int = when {
    blackBackground -> R.style.Theme_CraftForge_BlackSplash
    wallpaperColors -> R.style.Theme_CraftForge_WallpaperSplash
    else -> R.style.Theme_CraftForge
}

/** Тон шпалер у заставці трохи інший, ніж фон Material You: ресурсу з точно таким самим немає на всіх версіях Android. */
internal fun Appearance.splashBackground(context: Context): Color {
    val attributes = ContextThemeWrapper(context, splashTheme()).obtainStyledAttributes(intArrayOf(android.R.attr.windowSplashScreenBackground))
    return Color(attributes.getColor(0, 0)).also { attributes.recycle() }
}

/** Замість миттєвої заміни заставка розчиняється, відкриваючи вже готовий екран під нею. */
internal fun Activity.fadeOutSplash() = splashScreen.setOnExitAnimationListener { splash ->
    hideSplash(splash, splash.iconView, splashWait(splash.iconAnimationStart, splash.iconAnimationDuration, Instant.now()), splash::remove)
}

/** Логотип заставки оживає вже в застосунку, на тому самому місці й того самого розміру. */
internal fun Activity.handOverSplash(intro: IntroState) = splashScreen.setOnExitAnimationListener { splash ->
    splash.postDelayed({
        intro.place(splash.iconView?.let(::logoBounds))
        // За два кадри застосунок уже намалює логотип під заставкою, тож її зникнення непомітне.
        splash.postOnAnimation { splash.postOnAnimation { splash.remove(); intro.start() } }
    }, splashWait(splash.iconAnimationStart, splash.iconAnimationDuration, Instant.now()))
}

private fun logoBounds(icon: View): Rect? {
    val at = IntArray(2).also(icon::getLocationInWindow)
    return logoBounds(at[0], at[1], icon.width, icon.height, icon.resources.displayMetrics.density)
}

/**
 * Android показує лише середину значка, дві третини його сторони, і саме такий розмір має елемент заставки.
 * Більший елемент означає, що прошивка вмістила в нього весь значок.
 */
internal fun logoBounds(left: Int, top: Int, width: Int, height: Int, density: Float): Rect? {
    if (width <= 0 || height <= 0) return null
    val side = if (width > MAX_VISIBLE_DP * density) width.toFloat() else width * 1.5f
    return Rect(Offset(left + width / 2f, top + height / 2f), side / 2)
}

/** Скільки лишилося до кінця анімації емблеми. На повільному телефоні вона зазвичай уже завершилася. */
internal fun splashWait(start: Instant?, duration: Duration?, now: Instant): Long =
    if (start == null || duration == null) 0 else Duration.between(now, start + duration).toMillis().coerceIn(0, MAX_WAIT_MS)

/** Емблему ховаємо окремо: анімовану система малює на власній поверхні, і прозорість заставки її не стосується. */
internal fun hideSplash(splash: View, icon: View?, waitMs: Long, onEnd: () -> Unit) {
    val easing = PathInterpolator(0.3f, 0f, 0.8f, 0.15f)
    icon?.animate()?.alpha(0f)?.scaleX(EXIT_SCALE)?.scaleY(EXIT_SCALE)?.setInterpolator(easing)?.setStartDelay(waitMs)?.setDuration(EXIT_MS)?.start()
    splash.animate().alpha(0f).setInterpolator(easing).setStartDelay(waitMs).setDuration(EXIT_MS).withEndAction(onEnd).start()
}
