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
import androidx.lifecycle.lifecycleScope
import kwz.love2d.launcher.model.DeltaruneChapter
import kwz.love2d.launcher.util.DeltaruneDataWinReader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Read-only DELTARUNE chapter index. This screen does not launch GameMaker games.
 */
class DeltaruneLibraryActivity : AppCompatActivity() {

    private lateinit var statusView: TextView
    private lateinit var resultsView: TextView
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

        val title = TextView(this).apply {
            text = "DELTARUNE"
            textSize = 24f
            gravity = Gravity.CENTER_VERTICAL
        }
        root.addView(title)

        statusView = TextView(this).apply {
            text = "Seleccioná la carpeta que contiene los capítulos instalados."
            textSize = 14f
            setPadding(0, dp(12), 0, dp(12))
        }
        root.addView(statusView)

        val selectButton = Button(this).apply {
            text = "Seleccionar carpeta de DELTARUNE"
            setOnClickListener { folderPicker.launch(selectedRoot) }
        }
        root.addView(selectButton)

        val modsButton = Button(this).apply {
            text = "Mods · administrar e importar"
            setOnClickListener {
                if (selectedRoot == null) {
                    statusView.text = "Primero seleccioná la carpeta principal de DELTARUNE."
                } else {
                    startActivity(Intent(this@DeltaruneLibraryActivity, DeltaruneModsActivity::class.java))
                }
            }
        }
        root.addView(modsButton)

        resultsView = TextView(this).apply {
            textSize = 15f
            setPadding(0, dp(16), 0, dp(16))
        }
        val scroll = ScrollView(this).apply {
            addView(resultsView)
        }
        root.addView(
            scroll,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        )

        setContentView(root)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        selectedRoot = getSharedPreferences(PREFS, MODE_PRIVATE)
            .getString(KEY_ROOT_URI, null)
            ?.let(Uri::parse)

        if (selectedRoot != null) scanSelectedFolder()
    }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }

    private fun scanSelectedFolder() {
        val uri = selectedRoot ?: return
        statusView.text = "Analizando archivos data.win…"
        resultsView.text = ""

        lifecycleScope.launch {
            try {
                val result = DeltaruneDataWinReader.scan(this@DeltaruneLibraryActivity, uri)
                statusView.text = if (result.chapters.isEmpty()) {
                    "No se encontraron archivos GameMaker válidos."
                } else {
                    "Capítulos detectados: ${result.chapters.size}"
                }
                resultsView.text = buildString {
                    result.chapters.forEachIndexed { index, chapter ->
                        if (index > 0) append("\n\n")
                        appendChapter(chapter)
                    }
                    if (result.rejectedFiles.isNotEmpty()) {
                        append("\n\nArchivos ignorados: ")
                        append(result.rejectedFiles.joinToString())
                    }
                    if (result.chapters.isEmpty()) {
                        append("Verificá que hayas elegido la carpeta que contiene chapter1_windows, chapter2_windows, etc.")
                    }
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

    private fun StringBuilder.appendChapter(chapter: DeltaruneChapter) {
        append(chapter.title)
        append("\nCarpeta: ")
        append(chapter.folderName)
        append("\nArchivo: ")
        append(chapter.dataFileName)
        append("\nTamaño: ")
        append(String.format(Locale.ROOT, "%.1f MB", chapter.sizeBytes / (1024f * 1024f)))
        append("\nFormato: GameMaker FORM")
        append("\nCódigo: ")
        append(if (chapter.hasBytecode) "Bytecode incluido" else "Sin chunk CODE (posible compilación YYC)")
        append("\nChunks: ")
        append(chapter.chunkNames.joinToString(", "))
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val PREFS = "deltarune_reader"
        private const val KEY_ROOT_URI = "selected_root_uri"
    }
}
