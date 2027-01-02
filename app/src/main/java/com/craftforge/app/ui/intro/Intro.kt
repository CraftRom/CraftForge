package com.craftforge.app.ui.intro

import android.content.Context
import android.content.Intent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.craftforge.app.R
import com.craftforge.app.ui.Preloader
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

internal const val INTRO_TAG = "intro"
private const val FADE_MS = 260
private const val TINT_MS = 400f
private const val EXIT_SCALE = 1.06f

/** Прошивка може й не показати власної заставки, тож без її сигналу починаємо самі. */
private const val SPLASH_WAIT_MS = 1_000L

/** Далі чекати не варто: решту дочитаємо вже за відкритим екраном. Стільки ж може висіти запит root-менеджера. */
internal const val LOOP_MAX_MS = 6_000

/** Розмір логотипа в заставці Android, коли прошивка не сказала свого. */
private val LOGO_SIZE = 288.dp

/** Живе разом з активністю й приймає логотип від системної заставки. */
internal class IntroState {
    /** Де система намалювала логотип, у пікселях вікна. Звідти він і оживає, без стрибка. */
    var logo by mutableStateOf<Rect?>(null)
        private set
    var isOver by mutableStateOf(false)
        private set
    private val started = CompletableDeferred<Unit>()

    /** Робота, заради якої сцена затримується. */
    private var work: Job? = null
    val isWorking: Boolean get() = work?.isActive == true
    fun waitFor(job: Job) { work = job }

    fun place(logo: Rect?) { this.logo = logo }
    fun start() { started.complete(Unit) }
    fun finish() { isOver = true }
    suspend fun awaitStart() { withTimeoutOrNull(SPLASH_WAIT_MS) { started.await() } }

    suspend fun awaitEnd() { snapshotFlow { isOver }.first { it } }
}

/**
 * Сцена впізнавана лише тоді, коли вона щоразу та сама, тож грає повністю при кожному запуску програми.
 * ViewModel переживає поворот екрана, а він запуском не є.
 */
internal class Launch : ViewModel() {
    private var isHandled = false

    /** Запит дозволу чекає кінця сцени, а поворот екрана за цей час не має його скасувати. */
    var isPermissionDue = false

    private var reading: Job? = null
    private var isKernelRead = false

    /** Читає сторінки наперед. Поворот екрана роботи не перериває й не повторює. */
    fun preload(context: Context, withRoot: Boolean): Job {
        val app = context.applicationContext
        val earlier = reading
        if (earlier != null && (isKernelRead || !withRoot)) return earlier
        isKernelRead = withRoot
        return viewModelScope.launch {
            if (earlier == null) Preloader.run(app, withRoot) else Preloader.kernel(app)
        }.also { reading = it }
    }

    /** @return сцена, а коли досить самої заставки, у якій сідає шолом, — null. */
    fun intro(intent: Intent): IntroState? = if (isHandled) null else {
        isHandled = true
        if (intent.isAppLaunch()) IntroState() else null
    }
}

/** Значок програми чи «Недавні». Сповіщення та віджети ведуть по дані, і затримувати їх не варто. */
internal fun Intent.isAppLaunch(): Boolean =
    hasCategory(Intent.CATEGORY_LAUNCHER) || flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0

/**
 * Продовження системної заставки: та анімує лише значок, і не довше за секунду. Екран програми тим часом
 * готується під нею, а дотик пропускає решту сцени. Час читає тільки малювання, тож перекомпонування немає.
 *
 * Поки триває [IntroState.isWorking], логотип озирається далі, а назва з'являється щойно він знову завмре.
 *
 * @param splashColor фон заставки; від нього сцена плавно переходить до фону програми.
 */
@Composable
internal fun IntroOverlay(state: IntroState, splashColor: Color = MaterialTheme.colorScheme.background) {
    if (state.isOver) return
    val time = remember { Animatable(0f) }
    var clip by remember { mutableStateOf(LogoClip.Scene) }
    val exit = remember { Animatable(0f) }
    var isSkipped by remember { mutableStateOf(false) }
    LaunchedEffect(state) {
        // Перший кадр на повільному телефоні готується довго, а заставка зникає лише після нього.
        withFrameNanos { }
        state.awaitStart()
        suspend fun play(next: LogoClip, from: Int, to: Int) {
            clip = next
            time.snapTo(from.toFloat())
            time.animateTo(to.toFloat(), tween(to - from, easing = LinearEasing))
        }
        val scene = launch {
            play(LogoClip.Scene, 0, LOOP_AT)
            var waited = 0
            var index = 0
            // Перевіряємо лише між рухами: обірваний посередині було б видно.
            while (state.isWorking && waited < LOOP_MAX_MS) {
                val next = LogoClip.Loops[index++ % LogoClip.Loops.size]
                play(next, 0, next.duration)
                waited += next.duration
            }
            play(LogoClip.Scene, LOOP_AT, INTRO_MS)
        }
        launch { snapshotFlow { isSkipped }.collect { if (it) scene.cancel() } }.also { skip ->
            scene.join()
            skip.cancel()
        }
        exit.animateTo(1f, tween(FADE_MS, easing = FastOutLinearInEasing))
        state.finish()
    }

    val image = ImageVector.vectorResource(R.drawable.ic_launcher_foreground)
    val parts = remember(image) { LogoParts.of(image) }
    val logoColor = colorResource(R.color.splash_logo)
    val colors = MaterialTheme.colorScheme
    val measurer = rememberTextMeasurer(cacheSize = 1)
    val style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.SemiBold, color = colors.onBackground)
    val name = buildAnnotatedString {
        append(APP_NAME.take(5))
        withStyle(SpanStyle(color = colors.primary)) { append(APP_NAME.drop(5)) }
    }
    Box(
        Modifier
            .fillMaxSize()
            // Екран під сценою вже доступний TalkBack, а сама вона нічого не повідомляє.
            .clearAndSetSemantics { testTag = INTRO_TAG }
            .pointerInput(Unit) { detectTapGestures { isSkipped = true } }
            .graphicsLayer { alpha = 1 - exit.value }
    ) {
        Spacer(
            Modifier.fillMaxSize().drawWithCache {
                val text = measurer.measure(name, style)
                val place = state.logo ?: LOGO_SIZE.toPx().let { Rect(Offset((size.width - it) / 2, (size.height - it) / 2), Size(it, it)) }
                val unit = place.width / LOGO_VIEWPORT
                val textAt = Offset(place.center.x - text.size.width / 2f, place.center.y + 25f * unit + 28.dp.toPx())
                val caret = Size(2.dp.toPx(), text.size.height * 0.72f)
                onDrawBehind {
                    val moment = time.value.toInt()
                    // Для тла й назви очікування часу не додає.
                    val now = if (clip === LogoClip.Scene) moment else LOOP_AT
                    val background = lerp(splashColor, colors.background, (now / TINT_MS).coerceAtMost(1f))
                    drawRect(background)
                    withTransform({
                        val scale = 1 + (EXIT_SCALE - 1) * exit.value
                        scale(scale, scale, place.center)
                        translate(place.left, place.top)
                        scale(unit, unit, Offset.Zero)
                    }) { parts.draw(this, clip.at(moment), logoColor, background) }

                    val letters = LogoPose.lettersAt(now)
                    val end = textAt.x + text.getHorizontalPosition(letters, usePrimaryDirection = true)
                    if (letters > 0) clipRect(right = end) { drawText(text, topLeft = textAt) }
                    if (LogoPose.isCursorShown(now)) {
                        drawRect(colors.primary, Offset(end + 2.dp.toPx(), textAt.y + (text.size.height - caret.height) / 2), caret)
                    }
                }
            }
        )
    }
}
