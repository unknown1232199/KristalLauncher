package kwz.love2d.launcher.model

import android.net.Uri

/**
 * A read-only index entry for one installed DELTARUNE/GameMaker chapter.
 *
 * This describes the data.win container only. It is not a playable runtime package.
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
    val hasBytecode: Boolean
) {
    val isYycBuild: Boolean
        get() = !hasBytecode

    val stableId: String
        get() = dataUri.toString()
}
