package com.ariai.app.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNode
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ariai.app.data.models.AIModel
import com.ariai.app.data.models.Provider
import com.ariai.app.data.models.ProviderAuthType
import com.ariai.app.data.models.ProviderType
import com.ariai.app.ui.screens.AddProviderScreen
import com.ariai.app.ui.theme.AriAiTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ProviderEditorPanesTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun modelPanePreservesCollapseFilteringAndEnabledEditing() {
        val models = (1..9).map { index ->
            AIModel(
                id = "model-$index",
                displayName = "Model $index",
                providerId = "provider"
            )
        }
        val provider = Provider(
            id = "provider",
            name = "Provider",
            type = ProviderType.OPENAI_COMPATIBLE,
            baseUrl = "https://example.test/v1",
            apiKey = "key",
            models = models
        )
        compose.setContent {
            AriAiTheme(darkTheme = false) {
                AddProviderScreen(
                    initialProvider = provider,
                    fetchModels = { emptyList() },
                    onSave = {},
                    onBack = {}
                )
            }
        }

        compose.onNodeWithTag("provider-tab-1").performClick()
        compose.waitForIdle()
        assertEquals(5, compose.onAllNodesWithTag("provider-model-row").fetchSemanticsNodes().size)
        compose.onNodeWithText("5 shown · 4 more models").assertIsDisplayed()

        compose.onNodeWithText("Show all 9").performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(9, compose.onAllNodesWithTag("provider-model-row").fetchSemanticsNodes().size)

        val firstEnabled = compose.onAllNodesWithTag("provider-model-enabled")[0]
        firstEnabled.performScrollTo().assertIsOn().performClick().assertIsOff()

        compose.onNode(hasSetTextAction()).performScrollTo().performTextInput("MODEL-9")
        compose.waitForIdle()
        assertEquals(1, compose.onAllNodesWithTag("provider-model-row").fetchSemanticsNodes().size)
        compose.onNodeWithText("model-9").assertIsDisplayed()
        assertTrue(compose.onAllNodesWithText("Show all 9").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun advancedPanePreservesBodyValidationAndHeaderEditing() {
        compose.setContent {
            AriAiTheme(darkTheme = false) {
                AddProviderScreen(
                    presetType = ProviderType.OPENAI,
                    fetchModels = { emptyList() },
                    onSave = {},
                    onBack = {}
                )
            }
        }

        compose.onNodeWithTag("provider-tab-2").performClick()
        compose.onNodeWithText("Advanced").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Custom headers").assertIsDisplayed()

        val body = compose.onNode(hasSetTextAction())
        body.performScrollTo().performTextInput("[]")
        compose.onNodeWithText("Must be a JSON object").assertIsDisplayed()
        body.performTextClearance().performTextInput("{}")
        compose.waitForIdle()
        assertTrue(compose.onAllNodesWithText("Must be a JSON object").fetchSemanticsNodes().isEmpty())

        compose.onNodeWithText("Add header").performScrollTo().performClick()
        compose.onNodeWithText("Header").assertIsDisplayed()
        compose.onNodeWithText("Value").assertIsDisplayed()
    }

    @Test
    fun oauthPaneConnectsWithNormalizedProviderDraft() {
        var authorized: Provider? = null
        compose.setContent {
            AriAiTheme(darkTheme = false) {
                AddProviderScreen(
                    presetType = ProviderType.OPENAI,
                    fetchModels = { emptyList() },
                    onSave = {},
                    onAuthorizeOAuth = { authorized = it },
                    onBack = {}
                )
            }
        }

        compose.onNodeWithText("OAuth 2.0").performScrollTo().performClick()
        compose.onNodeWithTag("provider-oauth-authorization-endpoint")
            .performScrollTo()
            .performTextInput("https://identity.example.test/authorize")
        compose.onNodeWithTag("provider-oauth-token-endpoint")
            .performScrollTo()
            .performTextInput("https://identity.example.test/token")
        compose.onNodeWithTag("provider-oauth-client-id")
            .performScrollTo()
            .performTextInput("  public-client  ")
        compose.onNodeWithTag("provider-oauth-scopes")
            .performScrollTo()
            .performTextInput(" models.read   models.write ")

        compose.onNodeWithTag("provider-oauth-connect")
            .performScrollTo()
            .assertIsEnabled()
            .performClick()
        compose.waitForIdle()

        val provider = requireNotNull(authorized)
        assertEquals(ProviderAuthType.OAUTH2, provider.authType)
        assertEquals("OpenAI", provider.name)
        assertEquals("https://identity.example.test/authorize", provider.oauthConfig?.authorizationEndpoint)
        assertEquals("https://identity.example.test/token", provider.oauthConfig?.tokenEndpoint)
        assertEquals("public-client", provider.oauthConfig?.clientId)
        assertEquals("models.read models.write", provider.oauthConfig?.scopes)
    }
}
