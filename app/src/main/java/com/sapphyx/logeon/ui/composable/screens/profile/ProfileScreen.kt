package com.sapphyx.logeon.ui.composable.screens.profile

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Cake
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import com.sapphyx.logeon.R
import com.sapphyx.logeon.data.model.ShortVideo
import com.sapphyx.logeon.data.model.UserProfile
import com.sapphyx.logeon.ui.composable.baseScreen.BaseScreen
import com.sapphyx.logeon.ui.composable.components.LogeOnFullScreenShortPlayerDialog
import com.sapphyx.logeon.ui.composable.components.LogeOnShortsGrid
import com.sapphyx.logeon.ui.composable.components.LogeOnUserAvatar
import com.sapphyx.logeon.ui.util.toErrorMessage
import com.sapphyx.logeon.util.CountryProvider
import com.sapphyx.logeon.viewModelImpl.profile.ProfileScreenAction
import com.sapphyx.logeon.viewModelImpl.profile.ProfileScreenEffect
import com.sapphyx.logeon.viewModelImpl.profile.ProfileScreenState
import com.sapphyx.logeon.viewModelImpl.profile.ProfileScreenViewModel
import com.sapphyx.logeon.viewModelImpl.profile.ProfileShortItem
import kotlinx.coroutines.flow.SharedFlow
import java.util.Locale

object ProfileScreen :
    BaseScreen<ProfileScreenState, ProfileScreenAction, ProfileScreenEffect, ProfileScreenViewModel>() {

    @OptIn(UnstableApi::class)
    @kotlin.OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Screen(
        state: ProfileScreenState,
        effect: SharedFlow<ProfileScreenEffect>,
        processUiAction: (action: ProfileScreenAction) -> Unit
    ) {
        val snackbarHostState = remember { SnackbarHostState() }
        val updatedMessage = stringResource(R.string.profile_updated_message)
        val shortDeletedMessage = stringResource(R.string.profile_short_deleted_message)
        var showDeleteConfirm by remember(state.activeShort?.shortId) { mutableStateOf(false) }

        LaunchedEffect(Unit) {
            effect.collect { currentEffect ->
                when (currentEffect) {
                    is ProfileScreenEffect.ShowProfileUpdatedMessage ->
                        snackbarHostState.showSnackbar(updatedMessage)

                    is ProfileScreenEffect.ShowShortDeletedMessage ->
                        snackbarHostState.showSnackbar(shortDeletedMessage)

                    is ProfileScreenEffect.ShowErrorMessage ->
                        snackbarHostState.showSnackbar(currentEffect.message)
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
                            age = state.age,
                            userShorts = state.userShorts,
                            isShortsLoading = state.isShortsLoading,
                            shortsLoadError = state.shortsLoadError,
                            onShortClick = { shortVideo ->
                                processUiAction(ProfileScreenAction.ShortClicked(shortVideo))
                            }
                        )
                    }
                }
            }
        }

        state.activeShort?.let { activeShort ->
            LogeOnFullScreenShortPlayerDialog(
                shortVideo = activeShort,
                cacheDataSourceFactory = state.cacheDataSourceFactory,
                dismissEnabled = !state.isDeletingShort,
                onDismiss = { processUiAction(ProfileScreenAction.CloseShortPlayerClick) },
                trailingTopAction = {
                    IconButton(
                        onClick = { showDeleteConfirm = true },
                        enabled = !state.isDeletingShort
                    ) {
                        if (state.isDeletingShort) {
                            CircularProgressIndicator(
                                color = Color.White,
                                modifier = Modifier.size(22.dp),
                                strokeWidth = 2.dp
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Outlined.DeleteOutline,
                                contentDescription = stringResource(R.string.profile_delete_short_cd),
                                tint = Color.White
                            )
                        }
                    }
                }
            )
            if (showDeleteConfirm) {
                AlertDialog(
                    onDismissRequest = { showDeleteConfirm = false },
                    title = { Text(stringResource(R.string.profile_delete_short_dialog_title)) },
                    text = { Text(stringResource(R.string.profile_delete_short_dialog_message)) },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                showDeleteConfirm = false
                                processUiAction(ProfileScreenAction.DeleteShortClick(activeShort.shortId))
                            },
                            colors = ButtonDefaults.textButtonColors(
                                contentColor = MaterialTheme.colorScheme.error
                            )
                        ) {
                            Text(stringResource(R.string.profile_delete_short_confirm))
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { showDeleteConfirm = false }) {
                            Text(stringResource(R.string.profile_cancel_button))
                        }
                    }
                )
            }
        }
    }

    @Composable
    private fun EditableProfileAvatar(
        photoModel: Any?,
        username: String,
        displayName: String?,
        isEditing: Boolean,
        modifier: Modifier = Modifier,
        enabled: Boolean = true,
        onPickPhotoClick: () -> Unit = {},
        onRemovePhotoClick: () -> Unit = {},
    ) {
        val hasPhoto = when (photoModel) {
            is String -> photoModel.isNotBlank()
            null -> false
            else -> true
        }
        val changePhotoActionLabel = stringResource(R.string.profile_change_photo_action)
        Column(
            modifier = modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier.size(104.dp),
                contentAlignment = Alignment.Center
            ) {
                LogeOnUserAvatar(
                    photoModel = photoModel,
                    username = username,
                    displayName = displayName,
                    size = 104.dp,
                    borderWidth = 2.dp,
                    initialStyle = MaterialTheme.typography.headlineLarge,
                    initialFontWeight = FontWeight.Normal,
                    contentDescription = stringResource(R.string.profile_photo_cd),
                    modifier = if (isEditing && enabled) {
                        Modifier.clickable(
                            role = Role.Button,
                            onClickLabel = changePhotoActionLabel,
                            onClick = onPickPhotoClick
                        )
                    } else {
                        Modifier
                    }
                )
                if (isEditing) {
                    Surface(
                        onClick = onPickPhotoClick,
                        enabled = enabled,
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primary,
                        border = BorderStroke(2.dp, MaterialTheme.colorScheme.surface),
                        modifier = Modifier
                            .size(32.dp)
                            .align(Alignment.BottomEnd)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Outlined.CameraAlt,
                                contentDescription = stringResource(R.string.profile_select_photo_cd),
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
            if (isEditing) {
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(
                        onClick = onPickPhotoClick,
                        enabled = enabled
                    ) {
                        Text(
                            text = stringResource(
                                if (hasPhoto) R.string.profile_change_photo_button
                                else R.string.profile_add_photo_button
                            )
                        )
                    }
                    if (hasPhoto) {
                        TextButton(
                            onClick = onRemovePhotoClick,
                            enabled = enabled,
                            colors = ButtonDefaults.textButtonColors(
                                contentColor = MaterialTheme.colorScheme.error
                            )
                        ) {
                            Text(text = stringResource(R.string.profile_remove_photo_button))
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun ViewProfileContent(
        profile: UserProfile,
        age: Int?,
        userShorts: List<ProfileShortItem>,
        isShortsLoading: Boolean,
        shortsLoadError: String?,
        onShortClick: (ShortVideo) -> Unit
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            EditableProfileAvatar(
                photoModel = profile.photoUrl,
                username = profile.username,
                displayName = profile.displayName,
                isEditing = false
            )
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
                text = stringResource(R.string.username_handle, profile.username),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
                textAlign = TextAlign.Center
            )
            if (!profile.bio.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = profile.bio,
                    style = MaterialTheme.typography.bodyLarge,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            Spacer(modifier = Modifier.height(20.dp))
            HorizontalDivider()
            Spacer(modifier = Modifier.height(12.dp))
            if (profile.country.isNotBlank()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 6.dp),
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
                        .padding(vertical = 6.dp),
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
            Spacer(modifier = Modifier.height(16.dp))
            HorizontalDivider()
            Spacer(modifier = Modifier.height(16.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.VideoLibrary,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = stringResource(R.string.profile_shorts_section_title, userShorts.size),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
            }
            Spacer(modifier = Modifier.height(12.dp))
            when {
                isShortsLoading && userShorts.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(140.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator()
                    }
                }

                shortsLoadError != null && userShorts.isEmpty() -> {
                    Text(
                        text = shortsLoadError,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 24.dp)
                    )
                }

                userShorts.isEmpty() -> {
                    Text(
                        text = stringResource(R.string.profile_shorts_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 32.dp)
                    )
                }

                else -> {
                    LogeOnShortsGrid(
                        shortItems = userShorts,
                        onShortClick = onShortClick
                    )
                }
            }
        }
    }

    @kotlin.OptIn(ExperimentalMaterial3Api::class)
    @UnstableApi
    @Composable
    private fun EditProfileContent(
        state: ProfileScreenState,
        currentProfile: UserProfile,
        processUiAction: (action: ProfileScreenAction) -> Unit
    ) {
        val availableText = stringResource(R.string.onboarding_username_available)
        var countryExpanded by remember { mutableStateOf(false) }
        val photoPickerLauncher = rememberLauncherForActivityResult(
            contract = ActivityResultContracts.PickVisualMedia()
        ) { uri ->
            processUiAction(ProfileScreenAction.PhotoSelected(uri))
        }
        val previewPhotoModel: Any? = when {
            state.selectedPhotoUri != null -> state.selectedPhotoUri
            state.isPhotoRemoved -> null
            else -> currentProfile.photoUrl
        }
        val effectiveUsername = state.editUsername.trim().ifBlank { currentProfile.username }
        val currentLocale = LocalConfiguration.current.locales[0] ?: Locale.getDefault()
        val countries by produceState(
            initialValue = CountryProvider.getCachedCountries(currentLocale).orEmpty(),
            key1 = currentLocale
        ) {
            if (value.isEmpty()) {
                value = CountryProvider.getSortedCountriesAsync(currentLocale)
            }
        }
        Column(
            modifier = Modifier
                .fillMaxSize()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            EditableProfileAvatar(
                photoModel = previewPhotoModel,
                username = effectiveUsername,
                displayName = state.editDisplayName,
                isEditing = true,
                enabled = !state.isSaving,
                onPickPhotoClick = {
                    photoPickerLauncher.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    )
                },
                onRemovePhotoClick = {
                    processUiAction(ProfileScreenAction.RemovePhotoClick)
                }
            )
            Spacer(modifier = Modifier.height(16.dp))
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
                prefix = { Text(stringResource(R.string.username_prefix)) },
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
                    state.usernameError != null ->
                        state.usernameError.toErrorMessage()?.let { error ->
                            { Text(error) }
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
                                    country = state.editCountry,
                                    currentPhotoUrl = currentProfile.photoUrl,
                                    selectedPhotoUri = state.selectedPhotoUri,
                                    removePhoto = state.isPhotoRemoved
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