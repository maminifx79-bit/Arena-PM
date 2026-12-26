package ir.projectmanager

/** One system wake-up regardless of the size of the user's backlog. */
internal data class Ticket(val key: String, val at: Long, val owner: String, val created: Long? = null)
internal data class AlarmPlan(val next: Long?, val due: List<Ticket>, val armed: Map<String,Long>) {
    companion object {
        const val GRACE = 24 * 60 * 60 * 1000L
        fun build(now: Long, rows: List<Ticket>, previous: Map<String,Long>): AlarmPlan {
            val armed = mutableMapOf<String,Long>()
            val overdue = mutableListOf<Ticket>()
            var next: Long? = null
            for (row in rows) {
                if (previous[row.key] == -row.at) continue
                if (row.at > now) {
                    armed[row.key] = row.at
                    next = minOf(next ?: row.at,row.at)
                } else if (row.at >= now - GRACE && (previous[row.key] == row.at ||
                        row.created != null && row.at >= row.created - 60_000L && row.created >= now - 60_000L)) {
                    // The clock can cross the deadline between a new transaction and
                    // its first Room observer. Never revive an imported old backlog.
                    overdue += row
                }
            }
            val due = overdue.sortedBy { it.at }
            for (row in due) armed[row.key] = row.at
            return AlarmPlan(next,due,armed)
        }
    }
}
