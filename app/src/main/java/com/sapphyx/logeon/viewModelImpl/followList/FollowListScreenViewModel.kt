package com.sapphyx.logeon.viewModelImpl.followList

import com.sapphyx.logeon.viewModel.BaseViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

@HiltViewModel
class FollowListScreenViewModel @Inject constructor() :
    BaseViewModel<FollowListScreenState, FollowListScreenAction, FollowListScreenEffect, FollowListScreenResult>(
        interactor = FollowListScreenInteractor,
        initialUiState = FollowListScreenState.Initial
    ) {
    override suspend fun handleResult(
        previousState: FollowListScreenState,
        result: FollowListScreenResult
    ): FollowListScreenState {
        TODO("Not yet implemented")
    }
}

sealed interface FollowListScreenState {
    data object Initial : FollowListScreenState
}

sealed interface FollowListScreenAction
sealed interface FollowListScreenEffect
sealed interface FollowListScreenResult