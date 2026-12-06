package com.sapphyx.logeon.ui.composable.screens.userProfile

import androidx.annotation.OptIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Cake
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import com.sapphyx.logeon.R
import com.sapphyx.logeon.data.model.ShortVideo
import com.sapphyx.logeon.data.model.UserProfile
import com.sapphyx.logeon.ui.composable.baseScreen.BaseScreen
import com.sapphyx.logeon.ui.composable.components.LogeOnFullScreenShortPlayerDialog
import com.sapphyx.logeon.ui.composable.components.LogeOnShortsGrid
import com.sapphyx.logeon.ui.composable.components.LogeOnUserAvatar
import com.sapphyx.logeon.viewModelImpl.profile.ProfileShortItem
import com.sapphyx.logeon.viewModelImpl.userProfile.UserProfileScreenAction
import com.sapphyx.logeon.viewModelImpl.userProfile.UserProfileScreenEffect
import com.sapphyx.logeon.viewModelImpl.userProfile.UserProfileScreenState
import com.sapphyx.logeon.viewModelImpl.userProfile.UserProfileScreenViewModel
import kotlinx.coroutines.flow.SharedFlow

object UserProfileScreen :
    BaseScreen<UserProfileScreenState, UserProfileScreenAction, UserProfileScreenEffect, UserProfileScreenViewModel>() {

    @OptIn(UnstableApi::class)
    @kotlin.OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Screen(
        state: UserProfileScreenState,
        effect: SharedFlow<UserProfileScreenEffect>,
        processUiAction: (action: UserProfileScreenAction) -> Unit
    ) {
        val usernameHandle = state.profile?.username
            ?.takeIf { it.isNotBlank() }
            ?.let { stringResource(R.string.username_handle, it) }
        val topBarTitle = usernameHandle ?: stringResource(R.string.user_profile_fallback_title)

        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            text = topBarTitle,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = { processUiAction(UserProfileScreenAction.BackClick) }) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(R.string.user_search_back_cd)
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

                    state.profile != null -> {
                        PublicProfileContent(
                            profile = state.profile,
                            age = state.age,
                            userShorts = state.userShorts,
                            isShortsLoading = state.isShortsLoading,
                            shortsLoadError = state.shortsLoadError,
                            onShortClick = { shortVideo ->
                                processUiAction(UserProfileScreenAction.ShortClicked(shortVideo))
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
                onDismiss = { processUiAction(UserProfileScreenAction.CloseShortPlayerClick) }
            )
        }
    }

    @Composable
    private fun PublicProfileContent(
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
            LogeOnUserAvatar(
                photoModel = profile.photoUrl,
                username = profile.username,
                displayName = profile.displayName,
                size = 104.dp,
                borderWidth = 2.dp,
                initialStyle = MaterialTheme.typography.headlineLarge,
                initialFontWeight = FontWeight.Normal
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

            if (profile.country.isNotBlank() || age != null) {
                Spacer(modifier = Modifier.height(20.dp))
                HorizontalDivider()
                Spacer(modifier = Modifier.height(12.dp))
            }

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
                        text = stringResource(R.string.user_profile_shorts_empty),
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
}