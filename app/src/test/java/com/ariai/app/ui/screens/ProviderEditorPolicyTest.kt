package com.ariai.app.ui.screens

import com.ariai.app.data.models.AIModel
import com.ariai.app.data.models.ProviderAuthType
import com.ariai.app.data.models.ProviderType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderEditorPolicyTest {
    private fun model(index: Int) = AIModel(
        id = "model-$index",
        displayName = "Model $index",
        providerId = "provider"
    )

    private fun catalogAccess(
        authType: ProviderAuthType = ProviderAuthType.API_KEY,
        keyNeedsReentry: Boolean = false,
        oauthState: String? = null,
        oauthStateNeedsReentry: Boolean = false,
        configNeedsReentry: Boolean = false,
        replaceLockedConfigConfirmed: Boolean = false
    ) = ProviderCatalogAccess(
        baseUrl = "https://example.test/v1",
        authType = authType,
        keyNeedsReentry = keyNeedsReentry,
        oauthState = oauthState,
        oauthStateNeedsReentry = oauthStateNeedsReentry,
        configNeedsReentry = configNeedsReentry,
        replaceLockedConfigConfirmed = replaceLockedConfigConfirmed
    )

    @Test
    fun modelFilterMatchesIdAndDisplayNameCaseInsensitivelyWithoutReordering() {
        val models = listOf(
            model(1).copy(id = "alpha-id", displayName = "First"),
            model(2).copy(displayName = "Alpha display"),
            model(3)
        )

        assertEquals(listOf(models[0], models[1]), filterProviderModels(models, "ALPHA"))
        assertEquals(models, filterProviderModels(models, "  "))
    }

    @Test
    fun blankFilterCollapsesSixModelsToFiveUntilExpanded() {
        val models = (1..6).map(::model)

        val collapsed = providerModelListWindow(models, "", expanded = false)
        assertEquals(6, collapsed.visibleModels.size)
        assertEquals(models.take(5), collapsed.shownModels)
        assertTrue(collapsed.collapsible)

        val expanded = providerModelListWindow(models, "", expanded = true)
        assertEquals(models, expanded.shownModels)
        assertTrue(expanded.collapsible)
    }

    @Test
    fun activeFilterDisablesCollapseAndShowsEveryMatch() {
        val models = (1..6).map { model(it).copy(displayName = "match-$it") }

        val window = providerModelListWindow(models, "MATCH", expanded = false)

        assertEquals(models, window.visibleModels)
        assertEquals(models, window.shownModels)
        assertFalse(window.collapsible)
    }

    @Test
    fun catalogAccessRequiresUsableApiKeyOrConnectedOAuthState() {
        assertTrue(catalogAccess().canFetchModels())
        assertFalse(catalogAccess(keyNeedsReentry = true).canFetchModels())
        assertFalse(catalogAccess(authType = ProviderAuthType.OAUTH2).canFetchModels())
        assertTrue(catalogAccess(authType = ProviderAuthType.OAUTH2, oauthState = "saved").canFetchModels())
        assertFalse(catalogAccess(
            authType = ProviderAuthType.OAUTH2,
            oauthState = "saved",
            oauthStateNeedsReentry = true
        ).canFetchModels())
    }

    @Test
    fun lockedCatalogConfigurationRequiresExplicitReplacement() {
        assertFalse(catalogAccess(configNeedsReentry = true).canFetchModels())
        assertTrue(catalogAccess(
            configNeedsReentry = true,
            replaceLockedConfigConfirmed = true
        ).canFetchModels())
    }

    @Test
    fun saveEligibilityKeepsValidationAndReentryRules() {
        val valid = ProviderSaveEligibility("Provider", "https://example.test", "{}", false, null)
        assertTrue(valid.canSave())
        assertFalse(valid.copy(name = " ").canSave())
        assertFalse(valid.copy(baseUrl = "").canSave())
        assertFalse(valid.copy(customBody = "[]").canSave())
        assertFalse(valid.copy(keyNeedsReentry = true).canSave())
        assertFalse(valid.copy(oauthConfigError = "invalid").canSave())
    }

    @Test
    fun saveRouteRefreshesOnlyChangedAccessibleSources() {
        val refresh = ProviderSaveRoute(true, false, false, false)
        assertTrue(refresh.shouldRefreshCatalog())
        assertFalse(refresh.copy(sourceChanged = false).shouldRefreshCatalog())
        assertFalse(refresh.copy(oauthNeedsInitialAuthorization = true).shouldRefreshCatalog())
        assertFalse(refresh.copy(configNeedsReentry = true).shouldRefreshCatalog())
        assertTrue(refresh.copy(
            configNeedsReentry = true,
            replaceLockedConfigConfirmed = true
        ).shouldRefreshCatalog())
    }

    @Test
    fun jsonObjectValidationAcceptsBlankAndObjectsButRejectsOtherJson() {
        assertTrue(isValidJsonObject("  "))
        assertTrue(isValidJsonObject("{\"temperature\":0.2}"))
        assertFalse(isValidJsonObject("[]"))
        assertFalse(isValidJsonObject("not-json"))
    }

    @Test
    fun newModelDraftNormalizesIdentityHeadersBodyAndGeminiTools() {
        val draft = NewModelDraft(
            providerId = "provider",
            providerType = ProviderType.GEMINI,
            modelId = "  model-id  ",
            displayName = "  ",
            isImage = false,
            vision = true,
            tools = false,
            search = true,
            urlContext = true,
            headers = listOf("X-Key" to "value", " " to "ignored"),
            customBody = "  {\"temperature\":0.2}  "
        )

        val model = draft.toModel()
        assertEquals("model-id", model.id)
        assertEquals("model-id", model.displayName)
        assertEquals("provider", model.providerId)
        assertEquals(8192, model.contextWindow)
        assertTrue(model.isCustom)
        assertTrue(model.outputsText)
        assertTrue(model.supportsVision)
        assertFalse(model.supportsFunctionCalling)
        assertEquals(listOf("google_search", "url_context"), model.builtInTools)
        assertEquals(mapOf("X-Key" to "value"), model.headers)
        assertEquals("{\"temperature\":0.2}", model.customBody)
        assertTrue(draft.canSubmit)
    }

    @Test
    fun nonGeminiImageDraftDropsBuiltInToolsAndTextOutput() {
        val draft = NewModelDraft(
            providerId = "provider",
            providerType = ProviderType.OPENAI,
            modelId = "image-model",
            displayName = " Image model ",
            isImage = true,
            vision = false,
            tools = true,
            search = true,
            urlContext = true,
            headers = emptyList(),
            customBody = " "
        )

        val model = draft.toModel()
        assertEquals("Image model", model.displayName)
        assertTrue(model.supportsImageGen)
        assertFalse(model.outputsText)
        assertTrue(model.builtInTools.isEmpty())
        assertNull(model.customBody)
    }

    @Test
    fun newModelDraftCannotSubmitBlankIdOrInvalidBody() {
        val valid = NewModelDraft(
            providerId = "provider",
            providerType = ProviderType.OPENAI,
            modelId = "model",
            displayName = "",
            isImage = false,
            vision = false,
            tools = true,
            search = false,
            urlContext = false,
            headers = emptyList(),
            customBody = "{}"
        )
        assertTrue(valid.canSubmit)
        assertFalse(valid.copy(modelId = " ").canSubmit)
        assertFalse(valid.copy(customBody = "[]").canSubmit)
    }
}
