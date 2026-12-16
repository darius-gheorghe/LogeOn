package com.sapphyx.logeon.viewModelImpl.followList

import com.sapphyx.logeon.viewModel.BaseInteractor
import kotlinx.coroutines.flow.Flow

object FollowListScreenInteractor : BaseInteractor<FollowListScreenAction, FollowListScreenResult> {
    override fun actionToResult(action: FollowListScreenAction): Flow<FollowListScreenResult> {
        TODO("Not yet implemented")
    }

    override fun initResults(): Flow<FollowListScreenResult> {
        TODO("Not yet implemented")
    }
}