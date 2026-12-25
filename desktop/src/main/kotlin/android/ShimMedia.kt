@file:Suppress("PackageDirectoryMismatch", "unused")

package android.media

import com.reactionrecorder.studio.Ff

/** بس مدة الفيديو (PodSync.coverage) */
class MediaMetadataRetriever {
    private var path = ""
    fun setDataSource(p: String) { path = p }
    fun extractMetadata(key: Int): String? = if (key == METADATA_KEY_DURATION) (Ff.duration(java.io.File(path)) * 1000).toLong().toString() else null
    fun release() {}
    companion object { const val METADATA_KEY_DURATION = 9 }
}
