package kwz.love2d.launcher.util

object XdeltaNative {
    init {
        System.loadLibrary("xdelta3")
    }

    external fun applyPatch(patchPath: String, sourcePath: String, outputPath: String): Int
}
