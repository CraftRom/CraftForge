package com.craftforge.app.ui.theme

import android.app.Activity
import android.view.View
import android.view.animation.PathInterpolator
import androidx.annotation.StyleRes
import com.craftforge.app.R
import java.time.Duration
import java.time.Instant

private const val EXIT_MS = 220L
private const val EXIT_SCALE = 1.2f

/** Довше за саму анімацію емблеми чекати нема чого, хоч би що назвала прошивка. */
private const val MAX_WAIT_MS = 500L

/** Заставка з тим самим фоном, що й застосунок. Система запам'ятовує її для наступних запусків. */
@StyleRes
internal fun Appearance.splashTheme(): Int = when {
    blackBackground -> R.style.Theme_CraftForge_BlackSplash
    wallpaperColors -> R.style.Theme_CraftForge_WallpaperSplash
    else -> R.style.Theme_CraftForge
}

/** Замість миттєвої заміни заставка розчиняється, відкриваючи вже готовий екран під нею. */
internal fun Activity.fadeOutSplash() = splashScreen.setOnExitAnimationListener { splash ->
    hideSplash(splash, splash.iconView, splashWait(splash.iconAnimationStart, splash.iconAnimationDuration, Instant.now()), splash::remove)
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
