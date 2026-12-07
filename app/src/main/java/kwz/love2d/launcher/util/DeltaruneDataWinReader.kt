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

/**
 * Finds and validates GameMaker data.win containers without extracting or changing them.
 *
 * GameMaker files use an IFF-style FORM container. Each child chunk has a four-byte
 * identifier followed by a little-endian 32-bit payload length.
 */
object DeltaruneDataWinReader {

    private const val MAX_DIRECTORY_DEPTH = 6
    private const val MAX_VISITED_DOCUMENTS = 5000
    private const val MAX_CHUNKS = 128
    private const val MAX_FORM_SIZE = 2L * 1024L * 1024L * 1024L
    private val chapterPattern = Regex("chapter\\s*[_-]?(\\d+)", RegexOption.IGNORE_CASE)

    data class ScanResult(
        val chapters: List<DeltaruneChapter>,
        val rejectedFiles: List<String>
    )

    data class DataWinHeader(
        val formSizeBytes: Long,
        val chunkNames: List<String>
    ) {
        val hasGeneralInfo: Boolean
            get() = "GEN8" in chunkNames

        val hasBytecode: Boolean
            get() = "CODE" in chunkNames
    }

    suspend fun scan(context: Context, rootUri: Uri): ScanResult = withContext(Dispatchers.IO) {
        val root = DocumentFile.fromTreeUri(context, rootUri)
            ?: return@withContext ScanResult(emptyList(), emptyList())

        val candidates = mutableListOf<Candidate>()
        val rejected = mutableListOf<String>()
        val visited = intArrayOf(0)

        fun walk(directory: DocumentFile, ancestors: List<String>, depth: Int) {
            if (depth > MAX_DIRECTORY_DEPTH || visited[0] >= MAX_VISITED_DOCUMENTS) return
            val children = try {
                directory.listFiles()
            } catch (_: Exception) {
                return
            }

            for (child in children) {
                if (visited[0]++ >= MAX_VISITED_DOCUMENTS) break
                val name = child.name ?: continue
                if (name.startsWith(".")) continue

                if (child.isDirectory) {
                    walk(child, ancestors + name, depth + 1)
                } else if (isDataFileName(name)) {
                    val folder = ancestors.lastOrNull() ?: root.name.orEmpty()
                    candidates += Candidate(
                        uri = child.uri,
                        fileName = name,
                        folderName = folder,
                        pathNames = ancestors
                    )
                }
            }
        }

        // Include the selected folder itself when it is a chapter folder.
        walk(root, listOfNotNull(root.name), 0)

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
                    val chapterNumber = candidate.pathNames
                        .asReversed()
                        .firstNotNullOfOrNull { parseChapterNumber(it) }
                    val title = chapterNumber?.let { "DELTARUNE - Chapter $it" }
                        ?: "DELTARUNE - ${candidate.folderName}"
                    DeltaruneChapter(
                        title = title,
                        chapterNumber = chapterNumber,
                        folderName = candidate.folderName,
                        dataFileName = candidate.fileName,
                        dataUri = candidate.uri,
                        sizeBytes = size,
                        formSizeBytes = header.formSizeBytes,
                        chunkNames = header.chunkNames,
                        hasBytecode = header.hasBytecode
                    )
                }
            } catch (_: Exception) {
                rejected += candidate.fileName
                null
            }
        }.distinctBy { it.dataUri.toString() }
            .sortedWith(
                compareBy<DeltaruneChapter> { it.chapterNumber ?: Int.MAX_VALUE }
                    .thenBy { it.folderName.lowercase(Locale.ROOT) }
            )

        ScanResult(chapters, rejected.distinct())
    }

    /**
     * Reads only the FORM and chunk headers. Large texture/audio/code payloads are skipped,
     * so scanning a multi-gigabyte data.win does not load it into memory.
     */
    fun readHeader(input: InputStream, fileLength: Long = -1L): DataWinHeader {
        val data = DataInputStream(BufferedInputStream(input))
        val signature = readAscii(data, 4)
        require(signature == "FORM") { "No es un contenedor GameMaker FORM" }

        val formSize = readUInt32LE(data)
        require(formSize >= 8L) { "Tamaño FORM inválido" }
        require(formSize <= MAX_FORM_SIZE) { "El archivo supera el tamaño admitido" }
        if (fileLength > 0L) {
            require(formSize <= fileLength - 8L) { "El tamaño FORM supera el archivo" }
        }

        var consumed = 0L
        val chunks = ArrayList<String>()
        while (consumed < formSize) {
            require(chunks.size < MAX_CHUNKS) { "Demasiados chunks GameMaker" }
            require(formSize - consumed >= 8L) { "Cabecera de chunk incompleta" }

            val chunkName = readAscii(data, 4)
            require(chunkName.all { it in 'A'..'Z' || it in '0'..'9' }) {
                "Identificador de chunk inválido"
            }
            val chunkSize = readUInt32LE(data)
            require(chunkSize <= formSize - consumed - 8L) { "Chunk fuera de los límites de FORM" }

            chunks += chunkName
            skipFully(data, chunkSize)
            consumed += 8L + chunkSize
        }

        require(consumed == formSize) { "Estructura FORM incompleta" }
        return DataWinHeader(formSizeBytes = formSize, chunkNames = chunks)
    }

    private fun isDataFileName(name: String): Boolean {
        return name.equals("data.win", ignoreCase = true) ||
            name.equals("game.ios", ignoreCase = true) ||
            name.equals("game.unx", ignoreCase = true)
    }

    private fun parseChapterNumber(folderName: String): Int? {
        return chapterPattern.find(folderName)?.groupValues?.getOrNull(1)?.toIntOrNull()
    }

    private fun readAscii(input: DataInputStream, count: Int): String {
        val bytes = ByteArray(count)
        input.readFully(bytes)
        return bytes.toString(Charsets.US_ASCII)
    }

    private fun readUInt32LE(input: DataInputStream): Long {
        val b0 = input.readUnsignedByte().toLong()
        val b1 = input.readUnsignedByte().toLong()
        val b2 = input.readUnsignedByte().toLong()
        val b3 = input.readUnsignedByte().toLong()
        return b0 or (b1 shl 8) or (b2 shl 16) or (b3 shl 24)
    }

    private fun skipFully(input: DataInputStream, byteCount: Long) {
        var remaining = byteCount
        while (remaining > 0L) {
            val skipped = input.skip(remaining)
            if (skipped > 0L) {
                remaining -= skipped
            } else {
                if (input.read() == -1) throw EOFException("Fin de archivo dentro de un chunk")
                remaining--
            }
        }
    }

    private data class Candidate(
        val uri: Uri,
        val fileName: String,
        val folderName: String,
        val pathNames: List<String>
    )
}
