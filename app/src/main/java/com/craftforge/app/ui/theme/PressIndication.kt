package com.craftforge.app.ui.theme

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DelegatingNode
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.unit.Constraints
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private const val PRESSED_SCALE = 0.97f
private const val PRESS_MS = 90

/**
 * Відгук на дотик для всього, що натискається: хвиля Material і легке стискання. Вузол Compose створює
 * лише під час першого дотику, тож довгі списки за нього не платять. Змінюється тільки масштаб готового
 * шару: ані перекомпонування, ані нового розрахунку розмірів, ані перемальовування вмісту немає.
 */
internal data class PressIndication(private val ripple: IndicationNodeFactory) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = PressNode(ripple.create(interactionSource), interactionSource)
}

private class PressNode(ripple: DelegatableNode, private val source: InteractionSource) : DelegatingNode(), LayoutModifierNode {

    private val scale = Animatable(1f)

    init {
        delegate(ripple)
    }

    override fun onAttach() {
        coroutineScope.launch {
            scale.snapTo(1f)
            var pressing: Job? = null
            source.interactions.collect { interaction ->
                when (interaction) {
                    is PressInteraction.Press -> pressing = launch { scale.animateTo(PRESSED_SCALE, tween(PRESS_MS)) }
                    is PressInteraction.Release, is PressInteraction.Cancel -> {
                        val started = pressing
                        // Короткий дотик теж має бути видно, тож спершу стискання доходить до кінця.
                        pressing = launch {
                            started?.join()
                            scale.animateTo(1f, spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMedium))
                        }
                    }
                }
            }
        }
    }

    override fun onReset() {
        // Рядок списку, повернутий у роботу для іншого вмісту, не має лишитися стиснутим.
        if (scale.value != 1f) coroutineScope.launch { scale.snapTo(1f) }
    }

    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        val content = measurable.measure(constraints)
        return layout(content.width, content.height) {
            content.placeWithLayer(0, 0) {
                scaleX = scale.value
                scaleY = scale.value
            }
        }
    }
}
