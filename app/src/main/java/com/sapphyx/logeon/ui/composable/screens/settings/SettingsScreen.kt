package com.sapphyx.logeon.ui.composable.screens.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.LockReset
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.sapphyx.logeon.R
import com.sapphyx.logeon.data.repository.AppThemeMode
import com.sapphyx.logeon.ui.composable.baseScreen.BaseScreen
import com.sapphyx.logeon.ui.util.toSignupErrorMessage
import com.sapphyx.logeon.viewModelImpl.settings.SettingsScreenAction
import com.sapphyx.logeon.viewModelImpl.settings.SettingsScreenEffect
import com.sapphyx.logeon.viewModelImpl.settings.SettingsScreenState
import com.sapphyx.logeon.viewModelImpl.settings.SettingsScreenViewModel
import kotlinx.coroutines.flow.SharedFlow

object SettingsScreen :
    BaseScreen<SettingsScreenState, SettingsScreenAction, SettingsScreenEffect, SettingsScreenViewModel>() {

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Screen(
        state: SettingsScreenState,
        effect: SharedFlow<SettingsScreenEffect>,
        processUiAction: (action: SettingsScreenAction) -> Unit
    ) {
        val snackbarHostState = remember { SnackbarHostState() }
        val passwordUpdatedMessage = stringResource(R.string.settings_password_updated_message)

        LaunchedEffect(Unit) {
            effect.collect { currentEffect ->
                when (currentEffect) {
                    is SettingsScreenEffect.ShowPasswordUpdatedMessage ->
                        snackbarHostState.showSnackbar(passwordUpdatedMessage)
                }
            }
        }

        Scaffold(
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            topBar = {
                TopAppBar(
                    title = { Text(stringResource(R.string.settings_screen_title)) },
                    navigationIcon = {
                        IconButton(onClick = { processUiAction(SettingsScreenAction.BackClick) }) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                                contentDescription = stringResource(R.string.settings_back_content_description)
                            )
                        }
                    }
                )
            }
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp)
            ) {
                Text(
                    text = stringResource(R.string.settings_appearance_section),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                )

                ThemeOptionRow(
                    label = stringResource(R.string.settings_theme_system),
                    selected = state.themeMode == AppThemeMode.SYSTEM,
                    onClick = { processUiAction(SettingsScreenAction.SelectTheme(AppThemeMode.SYSTEM)) }
                )
                ThemeOptionRow(
                    label = stringResource(R.string.settings_theme_light),
                    selected = state.themeMode == AppThemeMode.LIGHT,
                    onClick = { processUiAction(SettingsScreenAction.SelectTheme(AppThemeMode.LIGHT)) }
                )
                ThemeOptionRow(
                    label = stringResource(R.string.settings_theme_dark),
                    selected = state.themeMode == AppThemeMode.DARK,
                    onClick = { processUiAction(SettingsScreenAction.SelectTheme(AppThemeMode.DARK)) }
                )

                HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))

                Text(
                    text = stringResource(R.string.settings_account_section),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                )

                if (state.hasPasswordProvider) {
                    ListItem(
                        headlineContent = { Text(stringResource(R.string.settings_change_password_title)) },
                        supportingContent = { Text(stringResource(R.string.settings_change_password_subtitle)) },
                        leadingContent = {
                            Icon(imageVector = Icons.Outlined.LockReset, contentDescription = null)
                        },
                        modifier = Modifier.clickable {
                            processUiAction(SettingsScreenAction.OpenChangePasswordDialog)
                        }
                    )
                }

                ListItem(
                    headlineContent = {
                        Text(
                            text = stringResource(R.string.settings_delete_account_title),
                            color = MaterialTheme.colorScheme.error
                        )
                    },
                    supportingContent = { Text(stringResource(R.string.settings_delete_account_subtitle)) },
                    leadingContent = {
                        Icon(
                            imageVector = Icons.Outlined.DeleteOutline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error
                        )
                    },
                    modifier = Modifier.clickable {
                        processUiAction(SettingsScreenAction.OpenDeleteAccountDialog)
                    }
                )

                Spacer(modifier = Modifier.height(24.dp))

                OutlinedButton(
                    onClick = { processUiAction(SettingsScreenAction.SignOutClick) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(stringResource(R.string.settings_sign_out_button))
                }
            }
        }

        if (state.showChangePasswordDialog) {
            ChangePasswordDialog(state = state, processUiAction = processUiAction)
        }

        if (state.showDeleteAccountDialog) {
            DeleteAccountDialog(state = state, processUiAction = processUiAction)
        }
    }

    @Composable
    private fun ThemeOptionRow(
        label: String,
        selected: Boolean,
        onClick: () -> Unit
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            RadioButton(selected = selected, onClick = onClick)
            Spacer(modifier = Modifier.width(12.dp))
            Text(text = label, style = MaterialTheme.typography.bodyLarge)
        }
    }

    @Composable
    private fun ChangePasswordDialog(
        state: SettingsScreenState,
        processUiAction: (action: SettingsScreenAction) -> Unit
    ) {
        val newPasswordErrorMessage = state.newPasswordError?.toSignupErrorMessage()

        AlertDialog(
            onDismissRequest = {
                if (!state.isProcessing) {
                    processUiAction(SettingsScreenAction.DismissChangePasswordDialog)
                }
            },
            title = { Text(stringResource(R.string.settings_change_password_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = state.currentPassword,
                        onValueChange = {
                            processUiAction(SettingsScreenAction.CurrentPasswordChanged(it))
                        },
                        label = { Text(stringResource(R.string.settings_current_password_label)) },
                        visualTransformation = PasswordVisualTransformation(),
                        isError = state.currentPasswordEmptyError,
                        supportingText = if (state.currentPasswordEmptyError) {
                            { Text(stringResource(R.string.settings_current_password_empty_error)) }
                        } else {
                            null
                        },
                        singleLine = true,
                        enabled = !state.isProcessing,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = state.newPassword,
                        onValueChange = {
                            processUiAction(SettingsScreenAction.NewPasswordChanged(it))
                        },
                        label = { Text(stringResource(R.string.settings_new_password_label)) },
                        visualTransformation = PasswordVisualTransformation(),
                        isError = newPasswordErrorMessage != null,
                        supportingText = newPasswordErrorMessage?.let { error ->
                            { Text(error) }
                        },
                        singleLine = true,
                        enabled = !state.isProcessing,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = state.confirmNewPassword,
                        onValueChange = {
                            processUiAction(SettingsScreenAction.ConfirmNewPasswordChanged(it))
                        },
                        label = { Text(stringResource(R.string.settings_confirm_new_password_label)) },
                        visualTransformation = PasswordVisualTransformation(),
                        isError = state.passwordsMismatchError,
                        supportingText = if (state.passwordsMismatchError) {
                            { Text(stringResource(R.string.settings_passwords_mismatch_error)) }
                        } else {
                            null
                        },
                        singleLine = true,
                        enabled = !state.isProcessing,
                        modifier = Modifier.fillMaxWidth()
                    )
                    state.dialogError?.let { error ->
                        Text(
                            text = error,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        processUiAction(
                            SettingsScreenAction.ConfirmChangePasswordClick(
                                currentPassword = state.currentPassword,
                                newPassword = state.newPassword,
                                confirmNewPassword = state.confirmNewPassword
                            )
                        )
                    },
                    enabled = !state.isProcessing
                ) {
                    Text(stringResource(R.string.profile_save_button))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        processUiAction(SettingsScreenAction.DismissChangePasswordDialog)
                    },
                    enabled = !state.isProcessing
                ) {
                    Text(stringResource(R.string.profile_cancel_button))
                }
            }
        )
    }

    @Composable
    private fun DeleteAccountDialog(
        state: SettingsScreenState,
        processUiAction: (action: SettingsScreenAction) -> Unit
    ) {
        val context = LocalContext.current
        AlertDialog(
            onDismissRequest = {
                if (!state.isProcessing) {
                    processUiAction(SettingsScreenAction.DismissDeleteAccountDialog)
                }
            },
            title = { Text(stringResource(R.string.settings_delete_account_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (state.hasPasswordProvider) {
                        Text(
                            text = stringResource(R.string.settings_delete_account_message),
                            style = MaterialTheme.typography.bodyMedium
                        )
                        OutlinedTextField(
                            value = state.deletePassword,
                            onValueChange = {
                                processUiAction(SettingsScreenAction.DeletePasswordChanged(it))
                            },
                            label = { Text(stringResource(R.string.settings_current_password_label)) },
                            visualTransformation = PasswordVisualTransformation(),
                            isError = state.currentPasswordEmptyError,
                            supportingText = if (state.currentPasswordEmptyError) {
                                { Text(stringResource(R.string.settings_current_password_empty_error)) }
                            } else {
                                null
                            },
                            singleLine = true,
                            enabled = !state.isProcessing,
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        Text(
                            text = stringResource(R.string.settings_delete_account_google_message),
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                    state.dialogError?.let { error ->
                        Text(
                            text = error,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (state.hasPasswordProvider) {
                            processUiAction(
                                SettingsScreenAction.ConfirmDeleteAccountClick(state.deletePassword)
                            )
                        } else {
                            processUiAction(
                                SettingsScreenAction.ConfirmDeleteAccountWithGoogleClick(context)
                            )
                        }
                    },
                    enabled = !state.isProcessing,
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error
                    )
                ) {
                    Text(
                        stringResource(
                            if (state.hasPasswordProvider) {
                                R.string.settings_delete_confirm_button
                            } else {
                                R.string.settings_delete_google_confirm_button
                            }
                        )
                    )
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        processUiAction(SettingsScreenAction.DismissDeleteAccountDialog)
                    },
                    enabled = !state.isProcessing
                ) {
                    Text(stringResource(R.string.profile_cancel_button))
                }
            }
        )
    }
}