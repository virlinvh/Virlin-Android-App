package com.virlin.app.domain.action

/**
 * Legacy alias. Bulk import now uses [BulkHierarchy.prompt] with a destination root type
 * (`projects` / `workstreams` / `tasks` / `subtasks`) so nested `children` trees are included.
 */
@Deprecated(
    message = "Use BulkHierarchy.prompt(rootType) for destination-specific nested import prompts",
    replaceWith = ReplaceWith("BulkHierarchy.prompt(\"workstreams\")"),
)
object PhaseImportPrompt {
    val text: String get() = BulkHierarchy.prompt("workstreams")
}
