package kwz.love2d.launcher.util

import android.content.Context
import android.net.Uri
import android.util.Xml
import androidx.documentfile.provider.DocumentFile
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

/** Android adapter for Deltamod Modding Standard revision 7. */
object DeltaruneModManager {
    private const val PREFS = "deltarune_mods"
    private const val ENABLED_PREFIX = "enabled:"
    private const val MAX_XML_BYTES = 1024 * 1024

    data class Patch(val type: String, val source: String, val target: String)
    data class ModInfo(
        val name: String, val version: String, val authors: String,
        val packageId: String, val game: String, val targetVersion: String,
        val mergeSupport: Boolean, val patches: List<Patch>
    )

    fun enabledKey(category: String, folderName: String) =
        ENABLED_PREFIX + category + ":" + folderName

    fun inspect(context: Context, modFolder: DocumentFile): ModInfo {
        require(modFolder.isDirectory) { "La carpeta del mod no es válida." }
        val meta = modFolder.findFile("meta.toml")
            ?: throw IllegalArgumentException("Falta meta.toml: no es un paquete Deltamod.")
        val xml = modFolder.findFile("modding.xml")
            ?: throw IllegalArgumentException("Falta modding.xml: no es un paquete Deltamod.")
        val fields = parseTomlFields(readText(context, meta, 256 * 1024))
        val game = fields["metadata.game"].orEmpty()
        require(game in setOf("toby.deltarune", "toby.deltarune.demo", "toby.deltarune.demolts")) {
            "Este paquete apunta a otro juego ($game)."
        }
        val patches = parseModdingXml(readText(context, xml, MAX_XML_BYTES))
        require(patches.isNotEmpty()) { "modding.xml no contiene operaciones válidas." }
        return ModInfo(
            fields["metadata.name"].orEmpty().ifBlank { modFolder.name ?: "Mod sin nombre" },
            fields["metadata.version"].orEmpty().ifBlank { "Sin versión" },
            fields["metadata.author"].orEmpty().ifBlank { "Autor desconocido" },
            fields["metadata.packageID"].orEmpty(), game,
            fields["deltaruneTargetVersion"].orEmpty(),
            fields["metadata.mergeSupport"]?.toBooleanStrictOrNull() ?: true,
            patches
        )
    }

    fun applyEnabledMods(
        context: Context, rootUri: Uri, chapterNumber: Int?, workingDirectory: File
    ): List<String> {
        val root = DocumentFile.fromTreeUri(context, rootUri)
            ?: error("No se puede acceder a la carpeta principal de DELTARUNE.")
        val modsRoot = root.findFile("mods") ?: return emptyList()
        val categories = buildList {
            add("Global")
            chapterNumber?.let { add("Chapter$it") }
        }
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val applied = mutableListOf<String>()
        categories.forEach { category ->
            val folder = modsRoot.findFile(category) ?: return@forEach
            folder.listFiles().filter { it.isDirectory && !it.name.orEmpty().startsWith(".") }
                .sortedBy { it.name.orEmpty().lowercase(Locale.ROOT) }
                .forEach modLoop@{ modFolder ->
                    val folderName = modFolder.name ?: return@modLoop
                    if (!prefs.getBoolean(enabledKey(category, folderName), false)) return@modLoop
                    val info = inspect(context, modFolder)
                    val applicable = info.patches.filter { patchTargetsChapter(it.target, chapterNumber) }
                    applicable.forEach { patch ->
                        when (patch.type) {
                            "override", "copy" -> copyOverride(context, modFolder, patch, workingDirectory, chapterNumber)
                            "xdelta" -> error("El mod ${info.name} usa Xdelta. El motor Android aún no está integrado; se canceló el inicio para no ignorar el parche.")
                            "g3mpatch" -> error("El mod ${info.name} usa G3M Patch. El motor Android aún no está integrado; se canceló el inicio.")
                            "csx" -> error("El mod ${info.name} usa CSX/UTMT, que todavía no tiene runtime Android.")
                            else -> error("Operación no compatible: ${patch.type}")
                        }
                    }
                    if (applicable.isNotEmpty()) applied += info.name
                }
        }
        return applied
    }

    private fun copyOverride(
        context: Context, modFolder: DocumentFile, patch: Patch,
        workingDirectory: File, chapterNumber: Int?
    ) {
        val source = findRelative(modFolder, patch.source)
            ?: error("No existe el archivo del mod: ${patch.source}")
        val targetPath = targetForChapter(patch.target, chapterNumber) ?: return
        val target = File(workingDirectory, targetPath)
        val root = workingDirectory.canonicalFile
        require(target.canonicalFile.path.startsWith(root.path + File.separator)) {
            "Destino fuera del capítulo: ${patch.target}"
        }
        target.parentFile?.let { if (!it.exists() && !it.mkdirs()) error("No se pudo crear ${it.path}") }
        context.contentResolver.openInputStream(source.uri)?.use { input ->
            FileOutputStream(target).use { output -> input.copyTo(output) }
        } ?: error("No se pudo leer ${patch.source}")
    }

    private fun patchTargetsChapter(target: String, chapterNumber: Int?): Boolean {
        val match = Regex("""chapter\s*[_-]?(\d+)_windows""", RegexOption.IGNORE_CASE).find(target)
        return match == null || chapterNumber == null || match.groupValues[1].toIntOrNull() == chapterNumber
    }

    private fun targetForChapter(target: String, chapterNumber: Int?): String? {
        val safe = safeRelativePath(target)
        val first = safe.substringBefore('/')
        val match = Regex("""chapter\s*[_-]?(\d+)_windows""", RegexOption.IGNORE_CASE).matchEntire(first)
        if (match != null) {
            if (chapterNumber == null || match.groupValues[1].toIntOrNull() != chapterNumber) return null
            return safe.substringAfter('/', "").takeIf { it.isNotBlank() }
        }
        return safe
    }

    private fun findRelative(root: DocumentFile, path: String): DocumentFile? {
        var current = root
        safeRelativePath(path).split('/').forEach { current = current.findFile(it) ?: return null }
        return current.takeIf { it.isFile }
    }

    private fun safeRelativePath(raw: String): String {
        val path = raw.removePrefix("./").replace('\\', '/')
        require(path.isNotBlank() && !path.startsWith('/') && !path.contains(':')) {
            "Ruta absoluta o vacía no permitida: $raw"
        }
        val segments = path.split('/')
        require(segments.none { it.isBlank() || it == "." || it == ".." || it.startsWith(".") }) {
            "Ruta no permitida: $raw"
        }
        return segments.joinToString("/")
    }

    private fun parseModdingXml(source: String): List<Patch> {
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput("<modding>$source</modding>".reader())
        val patches = mutableListOf<Patch>()
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG && parser.name.equals("patch", true)) {
                val type = parser.getAttributeValue(null, "type")?.lowercase(Locale.ROOT)
                    ?: throw IllegalArgumentException("Una operación no tiene type.")
                val from = parser.getAttributeValue(null, "patch")
                    ?: throw IllegalArgumentException("Una operación no tiene patch.")
                val to = parser.getAttributeValue(null, "to")
                    ?: throw IllegalArgumentException("Una operación no tiene to.")
                require(type in setOf("override", "copy", "xdelta", "g3mpatch", "csx")) {
                    "Tipo de operación desconocido: $type"
                }
                patches += Patch(type, safeRelativePath(from), safeRelativePath(to))
            }
            event = parser.next()
        }
        return patches
    }

    private fun parseTomlFields(source: String): Map<String, String> {
        val result = linkedMapOf<String, String>()
        var section = ""
        source.lineSequence().forEach { raw ->
            val line = raw.substringBefore('#').trim()
            if (line.isBlank()) return@forEach
            if (line.startsWith("[[") && line.endsWith("]]")) {
                section = line.removePrefix("[[").removeSuffix("]]").trim()
                return@forEach
            }
            if (line.startsWith("[") && line.endsWith("]")) {
                section = line.removePrefix("[").removeSuffix("]").trim()
                return@forEach
            }
            val split = line.indexOf('=')
            if (split <= 0) return@forEach
            val key = line.substring(0, split).trim()
            if (section == "neededFiles") return@forEach
            val fullKey = if (section.isBlank()) key else "$section.$key"
            result[fullKey] = parseTomlValue(line.substring(split + 1).trim())
        }
        return result
    }

    private fun parseTomlValue(value: String): String {
        val text = value.trim()
        if (text.startsWith("[") && text.endsWith("]")) {
            return Regex("\"([^\"]*)\"").findAll(text).joinToString(", ") { it.groupValues[1] }
        }
        return if (text.startsWith("\"") && text.endsWith("\"") && text.length >= 2)
            text.substring(1, text.length - 1) else text
    }

    private fun readText(context: Context, file: DocumentFile, limit: Int): String {
        val bytes = context.contentResolver.openInputStream(file.uri)?.use { input ->
            val output = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            var total = 0
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                total += count
                require(total <= limit) { "El manifiesto supera el tamaño permitido." }
                output.write(buffer, 0, count)
            }
            output.toByteArray()
        } ?: error("No se pudo leer ${file.name}")
        return bytes.toString(Charsets.UTF_8)
    }
}
