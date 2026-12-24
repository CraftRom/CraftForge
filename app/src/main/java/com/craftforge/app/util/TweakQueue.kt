package com.craftforge.app.util

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext

/**
 * Одна черга записів на всі екрани та службу. М'ютекс справедливий, тож швидкі послідовні вибори
 * записуються в тому ж порядку. Збереження вибору теж має бути всередині: інакше служба побачила б нове
 * значення в ядрі поряд зі старим у налаштуваннях і «відновила» б старе.
 */
object TweakQueue {
    private val order = Mutex()

    /**
     * Місце в черзі займаємо в потоці того, хто викликав, а звільняємо одразу після запису: інакше
     * служба чекала б, доки головний потік дійде до відповіді.
     */
    suspend fun <T> run(action: suspend () -> T): T {
        order.lock()
        var started = false
        try {
            return withContext(Dispatchers.IO) {
                started = true
                try {
                    action()
                } finally {
                    order.unlock()
                }
            }
        } finally {
            if (!started) order.unlock()
        }
    }
}
