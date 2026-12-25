package com.aura.tv.discover

/** A match with titleB == null is a bye and is automatically advanced. */
data class TournamentMatch(
    val id: String,
    val titleA: DiscoverTitle,
    val titleB: DiscoverTitle?,
    val winner: DiscoverTitle? = null,
    val isBye: Boolean = false
)

data class TournamentRound(
    val number: Int,
    val matches: List<TournamentMatch>
)

data class TournamentSession(
    val candidates: List<DiscoverTitle>,
    val rounds: List<TournamentRound>,
    val userPicks: List<String>,
    val champion: DiscoverTitle? = null
) {
    val currentRound: TournamentRound get() = rounds.last()
}

object TournamentEngine {
    fun create(candidates: List<DiscoverTitle>): TournamentSession {
        require(candidates.size >= 2) { "At least two candidates are needed for a tournament." }
        require(candidates.map { it.id }.distinct().size == candidates.size) { "Tournament candidates must be unique." }

        var bracketSize = 1
        while (bracketSize < candidates.size) bracketSize *= 2

        val slots = mutableListOf<DiscoverTitle?>().apply { addAll(candidates) }
        while (slots.size < bracketSize) slots.add(null)

        val firstRound = buildMatches(slots, roundNumber = 1)
        val session = TournamentSession(
            candidates = candidates,
            rounds = listOf(TournamentRound(1, firstRound)),
            userPicks = emptyList()
        )
        return settleCompletedRounds(session)
    }

    fun pendingMatch(session: TournamentSession): TournamentMatch? =
        session.currentRound.matches.firstOrNull { it.winner == null && it.titleB != null }

    fun chooseWinner(session: TournamentSession, titleId: String): TournamentSession {
        val match = pendingMatch(session) ?: throw IllegalStateException("There are no pending matchups.")
        val chosen = when (titleId) {
            match.titleA.id -> match.titleA
            match.titleB?.id -> match.titleB
            else -> throw IllegalArgumentException("The selected title is not part of this matchup.")
        }

        val updatedRound = session.currentRound.copy(
            matches = session.currentRound.matches.map { current ->
                if (current.id == match.id) current.copy(winner = chosen) else current
            }
        )
        val updatedRounds = session.rounds.dropLast(1) + updatedRound
        val updated = session.copy(
            rounds = updatedRounds,
            userPicks = session.userPicks + chosen.id
        )
        return settleCompletedRounds(updated)
    }

    private fun settleCompletedRounds(initial: TournamentSession): TournamentSession {
        var session = initial

        while (session.champion == null && session.currentRound.matches.all { it.winner != null }) {
            val winners = session.currentRound.matches.mapNotNull { it.winner }
            if (winners.size == 1) {
                session = session.copy(champion = winners.first())
                break
            }
            if (winners.isEmpty()) break

            val nextNumber = session.currentRound.number + 1
            val nextSlots = mutableListOf<DiscoverTitle?>().apply { addAll(winners) }
            val nextMatches = buildMatches(nextSlots, nextNumber)
            session = session.copy(
                rounds = session.rounds + TournamentRound(nextNumber, nextMatches)
            )
        }

        return session
    }

    private fun buildMatches(slots: List<DiscoverTitle?>, roundNumber: Int): List<TournamentMatch> {
        val matches = mutableListOf<TournamentMatch>()
        var matchNumber = 1
        for (index in slots.indices step 2) {
            val first = slots.getOrNull(index)
            val second = slots.getOrNull(index + 1)
            if (first == null && second == null) continue
            if (first != null && second != null) {
                matches += TournamentMatch(
                    id = "r${roundNumber}m${matchNumber}",
                    titleA = first,
                    titleB = second
                )
            } else {
                val byeWinner = first ?: second ?: continue
                matches += TournamentMatch(
                    id = "r${roundNumber}m${matchNumber}",
                    titleA = byeWinner,
                    titleB = null,
                    winner = byeWinner,
                    isBye = true
                )
            }
            matchNumber++
        }
        return matches
    }
}
