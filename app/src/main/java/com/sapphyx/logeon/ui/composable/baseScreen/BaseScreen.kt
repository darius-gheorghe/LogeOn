package com.sapphyx.logeon.ui.composable.baseScreen

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.lifecycle.ViewModel
import com.sapphyx.logeon.ui.theme.LogeOnTheme
import com.sapphyx.logeon.viewModel.IBaseViewModel
import kotlinx.coroutines.flow.SharedFlow

abstract class BaseScreen<STATE : Any, ACTION : Any, EFFECT : Any, VIEW_MODEL>
        where VIEW_MODEL : IBaseViewModel<STATE, ACTION, EFFECT>, VIEW_MODEL : ViewModel {

    @Composable
    fun Content(viewModel: VIEW_MODEL) {
        val state = viewModel.uiState.collectAsState().value
        val effect = viewModel.uiEffect
        val processUiAction: (ACTION) -> Unit = { action -> viewModel.processUiAction(action) }

        LogeOnTheme {
            Screen(state, effect, processUiAction)
        }
    }

    @Composable
    abstract fun Screen(
        state: STATE,
        effect: SharedFlow<EFFECT>,
        processUiAction: (action: ACTION) -> Unit
    )
}