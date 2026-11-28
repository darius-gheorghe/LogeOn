package com.sapphyx.logeon.ui.composable.screens.profile

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Cake
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.sapphyx.logeon.R
import com.sapphyx.logeon.data.model.UserProfile
import com.sapphyx.logeon.ui.composable.baseScreen.BaseScreen
import com.sapphyx.logeon.ui.util.toErrorMessage
import com.sapphyx.logeon.viewModelImpl.profile.ProfileScreenAction
import com.sapphyx.logeon.viewModelImpl.profile.ProfileScreenEffect
import com.sapphyx.logeon.viewModelImpl.profile.ProfileScreenState
import com.sapphyx.logeon.viewModelImpl.profile.ProfileScreenViewModel
import kotlinx.coroutines.flow.SharedFlow
import java.util.Locale

object ProfileScreen :
    BaseScreen<ProfileScreenState, ProfileScreenAction, ProfileScreenEffect, ProfileScreenViewModel>() {

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Screen(
        state: ProfileScreenState,
        effect: SharedFlow<ProfileScreenEffect>,
        processUiAction: (action: ProfileScreenAction) -> Unit
    ) {
        val snackbarHostState = remember { SnackbarHostState() }
        val updatedMessage = stringResource(R.string.profile_updated_message)

        LaunchedEffect(Unit) {
            effect.collect { currentEffect ->
                when (currentEffect) {
                    is ProfileScreenEffect.ShowProfileUpdatedMessage ->
                        snackbarHostState.showSnackbar(updatedMessage)
                }
            }
        }

        Scaffold(
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            topBar = {
                TopAppBar(
                    title = { Text(stringResource(R.string.profile_screen_title)) },
                    actions = {
                        if (state.profile != null && !state.isEditing) {
                            IconButton(
                                onClick = { processUiAction(ProfileScreenAction.EditClick) }
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Edit,
                                    contentDescription = stringResource(R.string.profile_edit_content_description)
                                )
                            }
                        }
                        IconButton(
                            onClick = { processUiAction(ProfileScreenAction.SettingsClick) }
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Settings,
                                contentDescription = stringResource(R.string.profile_settings_content_description)
                            )
                        }
                    }
                )
            }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                when {
                    state.isLoading -> {
                        CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                    }

                    state.loadError != null -> {
                        Text(
                            text = state.loadError,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodyMedium,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .align(Alignment.Center)
                                .padding(24.dp)
                        )
                    }

                    state.profile != null && state.isEditing -> {
                        EditProfileContent(
                            state = state,
                            currentProfile = state.profile,
                            processUiAction = processUiAction
                        )
                    }

                    state.profile != null -> {
                        ViewProfileContent(
                            profile = state.profile,
                            age = state.age
                        )
                    }
                }
            }
        }
    }

    @Composable
    private fun ViewProfileContent(
        profile: UserProfile,
        age: Int?
    ) {
        val avatarLetter = remember(profile.displayName, profile.username) {
            (profile.displayName?.trim()?.firstOrNull() ?: profile.username.firstOrNull() ?: '?')
                .uppercaseChar()
                .toString()
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Surface(
                modifier = Modifier.size(88.dp),
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = avatarLetter,
                        style = MaterialTheme.typography.headlineLarge,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
            }

            if (!profile.displayName.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(16.dp))
                Text(
                    text = profile.displayName,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center
                )
            }

            Spacer(modifier = Modifier.height(if (profile.displayName.isNullOrBlank()) 16.dp else 4.dp))

            Text(
                text = "@${profile.username}",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
                textAlign = TextAlign.Center
            )

            if (!profile.bio.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(16.dp))
                Text(
                    text = profile.bio,
                    style = MaterialTheme.typography.bodyLarge,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            Spacer(modifier = Modifier.height(24.dp))

            HorizontalDivider()

            Spacer(modifier = Modifier.height(16.dp))

            if (profile.country.isNotBlank()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Outlined.LocationOn,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        text = profile.country,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (age != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Cake,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        text = stringResource(R.string.profile_age_label, age),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun EditProfileContent(
        state: ProfileScreenState,
        currentProfile: UserProfile,
        processUiAction: (action: ProfileScreenAction) -> Unit
    ) {
        val availableText = stringResource(R.string.onboarding_username_available)
        var countryExpanded by remember { mutableStateOf(false) }

        val countries = remember {
            Locale.getISOCountries()
                .map { code -> Locale("", code).displayCountry }
                .filter { it.isNotBlank() }
                .distinct()
                .sorted()
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            OutlinedTextField(
                value = state.editUsername,
                onValueChange = {
                    processUiAction(
                        ProfileScreenAction.UsernameChanged(
                            username = it,
                            currentUsername = currentProfile.username
                        )
                    )
                },
                label = { Text(stringResource(R.string.onboarding_username_label)) },
                prefix = { Text("@") },
                trailingIcon = if (state.isUsernameAvailable && state.usernameError == null) {
                    {
                        Icon(
                            imageVector = Icons.Outlined.CheckCircle,
                            contentDescription = availableText,
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                } else {
                    null
                },
                isError = state.usernameError != null,
                supportingText = when {
                    state.usernameError != null -> {
                        state.usernameError.toErrorMessage()?.let { error ->
                            { Text(error) }
                        }
                    }

                    state.isUsernameAvailable -> {
                        {
                            Text(
                                text = availableText,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }

                    else -> null
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                singleLine = true,
                enabled = !state.isSaving,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = state.editDisplayName,
                onValueChange = { processUiAction(ProfileScreenAction.DisplayNameChanged(it)) },
                label = { Text(stringResource(R.string.onboarding_display_name_label)) },
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Words,
                    imeAction = ImeAction.Next
                ),
                singleLine = true,
                enabled = !state.isSaving,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = state.editBio,
                onValueChange = { processUiAction(ProfileScreenAction.BioChanged(it)) },
                label = { Text(stringResource(R.string.onboarding_bio_label)) },
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Sentences,
                    imeAction = ImeAction.Next
                ),
                minLines = 2,
                maxLines = 3,
                enabled = !state.isSaving,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(8.dp))
            ExposedDropdownMenuBox(
                expanded = countryExpanded && !state.isSaving,
                onExpandedChange = { if (!state.isSaving) countryExpanded = !countryExpanded },
                modifier = Modifier.fillMaxWidth()
            ) {
                OutlinedTextField(
                    value = state.editCountry,
                    onValueChange = {},
                    readOnly = true,
                    label = { Text(stringResource(R.string.onboarding_country_label)) },
                    trailingIcon = {
                        ExposedDropdownMenuDefaults.TrailingIcon(expanded = countryExpanded)
                    },
                    isError = state.countryError,
                    supportingText = if (state.countryError) {
                        { Text(stringResource(R.string.onboarding_country_required_error)) }
                    } else {
                        null
                    },
                    enabled = !state.isSaving,
                    modifier = Modifier
                        .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
                        .fillMaxWidth()
                )
                ExposedDropdownMenu(
                    expanded = countryExpanded && !state.isSaving,
                    onDismissRequest = { countryExpanded = false }
                ) {
                    countries.forEach { country ->
                        DropdownMenuItem(
                            text = { Text(country) },
                            onClick = {
                                processUiAction(ProfileScreenAction.CountrySelected(country))
                                countryExpanded = false
                            }
                        )
                    }
                }
            }
            state.saveError?.let { error ->
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = error,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    textAlign = TextAlign.Center
                )
            }
            Spacer(modifier = Modifier.height(24.dp))
            if (state.isSaving) {
                CircularProgressIndicator()
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OutlinedButton(
                        onClick = { processUiAction(ProfileScreenAction.CancelEditClick) },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(stringResource(R.string.profile_cancel_button))
                    }
                    Button(
                        onClick = {
                            processUiAction(
                                ProfileScreenAction.SaveProfileClick(
                                    oldUsername = currentProfile.username,
                                    newUsername = state.editUsername,
                                    displayName = state.editDisplayName,
                                    bio = state.editBio,
                                    country = state.editCountry
                                )
                            )
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(stringResource(R.string.profile_save_button))
                    }
                }
            }
        }
    }
}