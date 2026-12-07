package kwz.love2d.launcher.util

object XdeltaNative {
    private val libraryLoaded = try {
        System.loadLibrary("xdelta3")
        true
    } catch (_: UnsatisfiedLinkError) {
        false
    }

    fun applyPatch(patchPath: String, sourcePath: String, outputPath: String): Int {
        if (!libraryLoaded) return -100
        return nativeApplyPatch(patchPath, sourcePath, outputPath)
    }

    private external fun nativeApplyPatch(patchPath: String, sourcePath: String, outputPath: String): Int
}
