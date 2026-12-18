package de.autoknigge.planung

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract

/** Zwangs-Sicherung in einen vom Nutzer gewählten Ordner (bleibt bei Deinstallation/Neuinstallation erhalten). */
object Backup {
    const val FILE = "Planung-Sicherung.json"
    private const val PREFS = "backup"
    private const val KEY = "tree"

    fun tree(ctx: Context): Uri? {
        val s = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null) ?: return null
        val u = Uri.parse(s)
        val ok = ctx.contentResolver.persistedUriPermissions.any { it.uri == u && it.isWritePermission }
        return if (ok) u else null
    }

    fun setTree(ctx: Context, u: Uri) {
        try {
            ctx.contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        } catch (e: Exception) {}
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, u.toString()).apply()
    }

    private fun find(ctx: Context, tree: Uri): Uri? {
        val docId = DocumentsContract.getTreeDocumentId(tree)
        val kids = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId)
        ctx.contentResolver.query(kids, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { c ->
            while (c.moveToNext()) if (c.getString(1) == FILE) return DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0))
        }
        return null
    }

    /** true, wenn die Sicherung geschrieben wurde. */
    fun write(ctx: Context, json: String): Boolean {
        val tree = tree(ctx) ?: return false
        return try {
            val f = find(ctx, tree) ?: DocumentsContract.createDocument(
                ctx.contentResolver,
                DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree)),
                "application/json", FILE
            ) ?: return false
            ctx.contentResolver.openOutputStream(f, "wt")?.use { it.write(json.toByteArray()) } != null
        } catch (e: Exception) { false }
    }

    fun read(ctx: Context, tree: Uri): String? = try {
        find(ctx, tree)?.let { f -> ctx.contentResolver.openInputStream(f)?.use { it.bufferedReader().readText() } }
    } catch (e: Exception) { null }
}
