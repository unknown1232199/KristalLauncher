package kwz.love2d.launcher.util

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import kwz.love2d.launcher.model.DeltaruneChapter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.InputStream
import java.util.Locale

/** Finds and validates GameMaker data containers without modifying the originals. */
object DeltaruneDataWinReader {
    private const val MAX_DIRECTORY_DEPTH = 6
    private const val MAX_VISITED_DOCUMENTS = 5000
    private const val MAX_CHUNKS = 128
    private const val MAX_FORM_SIZE = 2L * 1024L * 1024L * 1024L
    private val chapterPattern = Regex("chapter\\s*[_-]?(\\d+)", RegexOption.IGNORE_CASE)

    data class ScanResult(val chapters: List<DeltaruneChapter>, val rejectedFiles: List<String>)
    data class DataWinHeader(val formSizeBytes: Long, val chunkNames: List<String>) {
        val hasGeneralInfo: Boolean get() = "GEN8" in chunkNames
        val hasBytecode: Boolean get() = "CODE" in chunkNames
    }

    suspend fun scan(context: Context, rootUri: Uri): ScanResult = withContext(Dispatchers.IO) {
        val root = DocumentFile.fromTreeUri(context, rootUri)
            ?: return@withContext ScanResult(emptyList(), emptyList())
        val candidates = mutableListOf<Candidate>()
        val rejected = mutableListOf<String>()
        val visited = intArrayOf(0)

        fun walk(directory: DocumentFile, relativePath: List<String>, depth: Int) {
            if (depth > MAX_DIRECTORY_DEPTH || visited[0] >= MAX_VISITED_DOCUMENTS) return
            val children = try { directory.listFiles() } catch (_: Exception) { return }
            for (child in children) {
                if (visited[0]++ >= MAX_VISITED_DOCUMENTS) break
                val name = child.name ?: continue
                if (name.startsWith(".")) continue
                // Mods can contain many large data.win files; they are not game installations.
                if (name.equals("mods", true) || name.equals(".kristal-patches", true) ||
                    name.equals("cache", true)) continue
                if (child.isDirectory) {
                    walk(child, relativePath + name, depth + 1)
                } else if (isDataFileName(name)) {
                    val chapterFolder = relativePath.lastOrNull { parseChapterNumber(it) != null }
                        ?: continue
                    candidates += Candidate(child.uri, name, chapterFolder, relativePath)
                }
            }
        }

        walk(root, emptyList(), 0)
        val chapters = candidates.mapNotNull { candidate ->
            try {
                val size = runCatching {
                    DocumentFile.fromSingleUri(context, candidate.uri)?.length() ?: 0L
                }.getOrDefault(0L)
                val stream = context.contentResolver.openInputStream(candidate.uri)
                    ?: throw IllegalStateException("No se pudo abrir el archivo")
                val header = stream.use { readHeader(it, size) }
                if (!header.hasGeneralInfo) {
                    rejected += candidate.fileName
                    null
                } else {
                    val number = candidate.pathNames.asReversed()
                        .firstNotNullOfOrNull { parseChapterNumber(it) }
                    val title = number?.let { "DELTARUNE - Chapter $it" }
                        ?: "DELTARUNE - ${candidate.folderName}"
                    DeltaruneChapter(
                        title, number, candidate.folderName, candidate.fileName, candidate.uri,
                        size, header.formSizeBytes, header.chunkNames, header.hasBytecode,
                        candidate.pathNames
                    )
                }
            } catch (_: Exception) {
                rejected += candidate.fileName
                null
            }
        }.distinctBy { it.dataUri.toString() }
            .sortedWith(compareBy<DeltaruneChapter> { it.chapterNumber ?: Int.MAX_VALUE }
                .thenBy { it.folderName.lowercase(Locale.ROOT) })
        ScanResult(chapters, rejected.distinct())
    }

    fun readHeader(input: InputStream, fileLength: Long = -1L): DataWinHeader {
        val data = DataInputStream(BufferedInputStream(input))
        require(readAscii(data, 4) == "FORM") { "No es un contenedor GameMaker FORM" }
        val formSize = readUInt32LE(data)
        require(formSize >= 8L) { "Tamaño FORM inválido" }
        require(formSize <= MAX_FORM_SIZE) { "El archivo supera el tamaño admitido" }
        if (fileLength > 0L) require(formSize <= fileLength - 8L) { "El tamaño FORM supera el archivo" }
        var consumed = 0L
        val chunks = ArrayList<String>()
        while (consumed < formSize) {
            require(chunks.size < MAX_CHUNKS) { "Demasiados chunks GameMaker" }
            require(formSize - consumed >= 8L) { "Cabecera de chunk incompleta" }
            val name = readAscii(data, 4)
            require(name.all { it in 'A'..'Z' || it in '0'..'9' }) { "Identificador de chunk inválido" }
            val size = readUInt32LE(data)
            require(size <= formSize - consumed - 8L) { "Chunk fuera de los límites de FORM" }
            chunks += name
            skipFully(data, size)
            consumed += 8L + size
        }
        require(consumed == formSize) { "Estructura FORM incompleta" }
        return DataWinHeader(formSize, chunks)
    }

    private fun isDataFileName(name: String) =
        name.equals("data.win", true) || name.equals("game.ios", true) || name.equals("game.unx", true)
    private fun parseChapterNumber(name: String) = chapterPattern.find(name)?.groupValues?.getOrNull(1)?.toIntOrNull()
    private fun readAscii(input: DataInputStream, count: Int): String {
        val bytes = ByteArray(count)
        input.readFully(bytes)
        return bytes.toString(Charsets.US_ASCII)
    }
    private fun readUInt32LE(input: DataInputStream): Long {
        val a = input.readUnsignedByte().toLong()
        val b = input.readUnsignedByte().toLong()
        val c = input.readUnsignedByte().toLong()
        val d = input.readUnsignedByte().toLong()
        return a or (b shl 8) or (c shl 16) or (d shl 24)
    }
    private fun skipFully(input: DataInputStream, count: Long) {
        var remaining = count
        while (remaining > 0L) {
            val skipped = input.skip(remaining)
            if (skipped > 0L) remaining -= skipped
            else {
                if (input.read() == -1) throw EOFException("Fin de archivo dentro de un chunk")
                remaining--
            }
        }
    }
    private data class Candidate(
        val uri: Uri, val fileName: String, val folderName: String, val pathNames: List<String>
    )
}
