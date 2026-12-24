package com.hchen.superlyricx.kernel.orchestrate

/**
 * Evidence counter paired with [StopGate] to prevent a racing stop confirmation
 * from clearing content published after confirmation fired.
 */
class StopEvidence {
    private val lock = Any()
    private var evidence = 0L
    private var armedAt = 0L

    fun record() {
        synchronized(lock) { evidence++ }
    }

    fun snapshot() {
        synchronized(lock) { armedAt = evidence }
    }

    fun isStillValid(): Boolean = synchronized(lock) { evidence == armedAt }

    fun confirmIfStillValid(action: () -> Unit): Boolean = synchronized(lock) {
        if (evidence != armedAt) return@synchronized false
        action()
        true
    }
}
