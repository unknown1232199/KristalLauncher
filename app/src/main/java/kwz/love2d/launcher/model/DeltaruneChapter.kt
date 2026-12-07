package kwz.love2d.launcher.model

import android.net.Uri

/**
 * Indexed GameMaker chapter. pathNames identifies its parent folder below the selected SAF root.
 */
data class DeltaruneChapter(
    val title: String,
    val chapterNumber: Int?,
    val folderName: String,
    val dataFileName: String,
    val dataUri: Uri,
    val sizeBytes: Long,
    val formSizeBytes: Long,
    val chunkNames: List<String>,
    val hasBytecode: Boolean,
    val pathNames: List<String> = emptyList()
) {
    val isYycBuild: Boolean
        get() = !hasBytecode

    val stableId: String
        get() = dataUri.toString()
}
