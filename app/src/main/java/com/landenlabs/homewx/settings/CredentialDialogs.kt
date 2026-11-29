// ----------------------------------------------------------------------
// Copyright (c) 2026 LanDen Labs - Dennis Lang
// https://landenlabs.com
// ----------------------------------------------------------------------

package com.landenlabs.homewx.settings

import android.net.Uri
import android.text.method.LinkMovementMethod
import android.view.LayoutInflater
import android.view.View
import android.widget.ArrayAdapter
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.landenlabs.homewx.R
import com.landenlabs.homewx.data.DriveSync
import com.landenlabs.homewx.data.GoogleOAuthCredentials
import com.landenlabs.homewx.data.NestCredentials
import com.landenlabs.homewx.databinding.DialogDriveBinding
import com.landenlabs.homewx.databinding.DialogDroughtBinding
import com.landenlabs.homewx.databinding.DialogFeedsBinding
import com.landenlabs.homewx.databinding.DialogGoveeBinding
import com.landenlabs.homewx.databinding.DialogNestBinding
import com.landenlabs.homewx.databinding.DialogWxdataBinding
import com.landenlabs.homewx.databinding.DialogWyzeBinding
import com.landenlabs.homewx.news.UsStates
import com.landenlabs.homewx.state.AppState
import com.landenlabs.homewx.weather.WxDataSupport

/**
 * The Govee / Wyze / Nest / Google Drive / RSS-feed / drought-state dialogs opened from Settings > Accounts & Feeds. Unlike the rest of
 * the Settings screen (auto-saved on close, undoable), each dialog saves immediately on Save and
 * tells the pollers and the News tabs via [AppState.notifyConfigChanged]. [onChanged] lets the
 * Settings screen refresh its status lines.
 */
class CredentialDialogs(private val activity: AppCompatActivity, private val onChanged: () -> Unit) {

    fun showGovee() {
        val binding = DialogGoveeBinding.inflate(LayoutInflater.from(activity))
        binding.goveeApiKeyEditText.setText(CredentialStore.getGoveeApiKey(activity))
        binding.goveeDefaultNoteText.visibility = if (CredentialStore.isGoveeDefault(activity)) View.VISIBLE else View.GONE

        dialogBuilder(R.string.cred_govee_title, binding.root)
            .setNeutralButton(R.string.cred_clear) { _, _ ->
                CredentialStore.setGoveeApiKey(activity, "")
                changed()
            }
            .show()
            .onSave {
                CredentialStore.setGoveeApiKey(activity, binding.goveeApiKeyEditText.text.toString())
                changed()
                true
            }
    }

    fun showWxData() {
        val binding = DialogWxdataBinding.inflate(LayoutInflater.from(activity))
        binding.wxdataApiKeyEditText.setText(CredentialStore.getWxDataApiKey(activity))
        binding.wxdataDefaultNoteText.visibility = if (CredentialStore.isWxDataDefault(activity)) View.VISIBLE else View.GONE

        dialogBuilder(R.string.cred_wxdata_title, binding.root)
            .setNeutralButton(R.string.cred_clear) { _, _ ->
                CredentialStore.setWxDataApiKey(activity, "")
                wxDataKeyChanged()
            }
            .show()
            .onSave {
                CredentialStore.setWxDataApiKey(activity, binding.wxdataApiKeyEditText.text.toString())
                wxDataKeyChanged()
                true
            }
    }

    /** WxData (AAR 3.26+) re-applies a changed config in place, so a new key is live right away. */
    private fun wxDataKeyChanged() {
        WxDataSupport.initialize(activity)
        changed()
    }

    /** Google Nest thermostat - wxdata flavor only (the Settings row is hidden otherwise). All four
     *  values or none: a partial set can't authenticate. */
    fun showNest() {
        val binding = DialogNestBinding.inflate(LayoutInflater.from(activity))
        val current = CredentialStore.getNestCredentials(activity)
        binding.nestProjectIdEditText.setText(current.projectId)
        binding.nestClientIdEditText.setText(current.clientId)
        binding.nestClientSecretEditText.setText(current.clientSecret)
        binding.nestRefreshTokenEditText.setText(current.refreshToken)
        binding.nestDefaultNoteText.visibility = if (CredentialStore.isNestDefault(activity)) View.VISIBLE else View.GONE
        binding.nestHelpText.movementMethod = LinkMovementMethod.getInstance()
        val fields = listOf(
            binding.nestProjectIdEditText, binding.nestClientIdEditText,
            binding.nestClientSecretEditText, binding.nestRefreshTokenEditText
        )
        fields.forEach { field -> field.doAfterTextChanged { field.error = null } }

        dialogBuilder(R.string.cred_nest_title, binding.root)
            .setNeutralButton(R.string.cred_clear) { _, _ ->
                CredentialStore.setNestCredentials(activity, NestCredentials("", "", "", ""))
                changed()
            }
            .show()
            .onSave {
                val values = fields.map { it.text.toString().trim() }
                if (values.any { it.isNotEmpty() } && values.any { it.isEmpty() }) {
                    fields.forEachIndexed { i, field ->
                        field.error = activity.getString(R.string.cred_nest_all_required).takeIf { values[i].isEmpty() }
                    }
                    return@onSave false
                }
                CredentialStore.setNestCredentials(activity, NestCredentials(values[0], values[1], values[2], values[3]))
                changed()
                true
            }
    }

    fun showDrive() {
        val binding = DialogDriveBinding.inflate(LayoutInflater.from(activity))
        val current = CredentialStore.getDriveCredentialsRaw(activity)
        binding.driveClientIdEditText.setText(current.clientId)
        binding.driveClientSecretEditText.setText(current.clientSecret)
        binding.driveRefreshTokenEditText.setText(current.refreshToken)
        // Show the typed name only; the default appears in the helper text, so blank stays "use default".
        val defaultFolder = DriveSync.defaultDeviceFolderName(activity)
        val folder = DriveSync.deviceFolderName(activity)
        binding.driveDeviceFolderEditText.setText(folder.takeIf { it != defaultFolder })
        binding.driveDeviceFolderLayout.helperText = activity.getString(R.string.cred_drive_device_folder_helper, defaultFolder)
        binding.driveDefaultNoteText.visibility = if (CredentialStore.isDriveDefault(activity)) View.VISIBLE else View.GONE
        binding.driveHelpText.movementMethod = LinkMovementMethod.getInstance()
        val fields = listOf(binding.driveClientIdEditText, binding.driveClientSecretEditText, binding.driveRefreshTokenEditText)
        fields.forEach { field -> field.doAfterTextChanged { field.error = null } }

        dialogBuilder(R.string.cred_drive_title, binding.root)
            .setNeutralButton(R.string.cred_clear) { _, _ ->
                CredentialStore.setDriveCredentials(activity, GoogleOAuthCredentials("", "", ""))
                DriveSync.resetState(activity)
                changed()
            }
            .show()
            .onSave {
                val (clientId, clientSecret, token) = fields.map { it.text.toString().trim() }
                val anyEntered = clientId.isNotEmpty() || clientSecret.isNotEmpty() || token.isNotEmpty()
                binding.driveRefreshTokenEditText.error =
                    activity.getString(R.string.cred_drive_token_required).takeIf { anyEntered && token.isEmpty() }
                // Client ID and secret go together; both blank means "use the Nest client".
                val pairError = activity.getString(R.string.cred_drive_client_pair).takeIf { clientId.isEmpty() != clientSecret.isEmpty() }
                binding.driveClientIdEditText.error = pairError.takeIf { clientId.isEmpty() }
                binding.driveClientSecretEditText.error = pairError.takeIf { clientSecret.isEmpty() }
                if (token.isNotEmpty() && clientId.isEmpty() && clientSecret.isEmpty()) {
                    val nest = CredentialStore.getNestCredentials(activity)
                    if (nest.clientId.isBlank() || nest.clientSecret.isBlank()) {
                        binding.driveClientIdEditText.error = activity.getString(R.string.cred_drive_no_client)
                    }
                }
                if (fields.any { it.error != null }) return@onSave false
                val previous = CredentialStore.getDriveCredentials(activity)
                CredentialStore.setDriveCredentials(activity, GoogleOAuthCredentials(clientId, clientSecret, token))
                DriveSync.setDeviceFolderName(activity, binding.driveDeviceFolderEditText.text.toString())
                // A different token may be a different Google account - start its uploads fresh.
                if (previous.refreshToken != token) DriveSync.resetState(activity)
                changed()
                true
            }
    }

    fun showWyze() {
        val binding = DialogWyzeBinding.inflate(LayoutInflater.from(activity))
        binding.wyzeUserEditText.setText(CredentialStore.getWyzeUser(activity))
        binding.wyzePasswordEditText.setText(CredentialStore.getWyzePassword(activity))
        binding.wyzeDefaultNoteText.visibility = if (CredentialStore.isWyzeDefault(activity)) View.VISIBLE else View.GONE
        binding.wyzeUserEditText.doAfterTextChanged { binding.wyzeUserEditText.error = null }
        binding.wyzePasswordEditText.doAfterTextChanged { binding.wyzePasswordEditText.error = null }

        dialogBuilder(R.string.cred_wyze_title, binding.root)
            .setNeutralButton(R.string.cred_clear) { _, _ ->
                CredentialStore.setWyzeLogin(activity, "", "")
                changed()
            }
            .show()
            .onSave {
                val user = binding.wyzeUserEditText.text.toString().trim()
                val password = binding.wyzePasswordEditText.text.toString()
                // Both or neither: half a login can't sign in and would just trip the retry breaker.
                binding.wyzeUserEditText.error =
                    activity.getString(R.string.cred_wyze_both_required).takeIf { user.isBlank() && password.isNotBlank() }
                binding.wyzePasswordEditText.error =
                    activity.getString(R.string.cred_wyze_both_required).takeIf { password.isBlank() && user.isNotBlank() }
                if (binding.wyzeUserEditText.error != null || binding.wyzePasswordEditText.error != null) return@onSave false
                CredentialStore.setWyzeLogin(activity, user, password)
                changed()
                true
            }
    }

    fun showFeeds() {
        val binding = DialogFeedsBinding.inflate(LayoutInflater.from(activity))
        val feed1 = AppSettings.getNewsFeed(activity, 1)
        val feed2 = AppSettings.getNewsFeed(activity, 2)
        binding.feed1NameEditText.setText(feed1?.label)
        binding.feed1UrlEditText.setText(feed1?.feedUrl)
        binding.feed2NameEditText.setText(feed2?.label)
        binding.feed2UrlEditText.setText(feed2?.feedUrl)
        binding.feed1UrlEditText.doAfterTextChanged { binding.feed1UrlLayout.error = null }
        binding.feed2UrlEditText.doAfterTextChanged { binding.feed2UrlLayout.error = null }

        dialogBuilder(R.string.feeds_title, binding.root)
            .setNeutralButton(R.string.feeds_defaults) { _, _ ->
                AppSettings.resetNewsFeeds(activity)
                changed()
            }
            .show()
            .onSave {
                val url1 = binding.feed1UrlEditText.text.toString().trim()
                val url2 = binding.feed2UrlEditText.text.toString().trim()
                binding.feed1UrlLayout.error = activity.getString(R.string.feeds_url_invalid).takeIf { !isFeedUrl(url1) }
                binding.feed2UrlLayout.error =
                    activity.getString(R.string.feeds_url_invalid).takeIf { url2.isNotEmpty() && !isFeedUrl(url2) }
                if (binding.feed1UrlLayout.error != null || binding.feed2UrlLayout.error != null) return@onSave false
                AppSettings.setNewsFeed(activity, 1, binding.feed1NameEditText.text.toString(), url1)
                AppSettings.setNewsFeed(activity, 2, binding.feed2NameEditText.text.toString(), url2)
                changed()
                true
            }
    }

    fun showDrought() {
        val binding = DialogDroughtBinding.inflate(LayoutInflater.from(activity))
        binding.droughtStateSpinner.adapter = ArrayAdapter(
            activity,
            android.R.layout.simple_spinner_dropdown_item,
            UsStates.all.map { "${it.second} (${it.first})" }
        )
        fun select(code: String) =
            binding.droughtStateSpinner.setSelection(UsStates.all.indexOfFirst { it.first == code }.coerceAtLeast(0))
        select(AppSettings.getDroughtState(activity))

        dialogBuilder(R.string.drought_title, binding.root)
            .setNeutralButton(R.string.drought_default) { _, _ ->
                AppSettings.setDroughtState(activity, UsStates.DEFAULT_CODE)
                changed()
            }
            .show()
            .onSave {
                AppSettings.setDroughtState(activity, UsStates.all[binding.droughtStateSpinner.selectedItemPosition].first)
                changed()
                true
            }
    }

    private fun dialogBuilder(titleRes: Int, view: View) = MaterialAlertDialogBuilder(activity)
        .setTitle(titleRes)
        .setView(view)
        .setNegativeButton(android.R.string.cancel, null)
        // Real handler is attached by onSave after show(), so a failed validation can keep the dialog open.
        .setPositiveButton(R.string.cred_save, null)

    /** Replaces the positive button's default dismiss-on-click with [save], closing only when it returns true. */
    private fun AlertDialog.onSave(save: () -> Boolean) {
        getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { if (save()) dismiss() }
    }

    private fun changed() {
        AppState.notifyConfigChanged()
        onChanged()
    }

    /** RSS feeds must be https - cleartext http is blocked by default on this target SDK. */
    private fun isFeedUrl(url: String): Boolean {
        val uri = Uri.parse(url)
        return uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrBlank()
    }
}
