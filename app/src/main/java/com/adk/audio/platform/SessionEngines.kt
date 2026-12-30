package com.adk.audio.platform

/** Keep a confirmed successor attached when the previous track closes. */
internal class SessionEngines<T : Any>(private val create: () -> T, private val release: (T) -> Unit) {
    private val engines = mutableMapOf<Int, Pair<Session, T>>()

    fun select(targets: List<Session>): List<T> {
        require(targets.size <= 2 && targets.distinctBy { it.id }.size == targets.size)
        require(targets.all { it.id > 0 } || targets.singleOrNull() === Session.OutputMix)
        val iterator = engines.values.iterator()
        while (iterator.hasNext()) {
            val (session, engine) = iterator.next()
            if (targets.none { session.sameEngine(it) }) {
                iterator.remove()
                release(engine)
            }
        }
        return targets.map { session ->
            val engine = engines[session.id]?.second ?: create()
            engines[session.id] = session to engine
            engine
        }
    }

    // For disjoint positive media sessions prepare the new insert before
    // dismantling the old one. Never overlap a mix, a reused ID or local test.
    fun <R> reconcile(targets: List<Session>, apply: (Int, T) -> R): List<R> {
        val incoming = targets.singleOrNull()
        val prior = engines.values.singleOrNull()?.first
        if (incoming != null && prior != null && incoming.id != prior.id &&
            incoming.id > 0 && prior.id > 0 && !incoming.local && !prior.local) {
            val next = select(listOf(prior, incoming)).last()
            return try { listOf(apply(0, next)) } finally { select(targets) }
        }
        return select(targets).mapIndexed(apply)
    }

    fun forEach(action: (T) -> Unit) = engines.values.forEach { action(it.second) }
    fun clear() { select(emptyList()) }
}
