package ai.dashlink.sdk

import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executor

/**
 * Minimal Task-shaped API matching Play Services `addOnSuccessListener` /
 * `addOnFailureListener` so app code looks like the FDL receive pattern.
 */
class DashlinkTask<T> internal constructor() {
    private val lock = Any()
    private var result: T? = null
    private var error: Exception? = null
    private var completed = false
    private val success = CopyOnWriteArrayList<(T) -> Unit>()
    private val failure = CopyOnWriteArrayList<(Exception) -> Unit>()

    fun addOnSuccessListener(listener: (T) -> Unit): DashlinkTask<T> {
        val ready: T? = synchronized(lock) {
            if (completed && error == null) result else {
                success.add(listener)
                null
            }
        }
        if (ready != null) listener(ready)
        return this
    }

    fun addOnSuccessListener(executor: Executor, listener: (T) -> Unit): DashlinkTask<T> {
        return addOnSuccessListener { value -> executor.execute { listener(value) } }
    }

    fun addOnFailureListener(listener: (Exception) -> Unit): DashlinkTask<T> {
        val ready: Exception? = synchronized(lock) {
            if (completed && error != null) error else {
                failure.add(listener)
                null
            }
        }
        if (ready != null) listener(ready)
        return this
    }

    internal fun complete(value: T) {
        val listeners: List<(T) -> Unit>
        synchronized(lock) {
            if (completed) return
            completed = true
            result = value
            listeners = success.toList()
            success.clear()
        }
        listeners.forEach { it(value) }
    }

    internal fun fail(e: Exception) {
        val listeners: List<(Exception) -> Unit>
        synchronized(lock) {
            if (completed) return
            completed = true
            error = e
            listeners = failure.toList()
            failure.clear()
        }
        listeners.forEach { it(e) }
    }
}
