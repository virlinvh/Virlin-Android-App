# Bulk creation (projects & workstreams)

Enabled in the project directory's New project popup and a project's New workstream popup,
including the mind map's New workstream action. Existing Single creation is retained.
Bulk mode provides **Choose JSON file** (SAF), paste JSON, an info button with a
destination-specific AI prompt (`BulkHierarchy.prompt`), preview, and explicit confirmation.
File import avoids Android clipboard limits while keeping the same nested schema and caps.

Schema (nested trees):
```json
{"version":2,"items":[{"name":"Phase 01","children":[{"name":"Task","children":[{"name":"Subtask"}]}]}]}
```

Version 1 flat lists remain accepted (no children). The screen owns the destination. Only
`name` and optional `children` are allowed. Limits: 250,000 characters, 500 total nodes
including descendants, six hierarchy levels, 1–200 characters per one-line name. Duplicate
sibling names are rejected case-insensitively. Existing same-name entities are never merged.

At project level, top-level items are projects and children cascade to workstreams → tasks →
subtasks. Inside a project, top-level items are workstreams and children cascade to tasks →
subtasks. Confirmation reparses and writes inside one repository transaction; any failure
rolls back the batch.
