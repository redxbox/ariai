package com.ariai.app

import androidx.compose.material3.DrawerState
import androidx.compose.material3.SnackbarHostState
import androidx.navigation.NavHostController
import com.ariai.app.data.models.Provider
import com.ariai.app.data.models.ProviderType
import com.ariai.app.data.models.SearchMode
import com.ariai.app.ui.screens.AppViewModel
import com.ariai.app.ui.screens.ChatMode
import com.ariai.app.util.tx
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Drawer and chat navigation actions. Each action closes the drawer, updates the chat state in
 * [AppViewModel], and moves the NavHost to the right destination. Created per composition state.
 */
class AppNavigator(
    private val viewModel: AppViewModel,
    private val navController: NavHostController,
    private val scope: CoroutineScope,
    private val drawerState: DrawerState,
    private val snackbarHostState: SnackbarHostState,
    private val providers: List<Provider>,
    private val currentChatId: String?
) {
    fun startMediaChat(image: Boolean) {
        scope.launch { drawerState.close() }
        val available = providers.any { p ->
            p.enabled && p.models.any { if (image) it.supportsImageGen else it.supportsVideoGen }
        }
        if (!available) {
            scope.launch {
                snackbarHostState.showSnackbar(
                    tx(if (image) "No image model found. Add an image model, or fetch the models in provider settings." else "No video model. Fetch models in provider settings.")
                )
            }
            return
        }
        val id = viewModel.createNewChat()
        viewModel.setChatMode(id, if (image) ChatMode.IMAGE else ChatMode.VIDEO)
        navController.navigate("chat/$id") { launchSingleTop = true }
    }


    fun go(route: String) {
        // Drawer shortcuts that start a new chat in a media mode.
        if (route == "new_image" || route == "new_video") {
            startMediaChat(image = route == "new_image")
            return
        }
        scope.launch { drawerState.close() }
        navController.navigate(route) {
            // Keep the back stack shallow when switching drawer destinations:
            // collapse any previous destination above the graph start and
            // restore the target's saved state instead of stacking screens.
            popUpTo(navController.graph.startDestinationId) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }


    fun openChat(chatId: String) {
        if (chatId.isBlank()) {
            com.ariai.app.util.AppLog.warn(
                IllegalArgumentException("Refusing to navigate to a chat with a blank ID"),
                "open chat"
            )
            scope.launch {
                drawerState.close()
                snackbarHostState.showSnackbar(tx("This saved chat cannot be opened because its ID is missing."))
            }
            return
        }
        scope.launch { drawerState.close() }
        viewModel.loadChat(chatId)
        navController.navigate("chat/$chatId") { launchSingleTop = true }
    }


    fun newChat() {
        scope.launch { drawerState.close() }
        val id = viewModel.createNewChat()
        navController.navigate("chat/$id") { launchSingleTop = true }
    }


    fun deleteChatFromUi(chatId: String) {
        val deletingActiveChat = currentChatId == chatId
        viewModel.deleteChat(chatId)
        if (deletingActiveChat) {
            scope.launch { drawerState.close() }
            navController.navigate("chats") {
                popUpTo(navController.graph.startDestinationId) { inclusive = true }
                launchSingleTop = true
            }
        }
    }


    fun newImageChat() {
        scope.launch { drawerState.close() }
        val (providerId, modelId) = viewModel.firstImageModel() ?: (null to null)
        val id = viewModel.createNewChat(providerId, modelId)
        viewModel.setChatMode(id, ChatMode.IMAGE)
        navController.navigate("chat/$id") { launchSingleTop = true }
    }


    fun activateNativeSearch(provider: Provider) {
        if (!canActivateNativeSearch(provider)) return
        val textModel = provider.models.firstOrNull { it.outputsText && it.id.isNotBlank() } ?: return
        val chatId = currentChatId
        if (chatId != null) {
            viewModel.updateChatProvider(chatId, provider.id, textModel.id)
        } else {
            viewModel.setDefaultSelection(provider.id, textModel.id)
        }
        viewModel.setSearchMode(SearchMode.MODEL)
    }

    /** Native search is only offered by Gemini and Anthropic providers that are enabled and have a usable key. */
    private fun canActivateNativeSearch(provider: Provider): Boolean {
        val supportedType = provider.type == ProviderType.GEMINI || provider.type == ProviderType.ANTHROPIC
        val usable = provider.enabled && provider.apiKey.isNotBlank() &&
            !provider.apiKeyNeedsReentry && !provider.providerConfigNeedsReentry
        return supportedType && usable
    }
}
