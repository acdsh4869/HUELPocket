package com.huelpocket.app.ui.today

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.huelpocket.app.core.AppGraph
import com.huelpocket.app.data.auth.AuthRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class TodayUiState(
    val loggedIn: Boolean = false,
)

class TodayViewModel : ViewModel() {

    private val auth: AuthRepository = AppGraph.authRepository

    private val _state = MutableStateFlow(TodayUiState(loggedIn = auth.loggedInFlow.value))
    val state: StateFlow<TodayUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            auth.loggedInFlow.collect { logged ->
                _state.update { it.copy(loggedIn = logged) }
            }
        }
        viewModelScope.launch {
            val logged = auth.isLoggedInAsync()
            _state.update { it.copy(loggedIn = logged) }
        }
    }

    /** 从登录页返回、或从后台切回来时调用（IO 线程刷新加密令牌状态） */
    fun onResume() {
        viewModelScope.launch {
            val logged = auth.isLoggedInAsync()
            _state.update { it.copy(loggedIn = logged) }
        }
    }
}
