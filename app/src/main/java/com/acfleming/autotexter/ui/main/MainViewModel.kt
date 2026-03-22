package com.acfleming.autotexter.ui.main

import android.app.Application
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Build
import android.telephony.SmsManager
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import com.acfleming.autotexter.data.local.AppDatabase
import com.acfleming.autotexter.data.local.Contact
import com.acfleming.autotexter.data.local.CsvImporter
import com.acfleming.autotexter.data.local.CsvParseResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

private const val TAG = "MainViewModel"
private const val ACTION_SMS_SENT = "com.acfleming.autotexter.SMS_SENT"

// ── Regex compiled once and shared across all template replacements ───────────

private val PLACEHOLDER_REGEX = Regex("""\[([^\]]+)\]""")

// ── UI state models ──────────────────────────────────────────────────────────

enum class SendStatus { PENDING, SENT, FAILED }

data class ContactSendState(
    val contact: Contact,
    val status: SendStatus = SendStatus.PENDING,
    val errorMessage: String? = null
)

sealed class Screen {
    object CsvPicker : Screen()
    data class ColumnMapping(val parseResult: CsvParseResult) : Screen()
    data class Compose(
        val contacts: List<Contact>,
        val placeholders: List<String>
    ) : Screen()
    data class Preview(
        val contacts: List<Contact>,
        val template: String,
        val previewMessage: String,
        val placeholders: List<String>,
        // Placeholders that exist in the CSV but were not used in the template
        val unusedPlaceholders: List<String>
    ) : Screen()
    data class Sending(val progress: List<ContactSendState>) : Screen()
    data class FailureDialog(
        val progress: List<ContactSendState>,
        val failedContact: Contact,
        val errorMessage: String,
        val template: String
    ) : Screen()
}

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val context: Context get() = getApplication()

    private val db = Room.databaseBuilder(context, AppDatabase::class.java, "autotexter.db")
        .fallbackToDestructiveMigration()
        .build()

    private val csvImporter = CsvImporter(context)

    private val _screen = MutableStateFlow<Screen>(Screen.CsvPicker)
    val screen: StateFlow<Screen> = _screen.asStateFlow()

    private var lastComposeScreen: Screen.Compose? = null

    // ── CSV loading ───────────────────────────────────────────────────────────

    fun onCsvSelected(uri: Uri) {
        viewModelScope.launch {
            try {
                val result = csvImporter.parse(uri)
                _screen.value = Screen.ColumnMapping(result)
            } catch (e: Exception) {
                Log.e(TAG, "CSV parse error: ${e.message}", e)
                _screen.value = Screen.CsvPicker
            }
        }
    }

    fun onColumnMappingConfirmed(parseResult: CsvParseResult, phoneHeader: String) {
        viewModelScope.launch {
            csvImporter.importContacts(db.contactDao(), parseResult.rows, phoneHeader)
            val contacts = db.contactDao().getAll().first()
            val placeholders = parseResult.headers.filter { it != phoneHeader }
            val composeScreen = Screen.Compose(contacts, placeholders)
            lastComposeScreen = composeScreen
            _screen.value = composeScreen
        }
    }

    // ── NEW: Load message template from a plain-text file ────────────────────

    /**
     * Reads a plain-text file chosen by the user and returns its trimmed
     * contents, or null if the file cannot be opened.
     * The UI pushes the returned string into the template field.
     */
    fun readTemplateFile(uri: Uri): String? = try {
        context.contentResolver.openInputStream(uri)
            ?.bufferedReader()
            ?.readText()
            ?.trim()
    } catch (e: Exception) {
        Log.e(TAG, "Failed to read template file: ${e.message}", e)
        null
    }

    // ── Preview ───────────────────────────────────────────────────────────────

    fun onSendClicked(contacts: List<Contact>, template: String) {
        val placeholders = lastComposeScreen?.placeholders ?: emptyList()

        // Detect any CSV column that the user forgot to include in their template
        val unusedPlaceholders = placeholders.filter { p -> !template.contains("[$p]") }

        lastComposeScreen = Screen.Compose(contacts = contacts, placeholders = placeholders)

        _screen.value = Screen.Preview(
            contacts = contacts,
            template = template,
            previewMessage = applyTemplate(template, contacts.first()),
            placeholders = placeholders,
            unusedPlaceholders = unusedPlaceholders
        )
    }

    fun onBackToCompose() {
        lastComposeScreen?.let { _screen.value = it }
    }

    // ── Sending ───────────────────────────────────────────────────────────────

    fun onConfirmSend(contacts: List<Contact>, template: String) {
        viewModelScope.launch {
            val progress = contacts.map { ContactSendState(it) }.toMutableList()
            _screen.value = Screen.Sending(progress.toList())
            sendNext(progress, template, 0)
        }
    }

    private suspend fun sendNext(
        progress: MutableList<ContactSendState>,
        template: String,
        index: Int
    ) {
        if (index >= progress.size) {
            _screen.value = Screen.Sending(progress.toList())
            return
        }

        val contactState = progress[index]
        val contact = contactState.contact
        val message = applyTemplate(template, contact)
        val result = sendSms(contact.phone, message)

        if (result == null || result != android.app.Activity.RESULT_OK) {
            val errorMessage = smsResultMessage(result)
            progress[index] = contactState.copy(status = SendStatus.FAILED, errorMessage = errorMessage)
            _screen.value = Screen.FailureDialog(
                progress = progress.toList(),
                failedContact = contact,
                errorMessage = errorMessage,
                template = template
            )
        } else {
            progress[index] = contactState.copy(status = SendStatus.SENT)
            _screen.value = Screen.Sending(progress.toList())
            sendNext(progress, template, index + 1)
        }
    }

    fun onContinueAfterFailure(
        progress: MutableList<ContactSendState>,
        template: String,
        resumeFromIndex: Int
    ) {
        viewModelScope.launch {
            _screen.value = Screen.Sending(progress.toList())
            sendNext(progress, template, resumeFromIndex)
        }
    }

    fun onStopSending(progress: List<ContactSendState>) {
        _screen.value = Screen.Sending(progress)
    }

    fun onReset() {
        lastComposeScreen = null
        _screen.value = Screen.CsvPicker
    }

    // ── Template rendering ────────────────────────────────────────────────────

    /**
     * Replaces every [ColumnName] token with the matching value from [contact].
     * Unresolved tokens are left as-is so the user can spot missing data.
     *
     * Single source of truth: previously this regex was duplicated verbatim in
     * onSendClicked and sendNext — now both call this one function.
     */
    private fun applyTemplate(template: String, contact: Contact): String =
        template.replace(PLACEHOLDER_REGEX) { match ->
            contact.columns[match.groupValues[1]] ?: match.value
        }

    // ── SMS sending ───────────────────────────────────────────────────────────

    private suspend fun sendSms(phone: String, message: String): Int? {
        val permissionCheck = context.checkSelfPermission(android.Manifest.permission.SEND_SMS)
        if (permissionCheck != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            Log.e(TAG, "SEND_SMS permission not granted")
            return null
        }

        val smsManager = context.getSystemService(SmsManager::class.java) ?: return null
        val parts = smsManager.divideMessage(message)

        return withTimeoutOrNull(30_000) {
            suspendCancellableCoroutine { cont ->
                val sentReceiver = object : BroadcastReceiver() {
                    override fun onReceive(ctx: Context, intent: Intent) {
                        val code = resultCode
                        try { context.unregisterReceiver(this) } catch (e: Exception) { /* ignore */ }
                        cont.resume(code)
                    }
                }

                val sentIntent = PendingIntent.getBroadcast(
                    context,
                    phone.hashCode(),
                    Intent(ACTION_SMS_SENT)
                        .putExtra("phone", phone)
                        .setPackage(context.packageName),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
                )

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    context.registerReceiver(sentReceiver, IntentFilter(ACTION_SMS_SENT),
                        Context.RECEIVER_NOT_EXPORTED)
                } else {
                    @Suppress("UnspecifiedRegisterReceiverFlag")
                    context.registerReceiver(sentReceiver, IntentFilter(ACTION_SMS_SENT))
                }

                cont.invokeOnCancellation {
                    try { context.unregisterReceiver(sentReceiver) } catch (e: Exception) { /* ignore */ }
                }

                if (parts.size == 1) {
                    smsManager.sendTextMessage(phone, null, message, sentIntent, null)
                } else {
                    val sentList = ArrayList(List(parts.size) { sentIntent })
                    smsManager.sendMultipartTextMessage(phone, null, parts, sentList, null)
                }
            }
        }
    }

    private fun smsResultMessage(code: Int?): String = when (code) {
        null -> "Timed out waiting for confirmation"
        SmsManager.RESULT_ERROR_GENERIC_FAILURE -> "Generic failure — check SIM card"
        SmsManager.RESULT_ERROR_NO_SERVICE -> "No cellular service"
        SmsManager.RESULT_ERROR_NULL_PDU -> "Null PDU error"
        SmsManager.RESULT_ERROR_RADIO_OFF -> "Radio is off — airplane mode may be on"
        else -> "Unknown error (code $code)"
    }
}
