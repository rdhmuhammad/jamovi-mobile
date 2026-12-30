package org.jamovi.mobile

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import org.jamovi.mobile.shared.files.AndroidSafDocumentBridge
import org.jamovi.mobile.shared.files.JamoviDocumentFormat
import org.jamovi.mobile.shared.files.initAndroidFileStorage

class MainActivity : ComponentActivity() {

    private lateinit var controller: JamoviWorkspaceController

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        initAndroidFileStorage(applicationContext.cacheDir.absolutePath)
        controller = JamoviWorkspaceController()

        setContent {
            val context = LocalContext.current
            val workspaceController = remember { controller }

            val openDocumentLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.OpenDocument(),
            ) { uri ->
                if (uri != null) {
                    runCatching {
                        AndroidSafDocumentBridge.readPickedDocument(context.contentResolver, uri)
                    }.onSuccess { doc ->
                        workspaceController.importPickedDocument(doc)
                    }.onFailure { err ->
                        workspaceController.reportStatus("Unable to read selected file: ${err.message}")
                    }
                }
            }

            val createOmvLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.CreateDocument(JamoviDocumentFormat.SAF_EXPORT_OMV_MIME_TYPE),
            ) { uri ->
                val pending = workspaceController.consumePendingExport()
                if (uri != null && pending != null) {
                    runCatching {
                        AndroidSafDocumentBridge.writeDocument(context.contentResolver, uri, pending.bytes)
                    }.onSuccess {
                        workspaceController.reportStatus("Exported ${pending.fileName} to tablet storage")
                    }.onFailure { err ->
                        workspaceController.reportStatus("SAF export write failed: ${err.message}")
                    }
                }
            }

            val createBinaryLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.CreateDocument("application/octet-stream"),
            ) { uri ->
                val pending = workspaceController.consumePendingBinaryExport()
                if (uri != null && pending != null) {
                    runCatching {
                        AndroidSafDocumentBridge.writeDocument(context.contentResolver, uri, pending.bytes)
                    }.onSuccess {
                        workspaceController.reportStatus("Exported ${pending.fileName} to tablet storage")
                    }.onFailure { err ->
                        workspaceController.reportStatus("Resource export failed: ${err.message}")
                    }
                }
            }

            DisposableEffect(this, workspaceController) {
                val unregister = registerAndroidSessionObservers(
                    context = context,
                    lifecycleOwner = this@MainActivity,
                    controller = workspaceController,
                )
                onDispose {
                    unregister()
                }
            }

            JamoviApp(
                controller = workspaceController,
                onPickDocumentClick = {
                    openDocumentLauncher.launch(JamoviDocumentFormat.SAF_OPEN_MIME_TYPES)
                },
                onExportOmvClick = {
                    workspaceController.prepareOmvExport { suggestedName ->
                        createOmvLauncher.launch(suggestedName)
                    }
                },
                onExportResourceClick = { fileName, bytes ->
                    workspaceController.prepareBinaryExport(fileName, bytes) { suggestedName, _ ->
                        createBinaryLauncher.launch(suggestedName)
                    }
                },
            )
        }
    }

    override fun onDestroy() {
        if (::controller.isInitialized) {
            controller.close()
        }
        super.onDestroy()
    }
}
