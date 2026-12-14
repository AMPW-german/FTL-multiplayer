package xyz.znix.xftl.coop.server

data class CampaignBallotSnapshot(
    val ballotId: Long,
    val revision: Long,
    val eligibleSeatIds: Set<Int>,
    val choiceIds: List<String>,
    val votes: Map<Int, String>,
    val resolvedChoiceId: String?,
    val deadlineMillis: Long,
)

data class CampaignVoteResult(
    val accepted: Boolean,
    val reason: String,
    val snapshot: CampaignBallotSnapshot,
)

class CampaignBallot(
    val ballotId: Long,
    eligibleSeatIds: Set<Int>,
    choiceIds: List<String>,
    nowMillis: Long,
    private val timeoutMillis: Long,
    private val allVotesRequired: Boolean = false,
    private val unanimous: Boolean = false,
) {
    private val eligible = eligibleSeatIds.toMutableSet()
    private val choices = choiceIds.toList()
    private val votes = linkedMapOf<Int, String>()
    private var deadline = nowMillis + timeoutMillis

    var revision: Long = 0
        private set
    var resolvedChoiceId: String? = null
        private set

    init {
        require(ballotId > 0)
        require(eligible.isNotEmpty() && eligible.all { it in 1..3 })
        require(choices.isNotEmpty() && choices.distinct().size == choices.size)
        require(choices.all { it.isNotBlank() && it.length <= 256 })
        require(timeoutMillis > 0 && deadline >= nowMillis)
    }

    fun snapshot() = CampaignBallotSnapshot(
        ballotId,
        revision,
        eligible.toSet(),
        choices,
        votes.toMap(),
        resolvedChoiceId,
        deadline,
    )

    fun vote(seatId: Int, choiceId: String, expectedRevision: Long): CampaignVoteResult {
        if (resolvedChoiceId != null)
            return rejected("BALLOT_RESOLVED")
        if (expectedRevision != revision)
            return rejected("STALE_BALLOT_REVISION")
        if (seatId !in eligible)
            return rejected("NOT_ELIGIBLE")
        if (choiceId !in choices)
            return rejected("UNKNOWN_CHOICE")
        if (votes[seatId] == choiceId)
            return CampaignVoteResult(true, "VOTE_UNCHANGED", snapshot())

        votes[seatId] = choiceId
        revision++
        resolveMajority()
        return CampaignVoteResult(true, if (resolvedChoiceId != null) "RESOLVED" else "VOTE_RECORDED", snapshot())
    }

    fun updateEligibleSeats(seatIds: Set<Int>): CampaignBallotSnapshot {
        require(seatIds.isNotEmpty() && seatIds.all { it in 1..3 })
        if (eligible == seatIds || resolvedChoiceId != null)
            return snapshot()
        eligible.clear()
        eligible.addAll(seatIds)
        votes.keys.retainAll(eligible)
        revision++
        resolveMajority()
        return snapshot()
    }

    /** A timeout advances the ballot revision without treating silence as consent. */
    fun reopenAfterTimeout(nowMillis: Long): Boolean {
        if (resolvedChoiceId != null || nowMillis < deadline)
            return false
        if (!allVotesRequired)
            votes.clear()
        revision++
        deadline = nowMillis + timeoutMillis
        return true
    }

    private fun resolveMajority() {
        if (unanimous) {
            if (votes.keys.containsAll(eligible) && votes.values.distinct().size == 1)
                resolvedChoiceId = votes.values.first()
            return
        }
        if (allVotesRequired) {
            if (!votes.keys.containsAll(eligible))
                return
            val totals = votes.values.groupingBy { it }.eachCount()
            val highest = totals.values.maxOrNull() ?: return
            val leaders = totals.filterValues { it == highest }.keys
            resolvedChoiceId = leaders.singleOrNull()
            return
        }
        val majority = eligible.size / 2
        resolvedChoiceId = votes.values.groupingBy { it }.eachCount()
            .entries.firstOrNull { it.value > majority }?.key
    }

    private fun rejected(reason: String) = CampaignVoteResult(false, reason, snapshot())
}
