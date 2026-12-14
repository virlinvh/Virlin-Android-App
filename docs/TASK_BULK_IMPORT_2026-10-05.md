# Task and subtask bulk import

The Add task/subtask popup exposes Single and Bulk. Bulk accepts indented outlines or
version-2 nested JSON (`name` + optional `children`), bounded by `BulkHierarchy` (500 items,
six levels, 250k characters). Preview and a destination-specific copyable AI prompt
(`BulkHierarchy.prompt("tasks"|"subtasks")`) ship with the info help. Single keeps its
placement and execution controls. Bulk appends at the end with inherited execution.

Destinations are explicit: workstream ID for stream roots, project ID for standalone roots,
and parent task ID for children of any task/subtask. The domain creates every node through
writer-scoped canonical task creation in one transaction; any refusal or write failure rolls
back the entire batch. JSON cannot choose IDs or destinations.

Nested trees are supported: one paste or JSON file under a workstream or task can create tasks
and their descendant subtasks together. **Choose JSON file** uses SAF so large outlines bypass
clipboard limits (still bounded by `BulkHierarchy` character/node caps). Mind-map container
creation uses this same dialog for new tasks.
