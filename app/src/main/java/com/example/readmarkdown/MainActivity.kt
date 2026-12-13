package com.example.readmarkdown

import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.Menu
import android.view.MenuItem
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.example.readmarkdown.databinding.ActivityMainBinding
import com.example.readmarkdown.reader.MarkdownRenderer
import java.io.IOException

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var renderer: MarkdownRenderer

    private val pickDocument =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
            if (uri != null) openDocument(uri)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setSupportActionBar(binding.toolbar)

        renderer = MarkdownRenderer(this, binding.webview)
        loadSample()
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.menu_main, menu)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == R.id.action_open) {
            pickDocument.launch(arrayOf("text/*", "application/octet-stream"))
            return true
        }
        return super.onOptionsItemSelected(item)
    }

    override fun onDestroy() {
        renderer.destroy()
        super.onDestroy()
    }

    private fun loadSample() {
        val markdown = assets.open("sample.md").bufferedReader().use { it.readText() }
        render(getString(R.string.sample_title), markdown)
    }

    private fun openDocument(uri: Uri) {
        Thread {
            val result = runCatching {
                val text = contentResolver.openInputStream(uri)?.use { input ->
                    input.bufferedReader().use { it.readText() }
                } ?: throw IOException("无法打开该文件")
                Document(queryDisplayName(uri), stripBom(text))
            }

            runOnUiThread {
                result.onSuccess { render(it.title, it.content) }
                    .onFailure { error ->
                        Toast.makeText(
                            this,
                            getString(R.string.read_failed, error.message ?: error::class.java.simpleName),
                            Toast.LENGTH_LONG
                        ).show()
                    }
            }
        }.start()
    }

    private fun render(title: String, markdown: String) {
        binding.toolbar.subtitle = title
        renderer.render(markdown)
        renderer.scrollToTop()
    }

    private fun queryDisplayName(uri: Uri): String {
        val fallback = uri.lastPathSegment ?: getString(R.string.untitled)
        return runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (!cursor.moveToFirst()) return@use null
                    val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (index >= 0) cursor.getString(index) else null
                }
        }.getOrNull() ?: fallback
    }

    private fun stripBom(raw: String): String = raw.removePrefix("\uFEFF")

    private data class Document(val title: String, val content: String)
}
