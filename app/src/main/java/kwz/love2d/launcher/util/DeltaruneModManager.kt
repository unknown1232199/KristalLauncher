package kwz.love2d.launcher.util

import android.content.Context
import android.net.Uri
import android.util.Xml
import androidx.documentfile.provider.DocumentFile
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/** Android-native adapter for Deltamod Revision 7 and ordinary loose DELTARUNE mods. */
object DeltaruneModManager {
    private const val PREFS = "deltarune_mods"
    private const val ENABLED_PREFIX = "enabled:"
    private const val MAX_XML_BYTES = 1024 * 1024
    private data class CachedInfo(val modified: Long, val length: Long, val info: ModInfo)
    private val infoCache = ConcurrentHashMap<String, CachedInfo>()

    data class Patch(val type: String, val source: String, val target: String)
    data class ModInfo(
        val name: String, val version: String, val authors: String,
        val packageId: String, val game: String, val targetVersion: String,
        val mergeSupport: Boolean, val patches: List<Patch>, val format: String
    )

    fun enabledKey(category: String, folderName: String) =
        ENABLED_PREFIX + category + ":" + folderName

    fun inspect(context: Context, modFolder: DocumentFile): ModInfo {
        require(modFolder.isDirectory) { "La carpeta del mod no es válida." }
        val key = modFolder.uri.toString()
        val modified = modFolder.lastModified()
        val length = modFolder.length()
        infoCache[key]?.let { cached ->
            if (cached.modified == modified && cached.length == length) return cached.info
        }
        val info = inspectUncached(context, modFolder)
        infoCache[key] = CachedInfo(modified, length, info)
        return info
    }

    fun invalidate(modFolder: DocumentFile) {
        infoCache.remove(modFolder.uri.toString())
    }

    private fun inspectUncached(context: Context, modFolder: DocumentFile): ModInfo {
        val meta = modFolder.findFile("meta.toml")
        val xml = modFolder.findFile("modding.xml")
        if (meta == null && xml == null) return inspectLoose(context, modFolder)
        require(meta != null && xml != null) {
            "El paquete está incompleto: debe incluir meta.toml y modding.xml, o ser un mod de archivos sueltos."
        }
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
            patches, "Deltamod"
        )
    }

    /** Imports a traditional mod folder/ZIP by interpreting its files as chapter overrides. */
    fun inspectLoose(context: Context, modFolder: DocumentFile): ModInfo {
        val files = mutableListOf<Patch>()
        collectLooseFiles(modFolder, "", files)
        require(files.isNotEmpty()) { "La carpeta no contiene archivos de mod." }
        return ModInfo(
            modFolder.name ?: "Mod local", "Mod local", "Autor no especificado",
            "", "toby.deltarune", "", false, files, "Archivos sueltos"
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
                            "xdelta" -> applyXdelta(context, modFolder, patch, workingDirectory, chapterNumber)
                            "g3mpatch" -> error("El mod ${info.name} usa G3M Patch. El motor G3M Android todavía no está integrado.")
                            "csx" -> error("El mod ${info.name} usa CSX/UTMT, que todavía no tiene runtime Android.")
                            else -> error("Operación no compatible: ${patch.type}")
                        }
                    }
                    if (applicable.isNotEmpty()) applied += info.name
                }
        }
        return applied
    }

    private fun applyXdelta(
        context: Context, modFolder: DocumentFile, patch: Patch,
        workingDirectory: File, chapterNumber: Int?
    ) {
        val source = findRelative(modFolder, patch.source)
            ?: error("No existe el parche Xdelta: ${patch.source}")
        val targetPath = targetForChapter(patch.target, chapterNumber) ?: return
        val target = File(workingDirectory, targetPath)
        val root = workingDirectory.canonicalFile
        require(target.canonicalFile.path.startsWith(root.path + File.separator)) {
            "Destino Xdelta fuera del capítulo: ${patch.target}"
        }
        require(target.isFile) { "No existe el archivo base para Xdelta: $targetPath" }
        val patchDirectory = File(workingDirectory, ".kristal-patches")
        if (!patchDirectory.exists() && !patchDirectory.mkdirs()) error("No se pudo preparar el parche temporal.")
        val patchFile = File(patchDirectory, "patch-${System.nanoTime()}.xdelta")
        val outputFile = File(patchDirectory, "result-${System.nanoTime()}.win")
        val backupFile = File(patchDirectory, "backup-${System.nanoTime()}.win")
        try {
            context.contentResolver.openInputStream(source.uri)?.use { input ->
                FileOutputStream(patchFile).use { output -> input.copyTo(output) }
            } ?: error("No se pudo leer el parche Xdelta.")
            val result = XdeltaNative.applyPatch(
                patchFile.absolutePath, target.absolutePath, outputFile.absolutePath
            )
            require(result == 0 && outputFile.isFile && outputFile.length() > 0L) {
                if (result == -100) {
                    "La biblioteca Xdelta de Android no está disponible en esta compilación."
                } else {
                    "Xdelta falló (código $result): ${XdeltaNative.lastError()} El archivo base se conservó."
                }
            }
            require(target.renameTo(backupFile)) { "No se pudo proteger el archivo base antes del reemplazo." }
            if (!outputFile.renameTo(target)) {
                backupFile.renameTo(target)
                error("No se pudo reemplazar el archivo con el resultado Xdelta.")
            }
            backupFile.delete()
        } finally {
            patchFile.delete()
            outputFile.delete()
            if (backupFile.exists() && !target.exists()) backupFile.renameTo(target)
            else backupFile.delete()
        }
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

    private fun collectLooseFiles(folder: DocumentFile, prefix: String, output: MutableList<Patch>) {
        folder.listFiles().forEach { child ->
            val name = child.name ?: return@forEach
            if (name.startsWith(".") || name == "meta.toml" || name == "modding.xml" ||
                name == ".kristal-mod.json") return@forEach
            val path = if (prefix.isEmpty()) name else "$prefix/$name"
            if (child.isDirectory) {
                collectLooseFiles(child, path, output)
            } else if (child.isFile) {
                val lower = path.lowercase(Locale.ROOT)
                val type = when {
                    lower.endsWith(".xdelta") || lower.endsWith(".vcdiff") -> "xdelta"
                    lower.endsWith(".g3mpatch") -> "g3mpatch"
                    lower.endsWith(".csx") -> "csx"
                    else -> "override"
                }
                val fileName = path.substringAfterLast('/')
                val target = when {
                    type != "override" -> inferPatchTarget(path)
                    fileName.equals("data.win", true) -> path
                    fileName.endsWith(".win", true) -> inferPatchTarget(path)
                    else -> path
                }
                output += Patch(type, safeRelativePath(path), safeRelativePath(target))
            }
        }
    }

    private fun inferPatchTarget(path: String): String {
        val withoutPatchExtension = path.replace(Regex("""(?i)\.(xdelta|vcdiff|g3mpatch|csx)$"""), "")
        val fileName = withoutPatchExtension.substringAfterLast('/')

        // A patch named "sprite.png.xdelta" targets sprite.png, not data.win.
        // This also keeps chapter-specific visual/audio assets in their own paths.
        if (fileName.equals("data.win", true) || fileName.contains('.')) {
            return withoutPatchExtension
        }

        val segments = withoutPatchExtension.replace('\\', '/').split('/')
        val chapterIndex = segments.indexOfFirst {
            Regex("""chapter\s*[_-]?\d+(?:_windows)?""", RegexOption.IGNORE_CASE).matches(it)
        }
        return if (chapterIndex >= 0) {
            segments.take(chapterIndex + 1).joinToString("/") + "/data.win"
        } else {
            "data.win"
        }
    }

    private fun chapterPrefixNumber(path: String): Int? {
        val first = path.replace('\\', '/').substringBefore('/')
        val match = Regex("""chapter\s*[_-]?(\d+)(?:_windows)?""", RegexOption.IGNORE_CASE)
            .matchEntire(first) ?: return null
        return match.groupValues[1].toIntOrNull()
    }

    private fun patchTargetsChapter(target: String, chapterNumber: Int?): Boolean {
        val targetChapter = chapterPrefixNumber(target)
        return targetChapter == null || chapterNumber == null || targetChapter == chapterNumber
    }

    private fun targetForChapter(target: String, chapterNumber: Int?): String? {
        val safe = safeRelativePath(target)
        val first = safe.substringBefore('/')
        val targetChapter = chapterPrefixNumber(safe)
        if (targetChapter != null) {
            if (chapterNumber == null || targetChapter != chapterNumber) return null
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
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false)
        val xmlBody = source.removePrefix("\uFEFF")
            .replace(Regex("""^\s*<\?xml[^?]*\?>""", RegexOption.IGNORE_CASE), "")
            .trim()
        parser.setInput("<modding>$xmlBody</modding>".reader())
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
