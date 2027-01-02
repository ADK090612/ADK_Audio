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
        // Snapshot order keeps the outgoing player first. Its channel readback
        // can take a full audio buffer or more. Attach the newcomer first but
        // preserve the primary session and result order for the UI.
        val secondIsNew = targets.size == 2 &&
            engines[targets[0].id]?.first?.sameEngine(targets[0]) == true &&
            engines[targets[1].id]?.first?.sameEngine(targets[1]) != true
        val selected = select(targets)
        if (secondIsNew) {
            val second = apply(1, selected[1])
            return listOf(apply(0, selected[0]), second)
        }
        return selected.mapIndexed(apply)
    }

    fun forEach(action: (T) -> Unit) = engines.values.forEach { action(it.second) }
    fun clear() { select(emptyList()) }
}
