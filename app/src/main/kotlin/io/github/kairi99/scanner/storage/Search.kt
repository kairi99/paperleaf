// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner.storage

import java.text.Normalizer
import java.util.Locale

private val MARKS = Regex("\\p{M}+")
private fun fold(s: String) = Normalizer.normalize(s, Normalizer.Form.NFD).replace(MARKS, "").lowercase(Locale.ROOT)

/** Whether [name] contains [query], ignoring case and accents. A blank query matches everything. */
fun matchesSearch(name: String, query: String): Boolean = query.isBlank() || fold(name).contains(fold(query))
