package com.sza.knc.content

data class HelpTarget(val id: String, val anchor: String?)

internal data class HelpMapEntry(
    val help: String?,
    val parent: String?,
    val anchor: String?,
    val anchors: Set<String> = emptySet(),
)

object ContentHelp {
    fun resolve(surface: String, anchor: String? = null): HelpTarget? {
        val entry = helpMapEntries[surface] ?: return null
        val help = entry.help ?: entry.parent?.let(helpMapEntries::get)?.help ?: return null
        return HelpTarget(help, anchor?.takeIf(entry.anchors::contains) ?: entry.anchor)
    }
}
