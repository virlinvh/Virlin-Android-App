package com.virlin.app.data.project

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import org.json.JSONObject
import java.time.Instant

/**
 * User-chosen Virlin library folder (SAF tree) plus each project's last saved `.virlin` location.
 * Live Room/media stay in app private storage; the library holds portable packages the user picks.
 */
data class VirlinSavedCopy(
    val uri: Uri,
    val displayName: String,
    val locationLabel: String,
    val sha256: String,
    val timing: VirlinTiming,
    val savedAt: Instant,
)

data class VirlinLibraryFolder(
    val treeUri: Uri,
    val label: String,
)

object VirlinLibraryStore {
    private const val PREFS = "virlin_library"
    private const val KEY_TREE = "library_tree_uri"
    private const val KEY_TREE_LABEL = "library_tree_label"
    private fun projectKey(projectId: String) = "saved_$projectId"

    fun library(context: Context): VirlinLibraryFolder? {
        val prefs = prefs(context)
        val raw = prefs.getString(KEY_TREE, null) ?: return null
        val uri = runCatching { Uri.parse(raw) }.getOrNull() ?: return null
        if (!hasTreeAccess(context, uri)) {
            clearLibrary(context)
            return null
        }
        return VirlinLibraryFolder(uri, prefs.getString(KEY_TREE_LABEL, null)?.takeIf { it.isNotBlank() }
            ?: displayName(context, uri) ?: "Virlin library")
    }

    fun setLibrary(context: Context, treeUri: Uri, label: String? = null) {
        val takeFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        context.contentResolver.takePersistableUriPermission(treeUri, takeFlags)
        prefs(context).edit()
            .putString(KEY_TREE, treeUri.toString())
            .putString(KEY_TREE_LABEL, label?.takeIf { it.isNotBlank() } ?: displayName(context, treeUri) ?: "Virlin library")
            .apply()
    }

    fun clearLibrary(context: Context) {
        library(context)?.treeUri?.let { release(context, it) }
        prefs(context).edit().remove(KEY_TREE).remove(KEY_TREE_LABEL).apply()
    }

    fun lastSaved(context: Context, projectId: String): VirlinSavedCopy? {
        val raw = prefs(context).getString(projectKey(projectId), null) ?: return null
        return runCatching {
            val json = JSONObject(raw)
            val uri = Uri.parse(json.getString("uri"))
            VirlinSavedCopy(
                uri = uri,
                displayName = json.optString("displayName").ifBlank { "Project.${VirlinProjectFile.EXTENSION}" },
                locationLabel = json.optString("locationLabel").ifBlank { displayName(context, uri) ?: uri.toString() },
                sha256 = json.getString("sha256"),
                timing = VirlinTiming.valueOf(json.getString("timing")),
                savedAt = Instant.ofEpochMilli(json.getLong("savedAt")),
            )
        }.getOrElse {
            clearSaved(context, projectId)
            null
        }
    }

    /** True when a previously remembered URI still looks writable. */
    fun canUpdate(context: Context, saved: VirlinSavedCopy): Boolean = canWrite(context, saved.uri)

    fun rememberSaved(
        context: Context,
        projectId: String,
        uri: Uri,
        sha256: String,
        timing: VirlinTiming,
        displayName: String? = null,
        locationLabel: String? = null,
        savedAt: Instant = Instant.now(),
        grantFlags: Int = 0,
    ) {
        val flags = (grantFlags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION))
            .takeIf { it != 0 }
            ?: (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        runCatching { context.contentResolver.takePersistableUriPermission(uri, flags) }
        val name = displayName?.takeIf { it.isNotBlank() }
            ?: queryDisplayName(context, uri)
            ?: VirlinProjectFile.fileName("Project")
        val label = locationLabel?.takeIf { it.isNotBlank() }
            ?: library(context)?.let { "${it.label} / $name" }
            ?: name
        prefs(context).edit().putString(
            projectKey(projectId),
            JSONObject()
                .put("uri", uri.toString())
                .put("displayName", name)
                .put("locationLabel", label)
                .put("sha256", sha256)
                .put("timing", timing.name)
                .put("savedAt", savedAt.toEpochMilli())
                .toString(),
        ).apply()
    }

    fun clearSaved(context: Context, projectId: String) {
        prefs(context).edit().remove(projectKey(projectId)).apply()
    }

    /** Create or replace a `.virlin` document under the library tree. */
    fun createOrReplaceInLibrary(
        context: Context,
        fileName: String,
        existing: Uri?,
    ): Uri {
        val folder = requireNotNull(library(context)) { "Choose a Virlin library folder first." }
        if (existing != null && canWrite(context, existing)) return existing
        val parent = DocumentsContract.buildDocumentUriUsingTree(
            folder.treeUri,
            DocumentsContract.getTreeDocumentId(folder.treeUri),
        )
        return requireNotNull(
            DocumentsContract.createDocument(
                context.contentResolver,
                parent,
                VirlinProjectFile.SAVE_MIME_TYPE,
                fileName,
            ),
        ) { "Could not create a file in the Virlin library folder." }
    }

    fun displayName(context: Context, uri: Uri): String? =
        queryDisplayName(context, uri)
            ?: uri.lastPathSegment
                ?.substringAfterLast(':')
                ?.substringAfterLast('/')
                ?.takeIf { it.isNotBlank() }

    fun locationLabelFor(context: Context, uri: Uri, fileName: String): String {
        val library = library(context)
        if (library != null && uri.toString().startsWith(library.treeUri.toString().substringBefore("/document/"))) {
            return "${library.label} / $fileName"
        }
        // Tree document URIs often share the authority; fall back to friendly name.
        if (library != null && DocumentsContract.isDocumentUri(context, uri)) {
            val treeId = runCatching { DocumentsContract.getTreeDocumentId(library.treeUri) }.getOrNull()
            val docId = runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull()
            if (treeId != null && docId != null && docId.startsWith(treeId)) {
                return "${library.label} / $fileName"
            }
        }
        return queryDisplayName(context, uri) ?: fileName
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun hasTreeAccess(context: Context, uri: Uri): Boolean =
        context.contentResolver.persistedUriPermissions.any {
            it.uri == uri && it.isReadPermission && it.isWritePermission
        }

    private fun canWrite(context: Context, uri: Uri): Boolean {
        if (context.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isWritePermission }) return true
        // Never open for write just to probe — that can truncate. Metadata-only check.
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { it.moveToFirst() } == true
        }.getOrDefault(false)
    }

    private fun release(context: Context, uri: Uri) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching { context.contentResolver.releasePersistableUriPermission(uri, flags) }
    }

    private fun queryDisplayName(context: Context, uri: Uri): String? {
        val resolver: ContentResolver = context.contentResolver
        return runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull()?.takeIf { !it.isNullOrBlank() }
    }
}
