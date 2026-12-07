package kwz.love2d.launcher

import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.lifecycleScope
import kwz.love2d.launcher.model.DeltaruneChapter
import kwz.love2d.launcher.util.DeltaruneDataWinReader
import kwz.love2d.launcher.util.DeltaruneModManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject

/** DELTARUNE chapter launcher backed by the embedded gmRunner runtime. */
class DeltaruneLibraryActivity : AppCompatActivity() {

    private lateinit var statusView: TextView
    private lateinit var resultsContainer: LinearLayout
    private lateinit var lastSessionButton: Button
    private var selectedRoot: Uri? = null
    private var chapters: List<DeltaruneChapter> = emptyList()

    private val folderPicker = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            val read = Intent.FLAG_GRANT_READ_URI_PERMISSION
            val write = Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            try {
                contentResolver.takePersistableUriPermission(uri, read or write)
            } catch (_: SecurityException) {
                try {
                    contentResolver.takePersistableUriPermission(uri, read)
                } catch (_: SecurityException) {
                    statusView.text = "No se pudo guardar el permiso de lectura."
                    return@registerForActivityResult
                }
            }
            selectedRoot = uri
            getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putString(KEY_ROOT_URI, uri.toString()).apply()
            scanSelectedFolder()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.rgb(14, 20, 34)
        window.navigationBarColor = Color.rgb(14, 20, 34)

        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(12))
            setBackgroundColor(Color.rgb(14, 20, 34))
        }
        page.addView(TextView(this).apply {
            text = "DELTARUNE"
            textSize = 28f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
        })
        page.addView(TextView(this).apply {
            text = "CHAPTER SELECT"
            textSize = 11f
            letterSpacing = .18f
            setTextColor(Color.rgb(111, 169, 245))
            setPadding(0, dp(3), 0, dp(12))
        })

        statusView = TextView(this).apply {
            text = "Seleccioná la carpeta principal de DELTARUNE."
            textSize = 13f
            setTextColor(Color.rgb(190, 201, 220))
            setPadding(0, 0, 0, dp(12))
        }
        page.addView(statusView)

        lastSessionButton = Button(this).apply {
            text = "ÚLTIMA SESIÓN  ·  Todavía no hay una partida reciente"
            isAllCaps = false
            isEnabled = false
            setTextColor(Color.WHITE)
            background = rounded(Color.rgb(42, 112, 205), dp(14))
            setOnClickListener {
                val lastUri = getSharedPreferences(PREFS, MODE_PRIVATE)
                    .getString(KEY_LAST_CHAPTER_URI, null)
                val chapter = chapters.firstOrNull { it.dataUri.toString() == lastUri }
                if (chapter != null) launchChapter(chapter, this)
                else statusView.text = "La última sesión ya no está disponible. Elegí un capítulo de la lista."
            }
        }
        page.addView(lastSessionButton, matchWrap().apply { bottomMargin = dp(10) })

        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        actions.addView(Button(this).apply {
            text = "Seleccionar carpeta"
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = rounded(Color.rgb(34, 48, 72), dp(12))
            setOnClickListener { folderPicker.launch(selectedRoot) }
        }, LinearLayout.LayoutParams(0, dp(48), 1f))
        actions.addView(Button(this).apply {
            text = "Mods"
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = rounded(Color.rgb(34, 48, 72), dp(12))
            setOnClickListener {
                if (selectedRoot == null) statusView.text = "Primero seleccioná la carpeta principal."
                else startActivity(Intent(this@DeltaruneLibraryActivity, DeltaruneModsActivity::class.java))
            }
        }, LinearLayout.LayoutParams(dp(100), dp(48)).apply { leftMargin = dp(8) })
        page.addView(actions)

        page.addView(TextView(this).apply {
            text = "TODOS LOS CAPÍTULOS"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = .12f
            setTextColor(Color.rgb(157, 178, 208))
            setPadding(0, dp(22), 0, dp(10))
        })

        resultsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            addView(resultsContainer)
        }
        page.addView(scroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        ))
        setContentView(page)

        selectedRoot = getSharedPreferences(PREFS, MODE_PRIVATE)
            .getString(KEY_ROOT_URI, null)?.let(Uri::parse)
        if (selectedRoot != null) scanSelectedFolder() else updateLastSessionButton()
    }

    private fun scanSelectedFolder() {
        val uri = selectedRoot ?: return
        val cached = loadCachedChapters(uri)
        chapters = cached
        resultsContainer.removeAllViews()
        if (cached.isNotEmpty()) {
            cached.forEach(::addChapterCard)
            statusView.text = "Se recuperaron ${cached.size} capítulos guardados. Comprobando cambios…"
            updateLastSessionButton()
        } else {
            statusView.text = "Analizando todos los capítulos…"
        }
        lifecycleScope.launch {
            try {
                val result = DeltaruneDataWinReader.scan(this@DeltaruneLibraryActivity, uri)
                if (result.chapters.isEmpty() && cached.isNotEmpty()) {
                    statusView.text = "No se pudo actualizar la carpeta. Se conserva la lista guardada."
                    updateLastSessionButton()
                    return@launch
                }
                chapters = result.chapters
                saveCachedChapters(uri, chapters)
                resultsContainer.removeAllViews()
                statusView.text = if (chapters.isEmpty()) {
                    "No se encontraron capítulos válidos."
                } else {
                    "Se detectaron ${chapters.size} capítulos. Elegí uno o continuá tu última sesión."
                }
                chapters.forEach(::addChapterCard)
                updateLastSessionButton()
                if (result.rejectedFiles.isNotEmpty()) {
                    resultsContainer.addView(TextView(this@DeltaruneLibraryActivity).apply {
                        text = "Archivos ignorados: ${result.rejectedFiles.joinToString()}"
                        textSize = 12f
                        setTextColor(Color.LTGRAY)
                        setPadding(dp(4), dp(10), dp(4), dp(10))
                    })
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: SecurityException) {
                statusView.text = if (cached.isNotEmpty()) {
                    "Se muestran los capítulos guardados, pero Android no permite abrir la carpeta. Volvé a seleccionarla para actualizar."
                } else "Se perdió el permiso. Volvé a seleccionar la carpeta."
            } catch (error: Exception) {
                statusView.text = if (cached.isNotEmpty()) {
                    "No se pudo actualizar la carpeta. Se conserva la lista guardada."
                } else "Error al analizar: ${error.message ?: error.javaClass.simpleName}"
            }
        }
    }

    private fun saveCachedChapters(rootUri: Uri, items: List<DeltaruneChapter>) {
        val array = JSONArray()
        items.forEach { chapter ->
            array.put(JSONObject().apply {
                put("title", chapter.title)
                put("chapterNumber", chapter.chapterNumber ?: JSONObject.NULL)
                put("folderName", chapter.folderName)
                put("dataFileName", chapter.dataFileName)
                put("dataUri", chapter.dataUri.toString())
                put("sizeBytes", chapter.sizeBytes)
                put("formSizeBytes", chapter.formSizeBytes)
                put("chunkNames", JSONArray(chapter.chunkNames))
                put("hasBytecode", chapter.hasBytecode)
                put("pathNames", JSONArray(chapter.pathNames))
            })
        }
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putString(KEY_SCAN_ROOT_URI, rootUri.toString())
            .putString(KEY_SCAN_CACHE, array.toString())
            .apply()
    }

    private fun loadCachedChapters(rootUri: Uri): List<DeltaruneChapter> {
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        if (prefs.getString(KEY_SCAN_ROOT_URI, null) != rootUri.toString()) return emptyList()
        val raw = prefs.getString(KEY_SCAN_CACHE, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            List(array.length()) { index ->
                val item = array.getJSONObject(index)
                val number = item.opt("chapterNumber").let {
                    if (it == null || it == JSONObject.NULL) null else (it as Number).toInt()
                }
                DeltaruneChapter(
                    title = item.getString("title"),
                    chapterNumber = number,
                    folderName = item.getString("folderName"),
                    dataFileName = item.getString("dataFileName"),
                    dataUri = Uri.parse(item.getString("dataUri")),
                    sizeBytes = item.getLong("sizeBytes"),
                    formSizeBytes = item.getLong("formSizeBytes"),
                    chunkNames = item.getJSONArray("chunkNames").let { values ->
                        List(values.length()) { values.getString(it) }
                    },
                    hasBytecode = item.getBoolean("hasBytecode"),
                    pathNames = item.getJSONArray("pathNames").let { values ->
                        List(values.length()) { values.getString(it) }
                    }
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun updateLastSessionButton() {
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        val lastUri = prefs.getString(KEY_LAST_CHAPTER_URI, null)
        val lastTitle = prefs.getString(KEY_LAST_CHAPTER_TITLE, null)
        val available = chapters.firstOrNull { it.dataUri.toString() == lastUri }
        lastSessionButton.isEnabled = available != null
        lastSessionButton.text = if (available != null) {
            "▶  ÚLTIMA SESIÓN\nContinuar ${available.title}"
        } else if (lastTitle != null) {
            "ÚLTIMA SESIÓN\n${lastTitle} · No encontrado"
        } else {
            "ÚLTIMA SESIÓN\nTodavía no jugaste ningún capítulo"
        }
        lastSessionButton.alpha = if (available != null) 1f else .65f
    }

    private fun addChapterCard(chapter: DeltaruneChapter) {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(15), dp(13), dp(15), dp(13))
            background = rounded(Color.rgb(27, 39, 59), dp(14), Color.rgb(49, 69, 98))
        }
        card.addView(TextView(this).apply {
            text = chapter.title
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
        })
        card.addView(TextView(this).apply {
            text = buildString {
                append(chapter.folderName)
                append("  ·  ")
                append(chapter.dataFileName)
                append("\n")
                append(String.format(Locale.ROOT, "%.1f MB", chapter.sizeBytes / (1024f * 1024f)))
                append("  ·  Bytecode: ")
                append(if (chapter.hasBytecode) "disponible" else "ausente (YYC)")
            }
            textSize = 12f
            setTextColor(Color.rgb(174, 190, 213))
            setPadding(0, dp(6), 0, dp(10))
        })
        card.addView(Button(this).apply {
            text = if (chapter.hasBytecode) "JUGAR" else "NO COMPATIBLE (YYC)"
            isAllCaps = false
            isEnabled = chapter.hasBytecode
            setTextColor(Color.WHITE)
            background = rounded(Color.rgb(48, 119, 211), dp(10))
            setOnClickListener { launchChapter(chapter, this) }
        }, matchWrap())
        resultsContainer.addView(card, matchWrap().apply { bottomMargin = dp(10) })
    }

    private fun launchChapter(chapter: DeltaruneChapter, button: Button) {
        val rootUri = selectedRoot ?: return
        button.isEnabled = false
        button.text = "ABRIENDO…"
        statusView.text = "Preparando ${chapter.title}…"
        lifecycleScope.launch {
            try {
                val gameDirectory = withContext(Dispatchers.IO) {
                    copyChapterTree(rootUri, chapter)
                }
                startActivity(
                    Intent(this@DeltaruneLibraryActivity, org.gmrunner.app.GameActivity::class.java)
                        .putExtra(org.gmrunner.app.GameActivity.EXTRA_GAME, gameDirectory.absolutePath)
                )
                getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                    .putString(KEY_LAST_CHAPTER_URI, chapter.dataUri.toString())
                    .putString(KEY_LAST_CHAPTER_TITLE, chapter.title)
                    .apply()
                updateLastSessionButton()
                statusView.text = "Última sesión: ${chapter.title}"
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                statusView.text = "No se pudo iniciar: ${error.message ?: error.javaClass.simpleName}"
            } finally {
                button.isEnabled = chapter.hasBytecode
                button.text = if (chapter.hasBytecode) "JUGAR" else "NO COMPATIBLE (YYC)"
            }
        }
    }

    private fun copyChapterTree(rootUri: Uri, chapter: DeltaruneChapter): File {
        val base = File(getExternalFilesDir(null) ?: filesDir, "gmrunner")
        if (!base.exists() && !base.mkdirs()) error("No se pudo crear la carpeta del motor")
        val folderName = chapter.chapterNumber?.let { "Chapter$it" }
            ?: chapter.folderName.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "Game" }
        val destination = File(base, folderName)
        val marker = File(base, ".$folderName.mods-state")
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        val preparedKey = preparedSignatureKey(rootUri, folderName)
        val readyData = File(destination, chapter.dataFileName)

        val source = runCatching {
            var folder = DocumentFile.fromTreeUri(this, rootUri)
                ?: error("Android no pudo abrir la carpeta seleccionada")
            chapter.pathNames.forEach { segment ->
                folder = folder.findFile(segment) ?: error("No se encontró la carpeta $segment")
            }
            require(folder.isDirectory) { "La carpeta del capítulo no es válida" }
            folder
        }.getOrNull()

        if (source == null) {
            val savedSignature = prefs.getString(preparedKey, null)
            if (destination.isDirectory && readyData.isFile && marker.isFile &&
                !savedSignature.isNullOrBlank() &&
                runCatching { marker.readText() == savedSignature }.getOrDefault(false)
            ) {
                ensureGamepadConfig(destination)
                return destination
            }
            error("No se pudo abrir la carpeta original y no hay una copia preparada válida. Volvé a seleccionar la carpeta de DELTARUNE.")
        }

        val signature = chapterWorkSignature(rootUri, source, chapter)
        if (destination.isDirectory && readyData.isFile && marker.isFile &&
            runCatching { marker.readText() == signature }.getOrDefault(false)
        ) {
            ensureGamepadConfig(destination)
            return destination
        }

        if (destination.exists() && !destination.deleteRecursively()) {
            error("No se pudo limpiar la copia anterior")
        }
        if (!destination.mkdirs()) error("No se pudo crear la carpeta del capítulo")
        copyDocument(source, destination)

        val gameRoot = DocumentFile.fromTreeUri(this, rootUri)
            ?: error("No se puede abrir la carpeta principal")
        val musicFolder = gameRoot.listFiles().firstOrNull {
            it.isDirectory && it.name.equals("mus", ignoreCase = true)
        }
        if (musicFolder != null) copyDocument(musicFolder, File(destination, "mus"))

        require(File(destination, chapter.dataFileName).isFile) {
            "No se copió el archivo principal del juego"
        }
        try {
            DeltaruneModManager.applyEnabledMods(this, rootUri, chapter.chapterNumber, destination)
            val patchedData = File(destination, chapter.dataFileName)
            patchedData.inputStream().use { input ->
                val header = DeltaruneDataWinReader.readHeader(input, patchedData.length())
                require(header.hasGeneralInfo && header.hasBytecode) {
                    "El mod dejó un data.win incompatible. Se descartó la copia de trabajo."
                }
            }
            ensureGamepadConfig(destination)
            marker.writeText(signature)
            check(prefs.edit().putString(preparedKey, signature).commit()) {
                "No se pudo guardar el estado de la copia preparada."
            }
        } catch (error: Exception) {
            destination.deleteRecursively()
            marker.delete()
            prefs.edit().remove(preparedKey).apply()
            throw error
        }
        return destination
    }

    private fun ensureGamepadConfig(gameDirectory: File) {
        val config = File(gameDirectory, "gmrunner.ini")
        val marker = "# KristalLauncher touchscreen defaults"

        if (config.isFile) {
            val existing = config.readText()
            val isLauncherConfig = existing.startsWith(marker) ||\n                existing.startsWith("# KristalLauncher default touchscreen controls for DELTARUNE.")\n            if (!isLauncherConfig) {
                if (!Regex("(?m)^\\s*touch_controls\\s*=").containsMatchIn(existing)) {
                    config.appendText("\ntouch_controls = on\n")
                }
                return
            }
        }

        config.writeText(
            """
            # KristalLauncher touchscreen defaults
            # Keep GMRunner's per-game key detection enabled for movement.
            touch_controls = on
            """.trimIndent() + "\n"
        )
    }

    private fun preparedSignatureKey(rootUri: Uri, folderName: String): String {
        val value = "$rootUri|$folderName".toByteArray(Charsets.UTF_8)
        val digest = MessageDigest.getInstance("SHA-256").digest(value)
        return "prepared:" + digest.joinToString("") { "%02x".format(it) }
    }

    private fun chapterWorkSignature(rootUri: Uri, source: DocumentFile, chapter: DeltaruneChapter): String {
        val parts = mutableListOf(
            rootUri.toString(),
            chapter.folderName,
            chapter.dataFileName,
            source.lastModified().toString(),
            source.length().toString()
        )
        val data = source.findFile(chapter.dataFileName)
        parts += data?.lastModified()?.toString().orEmpty()
        parts += data?.length()?.toString().orEmpty()

        val root = DocumentFile.fromTreeUri(this, rootUri)
        val mods = root?.findFile("mods")
        val prefs = getSharedPreferences("deltarune_mods", MODE_PRIVATE)
        val categories = buildList {
            add("Global")
            chapter.chapterNumber?.let { add("Chapter$it") }
        }
        categories.forEach { category ->
            val folder = mods?.findFile(category) ?: return@forEach
            folder.listFiles().asSequence()
                .filter { it.isDirectory && !it.name.orEmpty().startsWith(".") }
                .sortedBy { it.name.orEmpty().lowercase(Locale.ROOT) }
                .forEach { mod ->
                    val name = mod.name.orEmpty()
                    if (prefs.getBoolean(DeltaruneModManager.enabledKey(category, name), false)) {
                        parts += category
                        parts += name
                        parts += mod.lastModified().toString()
                        parts += mod.length().toString()
                    }
                }
        }
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(parts.joinToString("\u0000").toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun copyDocument(source: DocumentFile, destination: File) {
        if (source.isDirectory) {
            if (!destination.exists() && !destination.mkdirs()) error("No se pudo crear ${destination.name}")
            source.listFiles().forEach { child ->
                val name = child.name ?: return@forEach
                copyDocument(child, File(destination, name.replace("/", "_").replace("\\", "_")))
            }
        } else {
            contentResolver.openInputStream(source.uri)?.use { input ->
                FileOutputStream(destination).use { output -> input.copyTo(output) }
            } ?: error("No se pudo leer ${source.name}")
        }
    }

    private fun rounded(color: Int, radius: Int, stroke: Int? = null) =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = radius.toFloat()
            if (stroke != null) setStroke(dp(1), stroke)
        }

    private fun matchWrap() = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
    )

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val PREFS = "deltarune_reader"
        private const val KEY_ROOT_URI = "selected_root_uri"
        private const val KEY_LAST_CHAPTER_URI = "last_chapter_uri"
        private const val KEY_LAST_CHAPTER_TITLE = "last_chapter_title"
        private const val KEY_SCAN_ROOT_URI = "scan_cache_root_uri"
        private const val KEY_SCAN_CACHE = "scan_cache_json"
    }
}
