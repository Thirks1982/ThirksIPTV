package com.thirks.iptv

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

/** Reusable visibility preferences. Fetching is still handled by the existing shared sports cache. */
@Composable
internal fun ManageSportsCompetitions(
    catalogue: Map<String, String>, initial: Set<String>, close: () -> Unit,
    save: (Set<String>) -> Unit, persist: Boolean = true
) {
    val ctx = LocalContext.current
    var selected by remember(initial) { mutableStateOf(initial) }
    var search by remember { mutableStateOf("") }
    var expanded by remember { mutableStateOf(emptySet<String>()) }
    val groups = remember(catalogue) { catalogue.toList().groupBy { SportsCompetitionPrefs.country(it.first) }.toSortedMap() }
    AlertDialog(
        onDismissRequest = close,
        title = { Text("Manage countries & competitions") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(search, { search = it }, label = { Text("Search countries or competitions") }, singleLine = true)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { selected = catalogue.keys }) { Text("Select all") }
                TextButton(onClick = { selected = emptySet() }) { Text("Clear all") }
            }
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                groups.forEach { (country, leagues) ->
                    val filtered = leagues.filter { search.isBlank() || country.contains(search,true) || it.first.contains(search,true) || it.second.contains(search,true) }
                    if (filtered.isNotEmpty()) {
                        item("country:$country") { Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = { expanded = if (country in expanded) expanded - country else expanded + country }) {
                                Text(if (country in expanded || search.isNotBlank()) "▾ $country" else "▸ $country")
                            }
                            TextButton(onClick = { selected = if (leagues.all { it.first in selected }) selected - leagues.map { it.first }.toSet() else selected + leagues.map { it.first } }) {
                                Text(if (leagues.all { it.first in selected }) "Deselect country" else "Select country")
                            }
                        } }
                        if (country in expanded || search.isNotBlank()) items(filtered, key = { it.first }) { (id,name) ->
                            FilterChip(selected = id in selected, onClick = { selected = if (id in selected) selected - id else selected + id }, label = { Text(name) })
                        }
                    }
                }
            }
            Text("${selected.size} selected", style = MaterialTheme.typography.labelMedium)
        } },
        confirmButton = { TextButton(onClick = { if (persist) SportsCompetitionPrefs.save(ctx,selected); save(selected); close() }) { Text("Save") } },
        dismissButton = { TextButton(onClick = close) { Text("Cancel") } }
    )
}
