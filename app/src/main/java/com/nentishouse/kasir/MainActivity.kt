package com.nentishouse.kasir

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.print.PrintAttributes
import android.print.PrintManager
import android.util.Base64
import android.webkit.*
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import java.io.File
import java.io.FileOutputStream

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private var fileUploadCallback: ValueCallback<Array<Uri>>? = null

    // GANTI DENGAN URL WEB APP GOOGLE APPS SCRIPT ANDA
    private val WEB_APP_URL = "GANTI_DENGAN_URL_WEB_APP_GAS_ANDA"

    private val fileChooserLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val data = result.data
            val results: Array<Uri>? = when {
                data?.data != null -> arrayOf(data.data!!)
                data?.clipData != null -> {
                    val count = data.clipData!!.itemCount
                    Array(count) { i -> data.clipData!!.getItemAt(i).uri }
                }
                else -> null
            }
            fileUploadCallback?.onReceiveValue(results)
        } else {
            fileUploadCallback?.onReceiveValue(null)
        }
        fileUploadCallback = null
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        webView = WebView(this)
        setContentView(webView)

        val settings = webView.settings
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.databaseEnabled = true
        settings.allowFileAccess = true
        settings.allowContentAccess = true
        settings.useWideViewPort = true
        settings.loadWithOverviewMode = true
        settings.builtInZoomControls = false
        settings.displayZoomControls = false
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW

        // Bridge untuk Print & Download Blob JSON/CSV
        webView.addJavascriptInterface(AndroidWebBridge(this, webView), "AndroidBridge")

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val url = request?.url?.toString() ?: return false
                // Tetap buka domain Google Apps Script & Google di dalam WebView
                if (url.contains("script.google.com") ||
                    url.contains("script.googleusercontent.com") ||
                    url.contains("accounts.google.com")
                ) {
                    return false
                }
                return false
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                // Menyuntikkan pengait otomatis untuk window.print() dan blob: download
                injectAndroidHooks(view)
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(
                webView: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?
            ): Boolean {
                fileUploadCallback?.onReceiveValue(null)
                fileUploadCallback = filePathCallback
                return try {
                    val intent = fileChooserParams?.createIntent() ?: Intent(Intent.ACTION_GET_CONTENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "*/*"
                    }
                    fileChooserLauncher.launch(intent)
                    true
                } catch (e: Exception) {
                    fileUploadCallback = null
                    Toast.makeText(this@MainActivity, "Gagal membuka pemilih file", Toast.LENGTH_SHORT).show()
                    false
                }
            }
        }

        webView.setDownloadListener { url, _, _, _, _ ->
            if (url.startsWith("blob:")) {
                val js = """
                    (function() {
                        fetch('$url').then(r => r.blob()).then(blob => {
                            const reader = new FileReader();
                            reader.onloadend = function() {
                                AndroidBridge.saveBase64File(reader.result, 'backup-nentis-house.json');
                            };
                            reader.readAsDataURL(blob);
                        });
                    })();
                """.trimIndent()
                webView.evaluateJavascript(js, null)
            } else if (url.startsWith("data:")) {
                val ext = if (url.contains("csv")) "csv" else "json"
                webView.evaluateJavascript("AndroidBridge.saveBase64File('$url', 'export-nentis.$ext');", null)
            }
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (webView.canGoBack()) {
                    webView.goBack()
                } else {
                    finish()
                }
            }
        })

        webView.loadUrl(WEB_APP_URL)
    }

    private fun injectAndroidHooks(view: WebView?) {
        val jsHook = """
            (function() {
                if (!window._androidPrintHooked) {
                    window._androidPrintHooked = true;
                    window.print = function() {
                        AndroidBridge.printPage();
                    };
                }
            })();
        """.trimIndent()
        view?.evaluateJavascript(jsHook, null)
    }

    class AndroidWebBridge(private val context: Context, private val webView: WebView) {

        @JavascriptInterface
        fun printPage() {
            webView.post {
                val printManager = context.getSystemService(Context.PRINT_SERVICE) as PrintManager
                val jobName = "Struk_Kasir_Nentis_House"
                val printAdapter = webView.createPrintDocumentAdapter(jobName)
                printManager.print(jobName, printAdapter, PrintAttributes.Builder().build())
            }
        }

        @JavascriptInterface
        fun saveBase64File(base64Data: String, fileName: String) {
            try {
                val pureBase64 = base64Data.substringAfter(",")
                val bytes = Base64.decode(pureBase64, Base64.DEFAULT)
                val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                if (!downloadsDir.exists()) downloadsDir.mkdirs()
                val file = File(downloadsDir, "${System.currentTimeMillis()}_$fileName")
                FileOutputStream(file).use { it.write(bytes) }
                webView.post {
                    Toast.makeText(context, "Tersimpan di folder Download: ${file.name}", Toast.LENGTH_LONG).show()
                }
            } catch (e: Exception) {
                webView.post {
                    Toast.makeText(context, "Gagal menyimpan file: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
}