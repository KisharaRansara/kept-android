package app.kept.ui.home

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.kept.data.backup.BackupManager
import app.kept.security.AppLock
import app.kept.ui.components.SectionLabel
import app.kept.ui.findActivity
import app.kept.ui.theme.Kept
import app.kept.ui.theme.KeptIcons
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter

private sealed interface DataDialog {
    data object BackupPassword : DataDialog
    data class RestorePassword(val uri: android.net.Uri) : DataDialog
    data class ConfirmRestore(val summary: BackupManager.Summary) : DataDialog
    data class Working(val text: String) : DataDialog
    data class Done(val title: String, val text: String) : DataDialog
    data object ConfirmDeleteAll : DataDialog
    data object NoScreenLock : DataDialog
}

/** Settings › Your data: backups, exports, App Lock and delete everything. */
@Composable
fun DataSettings(viewModel: HomeViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val k = Kept.colors
    var dialog by remember { mutableStateOf<DataDialog?>(null) }
    var pendingPassword by remember { mutableStateOf<CharArray?>(null) }
    val lockOn by viewModel.appLock.enabled.collectAsStateWithLifecycle()
    val today = LocalDate.now()

    val createBackup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val pw = pendingPassword
        pendingPassword = null
        if (uri == null || pw == null) return@rememberLauncherForActivityResult
        dialog = DataDialog.Working("Backing up…")
        scope.launch {
            dialog = viewModel.backup(uri, pw).fold(
                { n -> DataDialog.Done("Backup saved", "$n receipt${if (n == 1) "" else "s"} and their photos, locked with your password. Keep the file somewhere safe, like Google Drive or a computer.") },
                { e -> DataDialog.Done("Backup didn't finish", e.message ?: "Something went wrong.") },
            )
        }
    }
    val openBackup = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) dialog = DataDialog.RestorePassword(uri)
    }
    val createCsv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        dialog = DataDialog.Working("Exporting…")
        scope.launch {
            dialog = viewModel.exportCsv(uri).fold(
                { n -> DataDialog.Done("Spreadsheet saved", "$n receipt${if (n == 1) "" else "s"}, one row per item. Opens in Google Sheets or Excel.") },
                { e -> DataDialog.Done("Export didn't finish", e.message ?: "Something went wrong.") },
            )
        }
    }
    val createPdf = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        dialog = DataDialog.Working("Making the PDF…")
        scope.launch {
            dialog = viewModel.exportPdf(uri).fold(
                { n -> DataDialog.Done("PDF saved", "A summary page, then each of your $n receipt${if (n == 1) "" else "s"} with its photo. Handy for warranty claims and insurance.") },
                { e -> DataDialog.Done("Export didn't finish", e.message ?: "Something went wrong.") },
            )
        }
    }

    SectionLabel("Your data", Modifier.padding(top = 20.dp))
    Group {
        ActionRow(KeptIcons.Download, "Back up receipts", "One file with everything, locked with a password you choose. Kept never uploads it.", "Back up") {
            dialog = DataDialog.BackupPassword
        }
        Line()
        ActionRow(KeptIcons.ReturnArrow, "Restore from a backup", "Replaces what's on this phone with a .keptbackup file.", "Restore") {
            openBackup.launch(arrayOf("application/octet-stream", "*/*"))
        }
        Line()
        ActionRow(KeptIcons.Export, "Export as a spreadsheet", "CSV with every item, price and deadline.", "CSV") {
            createCsv.launch("kept-receipts-$today.csv")
        }
        Line()
        ActionRow(KeptIcons.Export, "Export as a PDF", "A printable report with each receipt's photo.", "PDF") {
            createPdf.launch("kept-receipts-$today.pdf")
        }
    }

    SectionLabel("Privacy", Modifier.padding(top = 20.dp))
    Group {
        SwitchRow(
            KeptIcons.Lock,
            "App Lock",
            if (lockOn) "On. Kept asks for your fingerprint or screen lock, and is hidden in recent apps and screenshots."
            else "Ask for your fingerprint or screen lock to open Kept.",
            lockOn,
        ) { on ->
            val activity = context.findActivity() as? FragmentActivity ?: return@SwitchRow
            if (on && !AppLock.available(activity)) dialog = DataDialog.NoScreenLock
            else viewModel.appLock.setEnabled(activity, on) {}
        }
        Line()
        ActionRow(KeptIcons.Trash, "Delete everything", "Every receipt, photo and reminder on this phone, for good.", "Delete") {
            dialog = DataDialog.ConfirmDeleteAll
        }
    }

    when (val d = dialog) {
        null -> Unit
        DataDialog.BackupPassword -> PasswordDialog(
            title = "Choose a backup password",
            text = "You'll need it to restore. Kept can't recover it if it's lost. At least 8 characters.",
            confirmLabel = "Choose where to save",
            confirm = true,
            onDismiss = { dialog = null },
        ) { pw ->
            pendingPassword = pw
            dialog = null
            createBackup.launch("kept-backup-$today.${BackupManager.EXTENSION}")
        }
        is DataDialog.RestorePassword -> PasswordDialog(
            title = "Backup password",
            text = "The password you chose when you made this backup.",
            confirmLabel = "Open backup",
            confirm = false,
            onDismiss = { dialog = null },
        ) { pw ->
            dialog = DataDialog.Working("Checking the backup…")
            scope.launch {
                dialog = viewModel.stageRestore(d.uri, pw).fold(
                    { DataDialog.ConfirmRestore(it) },
                    { e -> DataDialog.Done("Couldn't open the backup", e.message ?: "Something went wrong.") },
                )
            }
        }
        is DataDialog.ConfirmRestore -> {
            val made = d.summary.createdAt?.let { runCatching { OffsetDateTime.parse(it).toLocalDate().format(DateTimeFormatter.ofPattern("MMM d, yyyy")) }.getOrNull() }
            AlertDialog(
                onDismissRequest = { viewModel.cancelRestore(); dialog = null },
                title = { Text("Restore this backup?") },
                text = {
                    Text(
                        listOfNotNull(
                            "${d.summary.receipts} receipt${if (d.summary.receipts == 1) "" else "s"}",
                            made?.let { "made $it" },
                        ).joinToString(", ") + ". This replaces every receipt on this phone, then Kept restarts.",
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        dialog = DataDialog.Working("Restoring…")
                        scope.launch {
                            // Restart either way: the database is closed by now, so Kept must start fresh.
                            runCatching { viewModel.applyRestore() }
                            context.findActivity()?.let { restartApp(it) }
                        }
                    }) { Text("Restore") }
                },
                dismissButton = { TextButton(onClick = { viewModel.cancelRestore(); dialog = null }) { Text("Cancel") } },
                containerColor = k.surface,
            )
        }
        is DataDialog.Working -> AlertDialog(
            onDismissRequest = {},
            title = { Text(d.text) },
            text = { CircularProgressIndicator(color = k.accent) },
            confirmButton = {},
            containerColor = k.surface,
        )
        is DataDialog.Done -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text(d.title) },
            text = { Text(d.text) },
            confirmButton = { TextButton(onClick = { dialog = null }) { Text("OK") } },
            containerColor = k.surface,
        )
        DataDialog.NoScreenLock -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text("Set up a screen lock first") },
            text = { Text("App Lock uses your phone's fingerprint, face or screen lock. Add one in your phone's Settings › Security, then try again.") },
            confirmButton = { TextButton(onClick = { dialog = null }) { Text("OK") } },
            containerColor = k.surface,
        )
        DataDialog.ConfirmDeleteAll -> {
            var typed by remember { mutableStateOf("") }
            AlertDialog(
                onDismissRequest = { dialog = null },
                title = { Text("Delete everything?") },
                text = {
                    Column {
                        Text("Every receipt, photo and reminder on this phone is erased for good. This can't be undone. Make a backup first if you might want them back.")
                        OutlinedTextField(
                            value = typed, onValueChange = { typed = it },
                            label = { Text("Type DELETE to confirm") }, singleLine = true,
                            modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                        )
                    }
                },
                confirmButton = {
                    TextButton(enabled = typed.trim().equals("DELETE", ignoreCase = true), onClick = {
                        dialog = DataDialog.Working("Deleting…")
                        scope.launch {
                            viewModel.deleteEverything()
                            dialog = DataDialog.Done("Everything deleted", "Kept is empty. Your settings are unchanged.")
                        }
                    }) { Text("Delete everything", color = if (typed.trim().equals("DELETE", true)) k.soon else k.muted) }
                },
                dismissButton = { TextButton(onClick = { dialog = null }) { Text("Cancel") } },
                containerColor = k.surface,
            )
        }
    }
}

@Composable
private fun PasswordDialog(
    title: String,
    text: String,
    confirmLabel: String,
    confirm: Boolean,
    onDismiss: () -> Unit,
    onDone: (CharArray) -> Unit,
) {
    val k = Kept.colors
    var pw by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    val ok = pw.length >= 8 && (!confirm || pw == again)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                Text(text, style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(
                    value = pw, onValueChange = { pw = it }, label = { Text("Password") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                )
                if (confirm) {
                    OutlinedTextField(
                        value = again, onValueChange = { again = it }, label = { Text("Same password again") }, singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        isError = again.isNotEmpty() && again != pw,
                        supportingText = if (again.isNotEmpty() && again != pw) ({ Text("The passwords don't match.") }) else null,
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    )
                }
            }
        },
        confirmButton = { TextButton(enabled = ok, onClick = { onDone(pw.toCharArray()) }) { Text(confirmLabel) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        containerColor = k.surface,
    )
}

/** After a restore: start fresh so every screen and reminder loads from the restored data. */
private fun restartApp(activity: android.app.Activity) {
    val intent = activity.packageManager.getLaunchIntentForPackage(activity.packageName) ?: return
    activity.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
    Runtime.getRuntime().exit(0)
}
