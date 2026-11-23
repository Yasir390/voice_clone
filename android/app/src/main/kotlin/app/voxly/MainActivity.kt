package app.voxly

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import app.voxly.bridge.VoxlyBridge
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine

class MainActivity : FlutterActivity(), VoxlyBridge.Host {

    private var bridge: VoxlyBridge? = null
    private var micCallback: ((Boolean) -> Unit)? = null
    private var pickCallback: ((Uri?) -> Unit)? = null
    private var createCallback: ((Uri?) -> Unit)? = null

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        bridge = VoxlyBridge(applicationContext, flutterEngine.dartExecutor.binaryMessenger, this)
        handleIntent(intent)
    }

    override fun cleanUpFlutterEngine(flutterEngine: FlutterEngine) {
        bridge?.dispose()
        bridge = null
        super.cleanUpFlutterEngine(flutterEngine)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        val text = when (intent?.action) {
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)
            Intent.ACTION_PROCESS_TEXT -> intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()
            else -> null
        }
        if (!text.isNullOrBlank()) bridge?.onSharedText(text)
    }

    // ------------------------------------------------------------ Host impl

    override fun requestMicPermission(callback: (Boolean) -> Unit) {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            callback(true); return
        }
        micCallback = callback
        requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_NOTIF) bridge?.onNotificationPermissionResult()
        if (requestCode == REQ_MIC) {
            micCallback?.invoke(grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED)
            micCallback = null
        }
    }

    override fun requestNotificationPermission() {
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIF)
        }
    }

    override fun pickAudio(callback: (Uri?) -> Unit) {
        pickCallback = callback
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "audio/*"
        }
        if (!startForResultSafe(i, REQ_PICK)) { pickCallback = null; callback(null) }
    }

    override fun createDocument(fileName: String, callback: (Uri?) -> Unit) {
        createCallback = callback
        val i = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "audio/wav"
            putExtra(Intent.EXTRA_TITLE, fileName)
        }
        if (!startForResultSafe(i, REQ_CREATE)) { createCallback = null; callback(null) }
    }

    override fun startActivitySafe(intent: Intent): Boolean = try {
        startActivity(intent); true
    } catch (_: ActivityNotFoundException) { false } catch (_: SecurityException) { false }

    private fun startForResultSafe(intent: Intent, code: Int): Boolean = try {
        @Suppress("DEPRECATION")
        startActivityForResult(intent, code); true
    } catch (_: ActivityNotFoundException) { false }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        val uri = if (resultCode == RESULT_OK) data?.data else null
        when (requestCode) {
            REQ_PICK -> { pickCallback?.invoke(uri); pickCallback = null }
            REQ_CREATE -> { createCallback?.invoke(uri); createCallback = null }
        }
    }

    companion object {
        private const val REQ_MIC = 7001
        private const val REQ_PICK = 7002
        private const val REQ_CREATE = 7003
        private const val REQ_NOTIF = 7004
    }
}
