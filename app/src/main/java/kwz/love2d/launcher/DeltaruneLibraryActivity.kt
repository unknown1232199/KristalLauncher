package kwz.love2d.launcher

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

/** DELTARUNE library backed by the embedded gmRunner GameMaker runtime. */
class DeltaruneLibraryActivity : AppCompatActivity() {

    private lateinit var statusView: TextView
    private lateinit var resultsContainer: LinearLayout
    private var selectedRoot: Uri? = null

    private val folderPicker = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            try {
                contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            } catch (_: SecurityException) {
                statusView.text = "No se pudo guardar el permiso de lectura de esa carpeta."
                return@registerForActivityResult
            }
            selectedRoot = uri
            getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putString(KEY_ROOT_URI, uri.toString())
                .apply()
            scanSelectedFolder()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(20))
        }
        root.addView(TextView(this).apply {
            text = "DELTARUNE"
            textSize = 24f
            gravity = Gravity.CENTER_VERTICAL
        })

        statusView = TextView(this).apply {
            text = "Capítulos detectados: 0"
            textSize = 14f
            setPadding(0, dp(12), 0, dp(12))
        }
        root.addView(statusView)

        root.addView(Button(this).apply {
            text = "SELECCIONAR CARPETA DE DELTARUNE"
            setOnClickListener { folderPicker.launch(selectedRoot) }
        })
        root.addView(Button(this).apply {
            text = "MODS · ADMINISTRAR E IMPORTAR"
            setOnClickListener {
                if (selectedRoot == null) {
                    statusView.text = "Primero seleccioná la carpeta principal de DELTARUNE."
                } else {
                    startActivity(Intent(this@DeltaruneLibraryActivity, DeltaruneModsActivity::class.java))
                }
            }
        })

        resultsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(16), 0, dp(16))
        }
        val scroll = ScrollView(this).apply { addView(resultsContainer) }
        root.addView(scroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        ))

        setContentView(root)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        selectedRoot = getSharedPreferences(PREFS, MODE_PRIVATE)
            .getString(KEY_ROOT_URI, null)?.let(Uri::parse)
        if (selectedRoot != null) scanSelectedFolder()
    }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }

    private fun scanSelectedFolder() {
        val uri = selectedRoot ?: return
        statusView.text = "Analizando capítulos…"
        resultsContainer.removeAllViews()
        lifecycleScope.launch {
            try {
                val result = DeltaruneDataWinReader.scan(this@DeltaruneLibraryActivity, uri)
                statusView.text = if (result.chapters.isEmpty()) {
                    "No se encontraron archivos GameMaker válidos."
                } else {
                    "Capítulos detectados: ${result.chapters.size}"
                }
                result.chapters.forEach(::addChapterRow)
                if (result.rejectedFiles.isNotEmpty()) {
                    resultsContainer.addView(TextView(this@DeltaruneLibraryActivity).apply {
                        text = "Archivos ignorados: ${result.rejectedFiles.joinToString()}"
                        textSize = 12f
                    })
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: SecurityException) {
                statusView.text = "Se perdió el permiso de lectura. Volvé a seleccionar la carpeta."
            } catch (error: Exception) {
                statusView.text = "Error al analizar la carpeta: ${error.message ?: error.javaClass.simpleName}"
            }
        }
    }

    private fun addChapterRow(chapter: DeltaruneChapter) {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        card.addView(TextView(this).apply {
            textSize = 15f
            text = buildString {
                append(chapter.title)
                append("\nCarpeta: ")
                append(chapter.folderName)
                append("\nArchivo: ")
                append(chapter.dataFileName)
                append("\nTamaño: ")
                append(String.format(Locale.ROOT, "%.1f MB", chapter.sizeBytes / (1024f * 1024f)))
                append("\nBytecode: ")
                append(if (chapter.hasBytecode) "presente" else "ausente (YYC)")
            }
        })
        card.addView(Button(this).apply {
            text = if (chapter.hasBytecode) "JUGAR" else "NO COMPATIBLE (YYC)"
            isEnabled = chapter.hasBytecode
            setOnClickListener { launchChapter(chapter, this) }
        })
        resultsContainer.addView(card)
    }

    private fun launchChapter(chapter: DeltaruneChapter, button: Button) {
        val rootUri = selectedRoot ?: return
        button.isEnabled = false
        button.text = "ABRIENDO…"
        statusView.text = "Buscando DELTARUNE.exe…"
        lifecycleScope.launch {
            try {
                val windowsExe = withContext(Dispatchers.IO) {
                    findRootWindowsExecutable(rootUri)
                }

                if (windowsExe != null) {
                    try {
                        val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                            setDataAndType(
                                windowsExe.uri,
                                "application/vnd.microsoft.portable-executable"
                            )
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        startActivity(viewIntent)
                        statusView.text = "Se solicitó abrir DELTARUNE.exe. Si Android no tiene un entorno Windows compatible, usá el motor integrado."
                        button.isEnabled = true
                        button.text = "JUGAR"
                        return@launch
                    } catch (_: android.content.ActivityNotFoundException) {
                        statusView.text = "No hay un entorno que pueda abrir DELTARUNE.exe. Probando el motor integrado…"
                    }
                } else {
                    statusView.text = "No se encontró DELTARUNE.exe en la carpeta principal. Probando el motor integrado…"
                }

                val gameDirectory = withContext(Dispatchers.IO) {
                    copyChapterTree(rootUri, chapter)
                }
                startActivity(
                    Intent(this@DeltaruneLibraryActivity, org.gmrunner.app.GameActivity::class.java)
                        .putExtra(org.gmrunner.app.GameActivity.EXTRA_GAME, gameDirectory.absolutePath)
                )
                button.isEnabled = true
                button.text = "JUGAR"
                statusView.text = "Se inició el motor integrado para ${chapter.title}"
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                statusView.text = "No se pudo iniciar el juego: ${error.message ?: error.javaClass.simpleName}"
                button.isEnabled = true
                button.text = "REINTENTAR"
            }
        }
    }

    private fun findRootWindowsExecutable(rootUri: Uri): DocumentFile? {
        val root = DocumentFile.fromTreeUri(this, rootUri)
            ?: error("No se puede abrir la carpeta seleccionada")
        return root.listFiles().firstOrNull { file ->
            file.isFile && file.name.equals("DELTARUNE.exe", ignoreCase = true)
        }
    }

    private fun copyChapterTree(rootUri: Uri, chapter: DeltaruneChapter): File {
        var source = DocumentFile.fromTreeUri(this, rootUri)
            ?: error("No se puede abrir la carpeta seleccionada")
        chapter.pathNames.drop(1).forEach { segment ->
            source = source.findFile(segment) ?: error("No se encontró la carpeta $segment")
        }
        require(source.isDirectory) { "La carpeta del capítulo no es válida" }

        val base = File(getExternalFilesDir(null) ?: filesDir, "gmrunner")
        if (!base.exists() && !base.mkdirs()) error("No se pudo crear la carpeta privada del motor")
        val folderName = chapter.chapterNumber?.let { "Chapter$it" }
            ?: chapter.folderName.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "Game" }
        val destination = File(base, folderName)
        if (destination.exists() && !destination.deleteRecursively()) {
            error("No se pudo limpiar la copia anterior del capítulo")
        }
        if (!destination.mkdirs()) error("No se pudo crear la carpeta del capítulo")
        copyDocument(source, destination)

        // DELTARUNE keeps shared music outside the chapter folders. Copy it
        // alongside the chapter data so the runtime can resolve its audio assets.
        val gameRoot = DocumentFile.fromTreeUri(this, rootUri)
            ?: error("No se puede abrir la carpeta principal de DELTARUNE")
        val musicFolder = gameRoot.listFiles().firstOrNull { folder ->
            folder.isDirectory && folder.name.equals("mus", ignoreCase = true)
        }
        if (musicFolder != null) {
            copyDocument(musicFolder, File(destination, musicFolder.name ?: "mus"))
        }

        require(File(destination, chapter.dataFileName).isFile) {
            "No se copió el archivo principal del juego"
        }
        return destination
    }

    private fun copyDocument(source: DocumentFile, destination: File) {
        if (source.isDirectory) {
            if (!destination.exists() && !destination.mkdirs()) error("No se pudo crear ${destination.name}")
            source.listFiles().forEach { child ->
                val name = child.name ?: return@forEach
                val safeName = name.replace("/", "_").replace("\\\\", "_")
                copyDocument(child, File(destination, safeName))
            }
        } else {
            contentResolver.openInputStream(source.uri)?.use { input ->
                FileOutputStream(destination).use { output -> input.copyTo(output) }
            } ?: error("No se pudo leer ${source.name}")
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val PREFS = "deltarune_reader"
        private const val KEY_ROOT_URI = "selected_root_uri"
    }
}
