package com.sapphyx.logeon.ui.composable.screens.followList

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import com.sapphyx.logeon.ui.composable.baseScreen.BaseScreen
import com.sapphyx.logeon.viewModelImpl.followList.FollowListScreenAction
import com.sapphyx.logeon.viewModelImpl.followList.FollowListScreenEffect
import com.sapphyx.logeon.viewModelImpl.followList.FollowListScreenState
import com.sapphyx.logeon.viewModelImpl.followList.FollowListScreenViewModel
import kotlinx.coroutines.flow.SharedFlow

object FollowListScreen :
    BaseScreen<FollowListScreenState, FollowListScreenAction, FollowListScreenEffect, FollowListScreenViewModel>() {
    @Composable
    override fun Screen(
        state: FollowListScreenState,
        effect: SharedFlow<FollowListScreenEffect>,
        processUiAction: (action: FollowListScreenAction) -> Unit
    ) {
        Text("Hello FollowList Screen")
    }
}