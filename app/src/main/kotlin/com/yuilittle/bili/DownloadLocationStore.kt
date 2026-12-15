package com.yuilittle.bili

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract

/**
 * 下载保存位置：默认导出到相册（Movies/YuiBili，Android 10+ 走 MediaStore），
 * 也允许用户通过系统文件夹选择器（SAF）指定任意目录作为视频导出位置。
 * 下载过程的临时文件仍保存在应用私有目录，完成后复制到用户选择的位置。
 */
internal object DownloadLocationStore {
    private const val PREFS = "yuibili_download_location"
    private const val KEY_URI = "tree_uri"
    private const val KEY_NAME = "tree_name"
    const val DEFAULT_LABEL = "相册 Movies/YuiBili"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun treeUri(context: Context): Uri? =
        prefs(context).getString(KEY_URI, null)?.let { Uri.parse(it) }

    fun isCustom(context: Context): Boolean = treeUri(context) != null

    fun label(context: Context): String {
        if (treeUri(context) == null) return DEFAULT_LABEL
        return prefs(context).getString(KEY_NAME, null)?.takeIf { it.isNotBlank() } ?: "自选文件夹"
    }

    fun setTree(context: Context, uri: Uri) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching { context.contentResolver.takePersistableUriPermission(uri, flags) }
        val name = queryTreeName(context, uri)
        prefs(context).edit()
            .putString(KEY_URI, uri.toString())
            .putString(KEY_NAME, name)
            .apply()
    }

    fun clear(context: Context) {
        val current = treeUri(context)
        if (current != null) {
            runCatching {
                context.contentResolver.releasePersistableUriPermission(
                    current,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }
        }
        prefs(context).edit().remove(KEY_URI).remove(KEY_NAME).apply()
    }

    /** 读取所选文件夹自身的显示名，用于设置项摘要。 */
    private fun queryTreeName(context: Context, uri: Uri): String {
        return runCatching {
            val docId = DocumentsContract.getTreeDocumentId(uri)
            val docUri = DocumentsContract.buildDocumentUriUsingTree(uri, docId)
            context.contentResolver.query(
                docUri,
                arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null, null, null
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: "自选文件夹"
    }
}
