package com.thirks.iptv

/** Also accepts the roster strings saved before structured ESPN squads were cached. */
internal fun espnSquads(lines: List<String>, formations: Map<String, String> = emptyMap()): List<Squad> {
    val teams = linkedMapOf<String, MutableList<List<String>>>()
    for (line in lines) {
        val fields = line.split(" · ")
        if (fields.size == 1) teams[line] = mutableListOf()
        else teams.values.lastOrNull()?.add(fields)
    }
    return teams.mapNotNull { (team, players) ->
        val starters = players.filter { it.last() == "Starting XI" }
        if (starters.size != 11) return@mapNotNull null
        fun role(fields: List<String>) = fields[fields.lastIndex - 1].uppercase()
        fun member(fields: List<String>, row: Int, column: Int): SquadMember {
            val number = fields.first().takeIf { it.toIntOrNull() != null }.orEmpty()
            return SquadMember("", fields[if (number.isEmpty()) 0 else 1], number, row, column, "")
        }
        val keeper = starters.singleOrNull { role(it) in setOf("G","GK") } ?: return@mapNotNull null
        val outfield = starters.filter { it !== keeper }
        val shape = formations[team].orEmpty().split("-").mapNotNull { it.trim().toIntOrNull() }
        val supplied = shape.sum() == 10 && shape.size in 3..5 && shape.all { it in 1..6 }
        val groups = if (supplied) {
            var offset = 0
            shape.map { count -> outfield.subList(offset, offset + count).also { offset += count } }
        } else {
            val rows = outfield.groupBy {
                when (role(it).substringBefore('-')) {
                    "D","CD","CB","LD","RD","LB","RB","SW" -> 1
                    "M","CM","DM","AM","LM","RM","LWB","RWB","CDM","CAM" -> 2
                    "F","CF","LF","RF","FW","ST","LW","RW","SS" -> 3
                    else -> 0
                }
            }
            if (rows.keys != setOf(1,2,3)) return@mapNotNull null
            rows.toSortedMap().values.toList()
        }
        val xi = mutableListOf(member(keeper, 1, 1))
        groups.forEachIndexed { index, group ->
            group.sortedBy {
                val code = role(it)
                when {
                    code.startsWith("L") || code.endsWith("-L") -> -1
                    code.startsWith("R") || code.endsWith("-R") -> 1
                    else -> 0
                }
            }.forEachIndexed { column, fields -> xi.add(member(fields, index + 2, column + 1)) }
        }
        val label = groups.joinToString("-") { it.size.toString() }
        Squad(team, if (supplied) label else "$label · Estimated", "", xi,
            players.filter { it.last() == "Substitute" }.map { member(it, 0, 0) })
    }
}
