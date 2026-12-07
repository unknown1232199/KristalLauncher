package kwz.love2d.launcher

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import kwz.love2d.launcher.util.DeltaruneModManager
import org.json.JSONObject
import java.io.BufferedInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.zip.ZipInputStream

class DeltaruneModsActivity : AppCompatActivity() {
    private lateinit var content: LinearLayout
    private lateinit var status: TextView
    private var rootUri: Uri? = null
    private var selectedCategory = "Global"
    private var pendingCategory = "Global"
    private var refreshJob: Job? = null
    private var refreshGeneration = 0

    private val importPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val fileName = DocumentFile.fromSingleUri(this, uri)?.name.orEmpty()
            if (fileName.endsWith(".zip", true)) importArchive(uri, pendingCategory)
            else importSingleFile(uri, pendingCategory)
        }
    }

    private val folderPicker = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) importFolder(uri, pendingCategory)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        rootUri = getSharedPreferences("deltarune_reader", MODE_PRIVATE)
            .getString("selected_root_uri", null)?.let(Uri::parse)

        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        page.addView(TextView(this).apply {
            text = "DELTARUNE · MODS"
            textSize = 23f
        })
        status = TextView(this).apply {
            text = "Importá paquetes Deltamod, ZIPs normales o carpetas de mods y traducciones. Elegí Global o un capítulo. Los archivos originales no se modifican."
            textSize = 13f
            setPadding(0, dp(8), 0, dp(12))
        }
        page.addView(status)

        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        actions.addView(Button(this).apply {
            text = "Importar archivo / ZIP"
            setOnClickListener { chooseChapterForImport() }
        }, LinearLayout.LayoutParams(0, dp(48), 1f))
        actions.addView(Button(this).apply {
            text = "GameBanana"
            setOnClickListener { showGameBananaSearch() }
        }, LinearLayout.LayoutParams(0, dp(48), 1f))
        page.addView(actions)
        page.addView(Button(this).apply {
            text = "Importar carpeta o traducción"
            setOnClickListener { chooseChapterForFolderImport() }
        }, LinearLayout.LayoutParams(-1, dp(46)))

        val categories = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }
        categories.addView(Button(this).apply {
            text = "GLOBAL · Todos los capítulos"
            setOnClickListener {
                selectedCategory = "Global"
                refreshMods()
            }
        }, LinearLayout.LayoutParams(-1, dp(44)))
        val chapters = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        (1..5).forEach { chapter ->
            chapters.addView(Button(this).apply {
                text = "CH$chapter"
                setOnClickListener {
                    selectedCategory = "Chapter$chapter"
                    refreshMods()
                }
            }, LinearLayout.LayoutParams(0, dp(44), 1f))
        }
        categories.addView(chapters)
        page.addView(categories)

        val scroll = ScrollView(this)
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        scroll.addView(content)
        page.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(page)

        if (rootUri == null) {
            status.text = "Primero seleccioná la carpeta principal de DELTARUNE en la biblioteca."
        } else {
            ensureModFolders()
            refreshMods()
        }
    }

    private fun chooseChapterForImport() {
        val labels = arrayOf("Global · Capítulos 1–5", "Chapter1", "Chapter2", "Chapter3", "Chapter4", "Chapter5")
        AlertDialog.Builder(this)
            .setTitle("¿Dónde querés instalar el mod?")
            .setItems(labels) { _, which ->
                pendingCategory = if (which == 0) "Global" else "Chapter$which"
                importPicker.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream", "*/*"))
            }
            .show()
    }

    private fun chooseChapterForFolderImport() {
        val labels = arrayOf("Global · Capítulos 1–5", "Chapter1", "Chapter2", "Chapter3", "Chapter4", "Chapter5")
        AlertDialog.Builder(this)
            .setTitle("Elegí dónde instalar la carpeta")
            .setItems(labels) { _, which ->
                pendingCategory = if (which == 0) "Global" else "Chapter$which"
                folderPicker.launch(null)
            }
            .show()
    }

    private fun ensureModFolders() {
        val root = rootDocument() ?: return
        val mods = root.findFile("mods") ?: root.createDirectory("mods") ?: return
        if (mods.findFile("Global") == null) mods.createDirectory("Global")
        (1..5).forEach { chapter ->
            if (mods.findFile("Chapter$chapter") == null) mods.createDirectory("Chapter$chapter")
        }
    }

    private fun importArchive(uri: Uri, category: String) {
        lifecycleScope.launch {
            try {
                status.text = "Importando mod…"
                val importedName = withContext(Dispatchers.IO) { extractZip(uri, category) }
                status.text = "Mod importado: $importedName"
                selectedCategory = category
                refreshMods()
            } catch (error: Exception) {
                status.text = "No se pudo importar: ${error.message ?: error.javaClass.simpleName}"
            }
        }
    }

    private fun extractZip(uri: Uri, category: String): String {
        val chapterFolder = categoryDocument(category)
            ?: throw IllegalStateException("No se pudo crear mods/$category")
        val sourceName = DocumentFile.fromSingleUri(this, uri)?.name ?: "Mod importado.zip"
        val baseName = sanitize(sourceName.substringBeforeLast('.', sourceName))
        val uniqueName = uniqueFolderName(chapterFolder, baseName)
        val destination = chapterFolder.createDirectory(uniqueName)
            ?: throw IllegalStateException("No se pudo crear la carpeta del mod")

        var filesWritten = 0
        var totalBytes = 0L
        contentResolver.openInputStream(uri).use { raw ->
            requireNotNull(raw) { "No se pudo abrir el ZIP" }
            ZipInputStream(BufferedInputStream(raw)).use { zip ->
                var entry = zip.nextEntry
                while (entry != null) {
                    val path = entry.name.replace('\\', '/')
                    val parts = path.split('/').filter { it.isNotBlank() }
                    if (path.startsWith("/") || parts.any { it == ".." } || parts.any { it.startsWith(".") }) {
                        throw IllegalArgumentException("El ZIP contiene una ruta no permitida.")
                    }
                    if (parts.isNotEmpty()) {
                        var parent = destination
                        parts.dropLast(1).forEach { segment ->
                            parent = parent.findFile(segment) ?: parent.createDirectory(segment)
                                ?: throw IllegalStateException("No se pudo crear una carpeta")
                        }
                        val leaf = parts.last()
                        if (entry.isDirectory) {
                            if (parent.findFile(leaf) == null) parent.createDirectory(leaf)
                        } else {
                            require(!leaf.endsWith(".exe", true) && !leaf.endsWith(".dll", true) &&
                                !leaf.endsWith(".bat", true) && !leaf.endsWith(".ps1", true)) {
                                "El archivo ${leaf} no se importa por seguridad."
                            }
                            val output = parent.createFile("application/octet-stream", leaf)
                                ?: throw IllegalStateException("No se pudo crear $leaf")
                            contentResolver.openOutputStream(output.uri).use { stream ->
                                requireNotNull(stream)
                                val buffer = ByteArray(32 * 1024)
                                var read: Int
                                while (zip.read(buffer).also { read = it } >= 0) {
                                    totalBytes += read
                                    require(totalBytes <= MAX_IMPORT_BYTES) { "El ZIP supera el límite de 1 GB." }
                                    stream.write(buffer, 0, read)
                                }
                            }
                            filesWritten++
                        }
                    }
                    zip.closeEntry()
                    entry = zip.nextEntry
                }
            }
        }
        if (filesWritten == 0) {
            destination.delete()
            throw IllegalArgumentException("El ZIP no contiene archivos.")
        }
        flattenArchiveRoot(destination, baseName)
        val info = try {
            DeltaruneModManager.inspect(this, destination)
        } catch (error: Exception) {
            deleteRecursively(destination)
            throw IllegalArgumentException(error.message ?: "No se reconoció el contenido del mod.")
        }
        val metadata = JSONObject()
            .put("name", info.name)
            .put("version", info.version)
            .put("authors", info.authors)
            .put("packageID", info.packageId)
            .put("game", info.game)
            .put("targetVersion", info.targetVersion)
            .put("mergeSupport", info.mergeSupport)
            .put("category", category)
            .put("source", info.format)
            .put("enabled", false)
            .put("files", filesWritten)
            .put("operations", info.patches.size)
        destination.createFile("application/json", ".kristal-mod.json")?.let { file ->
            contentResolver.openOutputStream(file.uri)?.use { it.write(metadata.toString(2).toByteArray()) }
        }
        return uniqueName
    }

    private fun importSingleFile(uri: Uri, category: String) {
        lifecycleScope.launch {
            var destination: DocumentFile? = null
            try {
                status.text = "Importando archivo…"
                val importedName = withContext(Dispatchers.IO) {
                    val source = DocumentFile.fromSingleUri(this@DeltaruneModsActivity, uri)
                        ?: error("No se pudo abrir el archivo.")
                    val fileName = source.name ?: "mod.bin"
                    require(!fileName.endsWith(".exe", true) && !fileName.endsWith(".dll", true) &&
                        !fileName.endsWith(".bat", true) && !fileName.endsWith(".ps1", true)) {
                        "Ese tipo de archivo no se importa por seguridad."
                    }
                    require(source.length() <= MAX_IMPORT_BYTES) { "El archivo supera el límite de 1 GB." }
                    val parent = categoryDocument(category)
                        ?: error("No se pudo abrir mods/$category.")
                    val baseName = sanitize(fileName.substringBeforeLast('.', fileName))
                    destination = parent.createDirectory(uniqueFolderName(parent, baseName))
                        ?: error("No se pudo crear la carpeta del mod.")
                    val output = destination!!.createFile("application/octet-stream", fileName)
                        ?: error("No se pudo crear el archivo del mod.")
                    contentResolver.openInputStream(uri)?.use { input ->
                        contentResolver.openOutputStream(output.uri)?.use { stream -> input.copyTo(stream) }
                            ?: error("No se pudo guardar el archivo.")
                    } ?: error("No se pudo leer el archivo.")
                    val info = DeltaruneModManager.inspect(this@DeltaruneModsActivity, destination!!)
                    val metadata = JSONObject()
                        .put("name", info.name)
                        .put("version", info.version)
                        .put("authors", info.authors)
                        .put("game", info.game)
                        .put("category", category)
                        .put("source", info.format)
                        .put("files", info.patches.size)
                    destination!!.createFile("application/json", ".kristal-mod.json")?.let { file ->
                        contentResolver.openOutputStream(file.uri)?.use {
                            it.write(metadata.toString(2).toByteArray())
                        }
                    }
                    destination!!.name ?: baseName
                }
                status.text = "Archivo importado: $importedName"
                selectedCategory = category
                refreshMods()
            } catch (error: Exception) {
                destination?.let { deleteRecursively(it) }
                status.text = "No se pudo importar el archivo: ${error.message ?: error.javaClass.simpleName}"
            }
        }
    }

    private fun importFolder(uri: Uri, category: String) {
        lifecycleScope.launch {
            var destination: DocumentFile? = null
            try {
                status.text = "Importando carpeta…"
                val importedName = withContext(Dispatchers.IO) {
                    val source = DocumentFile.fromTreeUri(this@DeltaruneModsActivity, uri)
                        ?: error("No se pudo abrir la carpeta seleccionada.")
                    val parent = categoryDocument(category)
                        ?: error("No se pudo abrir mods/$category.")
                    val baseName = sanitize(source.name ?: "Mod importado")
                    destination = parent.createDirectory(uniqueFolderName(parent, baseName))
                        ?: error("No se pudo crear la carpeta del mod.")
                    source.listFiles().forEach { child ->
                        copyIntoModFolder(child, destination!!)
                    }
                    val info = DeltaruneModManager.inspect(this@DeltaruneModsActivity, destination!!)
                    val metadata = JSONObject()
                        .put("name", info.name)
                        .put("version", info.version)
                        .put("authors", info.authors)
                        .put("game", info.game)
                        .put("targetVersion", info.targetVersion)
                        .put("category", category)
                        .put("source", info.format)
                        .put("enabled", false)
                        .put("files", info.patches.size)
                    destination!!.createFile("application/json", ".kristal-mod.json")?.let { file ->
                        contentResolver.openOutputStream(file.uri)?.use {
                            it.write(metadata.toString(2).toByteArray())
                        }
                    }
                    destination!!.name ?: baseName
                }
                status.text = "Carpeta importada: $importedName"
                selectedCategory = category
                refreshMods()
            } catch (error: Exception) {
                destination?.let { deleteRecursively(it) }
                status.text = "No se pudo importar la carpeta: ${error.message ?: error.javaClass.simpleName}"
            }
        }
    }

    private fun copyIntoModFolder(source: DocumentFile, destination: DocumentFile) {
        val name = source.name ?: return
        require(!name.startsWith(".") && name != "..") { "La carpeta contiene un nombre no permitido." }
        require(!name.endsWith(".exe", true) && !name.endsWith(".dll", true) &&
            !name.endsWith(".bat", true) && !name.endsWith(".ps1", true)) {
            "El archivo $name no se importa por seguridad."
        }
        if (source.isDirectory) {
            val child = destination.createDirectory(name)
                ?: throw IllegalStateException("No se pudo crear $name")
            source.listFiles().forEach { copyIntoModFolder(it, child) }
        } else if (source.isFile) {
            val output = destination.createFile("application/octet-stream", name)
                ?: throw IllegalStateException("No se pudo copiar $name")
            contentResolver.openInputStream(source.uri)?.use { input ->
                contentResolver.openOutputStream(output.uri)?.use { stream -> input.copyTo(stream) }
                    ?: error("No se pudo escribir $name")
            } ?: error("No se pudo leer $name")
        }
    }

    private fun flattenArchiveRoot(destination: DocumentFile, archiveName: String) {
        val entries = destination.listFiles()
        if (entries.size != 1 || !entries[0].isDirectory) return
        val wrapper = entries[0]
        if (!wrapper.name.equals(archiveName, ignoreCase = true)) return
        wrapper.listFiles().forEach { child ->
            copyIntoModFolder(child, destination)
            deleteRecursively(child)
        }
        wrapper.delete()
    }

    private fun refreshMods() {
        val category = selectedCategory
        val generation = ++refreshGeneration
        refreshJob?.cancel()
        status.text = "Cargando mods de $category…"
        refreshJob = lifecycleScope.launch {
            val rows = withContext(Dispatchers.IO) {
                val folder = categoryDocument(category)
                folder?.listFiles()
                    ?.asSequence()
                    ?.filter { it.isDirectory && !it.name.orEmpty().startsWith(".") }
                    ?.mapNotNull { mod ->
                        val name = mod.name ?: return@mapNotNull null
                        val info = runCatching { DeltaruneModManager.inspect(this@DeltaruneModsActivity, mod) }.getOrNull()
                        val enabled = getSharedPreferences("deltarune_mods", MODE_PRIVATE)
                            .getBoolean(DeltaruneModManager.enabledKey(category, name), false)
                        Triple(mod, info, enabled)
                    }
                    ?.sortedBy { it.first.name.orEmpty().lowercase(Locale.ROOT) }
                    ?.toList()
                    .orEmpty()
            }
            if (generation != refreshGeneration || category != selectedCategory) return@launch
            content.removeAllViews()
            content.addView(TextView(this@DeltaruneModsActivity).apply {
                text = "$category · ${rows.size} mods"
                textSize = 18f
                setPadding(0, dp(12), 0, dp(8))
            })
            if (rows.isEmpty()) {
                content.addView(TextView(this@DeltaruneModsActivity).apply {
                    text = "Todavía no hay mods. Importá un ZIP o una carpeta."
                    setPadding(0, dp(8), 0, dp(8))
                })
            }
            rows.forEach { (mod, info, enabled) ->
                val modName = mod.name.orEmpty()
                val row = LinearLayout(this@DeltaruneModsActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                    background = getDrawable(android.R.drawable.dialog_holo_light_frame)
                }
                row.addView(TextView(this@DeltaruneModsActivity).apply {
                    text = info?.let { "${it.name} · ${it.version}" } ?: modName
                    textSize = 16f
                })
                row.addView(TextView(this@DeltaruneModsActivity).apply {
                    text = if (info == null) "No se pudo analizar este paquete" else {
                        val types = info.patches.groupBy { it.type }.entries.joinToString { "${it.key}: ${it.value.size}" }
                        "${if (enabled) "Activado" else "Desactivado"} · ${info.authors} · $types"
                    }
                    textSize = 12f
                })
                val buttons = LinearLayout(this@DeltaruneModsActivity).apply { orientation = LinearLayout.HORIZONTAL }
                buttons.addView(Button(this@DeltaruneModsActivity).apply {
                    text = if (enabled) "Desactivar" else "Activar"
                    isEnabled = info != null
                    setOnClickListener {
                        isEnabled = false
                        lifecycleScope.launch {
                            val saved = withContext(Dispatchers.IO) {
                                getSharedPreferences("deltarune_mods", MODE_PRIVATE).edit()
                                    .putBoolean(DeltaruneModManager.enabledKey(category, modName), !enabled)
                                    .commit()
                            }
                            if (!saved) {
                                status.text = "No se pudo guardar la selección de mods."
                            } else {
                                status.text = "Selección guardada."
                            }
                            refreshMods()
                        }
                    }
                }, LinearLayout.LayoutParams(0, dp(44), 1f))
                buttons.addView(Button(this@DeltaruneModsActivity).apply {
                    text = "Eliminar"
                    setOnClickListener { confirmDelete(mod) }
                }, LinearLayout.LayoutParams(0, dp(44), 1f))
                row.addView(buttons)
                content.addView(row, LinearLayout.LayoutParams(-1, -2).apply {
                    bottomMargin = dp(8)
                })
            }
            status.text = "Mods de $category"
        }
    }

    private fun confirmDelete(mod: DocumentFile) {
        AlertDialog.Builder(this)
            .setTitle("Eliminar mod")
            .setMessage("Se eliminará ${mod.name}. Los archivos originales del juego no se tocan.")
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Eliminar") { _, _ ->
                val key = DeltaruneModManager.enabledKey(selectedCategory, mod.name.orEmpty())
                getSharedPreferences("deltarune_mods", MODE_PRIVATE).edit().remove(key).apply()
                if (deleteRecursively(mod)) refreshMods()
                else Toast.makeText(this, "No se pudo eliminar el mod completo.", Toast.LENGTH_LONG).show()
            }
            .show()
    }

    private fun showGameBananaSearch() {
        val input = EditText(this).apply { hint = "Buscar mods de DELTARUNE" }
        AlertDialog.Builder(this)
            .setTitle("GameBanana · DELTARUNE")
            .setView(input)
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Buscar") { _, _ -> searchGameBanana(input.text.toString().trim()) }
            .show()
    }

    private fun searchGameBanana(query: String) {
        status.text = "Buscando en GameBanana…"
        lifecycleScope.launch {
            try {
                val results = withContext(Dispatchers.IO) { fetchGameBanana(query) }
                val labels = results.map { "${it.first} · ${it.second}" }.toTypedArray()
                if (results.isEmpty()) {
                    status.text = "GameBanana no devolvió resultados. Probá otra búsqueda."
                } else {
                    AlertDialog.Builder(this@DeltaruneModsActivity)
                        .setTitle("Resultados de GameBanana")
                        .setItems(labels) { _, which ->
                            try {
                                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(results[which].third)))
                            } catch (_: Exception) {
                                Toast.makeText(this@DeltaruneModsActivity, "No hay navegador disponible.", Toast.LENGTH_SHORT).show()
                            }
                        }
                        .setPositiveButton("Cerrar", null)
                        .show()
                    status.text = "${results.size} resultados. Elegí uno para abrir su página y descargar el archivo."
                }
            } catch (error: Exception) {
                status.text = "GameBanana no está disponible: ${error.message ?: "error de conexión"}"
            }
        }
    }

    private fun fetchGameBanana(query: String): List<Triple<String, String, String>> {
        val params = buildString {
            append("_nPage=1&_nPerpage=30")
            append("&_aFilters%5BGeneric_Game%5D=%7B20948%7D")
            if (query.isNotBlank()) append("&_sSearchString=" + URLEncoder.encode(query, "UTF-8"))
        }
        val connection = URL("https://gamebanana.com/apiv11/Mod/Index?$params").openConnection() as HttpURLConnection
        connection.connectTimeout = 15000
        connection.readTimeout = 20000
        connection.setRequestProperty("User-Agent", "KristalLauncher/0.19 (Android)")
        try {
            val json = connection.inputStream.bufferedReader().use { JSONObject(it.readText()) }
            val records = json.optJSONArray("_aRecords") ?: return emptyList()
            return (0 until records.length()).mapNotNull { index ->
                val item = records.optJSONObject(index) ?: return@mapNotNull null
                val name = item.optString("_sName", "DELTARUNE mod")
                val id = item.optLong("_idRow")
                if (id <= 0) return@mapNotNull null
                val author = item.optJSONObject("_aSubmitter")?.optString("_sName", "Autor desconocido")
                    ?: "Autor desconocido"
                Triple(name, author, "https://gamebanana.com/mods/$id")
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun uniqueFolderName(parent: DocumentFile, base: String): String {
        if (parent.findFile(base) == null) return base
        val suffix = " (importado)"
        if (parent.findFile(base + suffix) == null) return base + suffix
        var index = 2
        while (parent.findFile("$base$suffix $index") != null) index++
        return "$base$suffix $index"
    }

    private fun sanitize(value: String): String {
        return value.replace(Regex("[\\\\/:*?\"<>|]"), "_")
            .trim().trim('.').take(80).ifBlank { "Mod importado" }
    }

    private fun deleteRecursively(file: DocumentFile): Boolean {
        if (file.isDirectory) file.listFiles().forEach { child ->
            if (!deleteRecursively(child)) return false
        }
        return file.delete()
    }

    private fun rootDocument(): DocumentFile? =
        rootUri?.let { DocumentFile.fromTreeUri(this, it) }

    private fun categoryDocument(category: String): DocumentFile? {
        if (category != "Global" && category !in (1..5).map { "Chapter$it" }) return null
        val root = rootDocument() ?: return null
        val mods = root.findFile("mods") ?: root.createDirectory("mods") ?: return null
        return mods.findFile(category) ?: mods.createDirectory(category)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val MAX_IMPORT_BYTES = 1024L * 1024L * 1024L
    }
}
