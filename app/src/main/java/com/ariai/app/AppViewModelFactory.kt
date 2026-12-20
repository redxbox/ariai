package com.ariai.app

import com.ariai.app.ui.screens.AppViewModel

class AppViewModelFactory(
    private val repository: com.ariai.app.data.repository.ChatRepository,
    private val prefs: com.ariai.app.data.local.PreferencesManager,
    private val workspaceRepository: com.ariai.app.data.repository.WorkspaceRepository,
    private val oauthSessionManager: com.ariai.app.data.remote.OAuthSessionManager
) : androidx.lifecycle.ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(AppViewModel::class.java)) {
            return AppViewModel(repository, prefs, workspaceRepository, oauthSessionManager) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class")
    }
}
