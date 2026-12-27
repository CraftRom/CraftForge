package com.craftforge.app.util

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.yield

/**
 * Одна черга записів на всі екрани та службу. М'ютекс справедливий, тож швидкі послідовні вибори
 * записуються в тому ж порядку. Збереження вибору теж має бути всередині: інакше служба побачила б нове
 * значення в ядрі поряд зі старим у налаштуваннях і «відновила» б старе.
 */
object TweakQueue {
    private val order = Mutex()

    /**
     * Місце в черзі займаємо в потоці того, хто викликав, а дочікуємося її та звільняємо вже в IO: інакше
     * черга стояла б, доки головний потік дійде до своєї, а якщо він її не дочекається, то й назавжди.
     */
    suspend fun <T> run(action: suspend () -> T): T = coroutineScope {
        async(Dispatchers.IO, CoroutineStart.UNDISPATCHED) {
            order.withLock {
                // Вільну чергу зайнято ще в потоці того, хто викликав; далі працюємо лише в IO.
                yield()
                action()
            }
        }.await()
    }
}
