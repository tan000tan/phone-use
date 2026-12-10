package com.phoneuse.agent

import com.phoneuse.agent.contract.ActionCategory
import com.phoneuse.agent.contract.ModelProfile
import com.phoneuse.agent.contract.ModelRole
import com.phoneuse.agent.contract.ProviderConfig
import com.phoneuse.agent.contract.SafetyMode
import com.phoneuse.agent.contract.TaskStatus
import com.phoneuse.agent.contract.TracePhase
import com.phoneuse.agent.data.AppSettingsRepository
import com.phoneuse.agent.data.ApprovalPopupPosition
import com.phoneuse.agent.data.ChatMessageRecord
import com.phoneuse.agent.data.ChatSender
import com.phoneuse.agent.data.ChatSessionRepository
import com.phoneuse.agent.data.ChatTraceRecord
import com.phoneuse.agent.data.PhysicalStopGesture
import com.phoneuse.agent.data.ProviderConfigRepository
import com.phoneuse.agent.data.SttTriggerMode
import com.phoneuse.agent.engine.llm.ExportMode
import com.phoneuse.agent.engine.llm.ImportConflictPolicy
import com.phoneuse.agent.engine.llm.InMemoryKeysetStorageBackend
import com.phoneuse.agent.engine.llm.OpenAiCompatibleClient
import com.phoneuse.agent.engine.llm.TinkCredentialVault
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class AppRepositoryPersistenceTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `provider repository never stores plaintext key on disk and supports dual device encrypted transfer`() = runTest {
        val dirA = tempFolder.newFolder("device_a")
        val fileA = File(dirA, "providers.json")
        val vaultA = TinkCredentialVault(InMemoryKeysetStorageBackend())
        val repoA = ProviderConfigRepository(fileA, vaultA, OpenAiCompatibleClient(vaultA))

        val secretKey = "sk-honor500pro-secret-987654"
        val provider = ProviderConfig(
            id = "deepseek-main",
            name = "DeepSeek",
            baseUrl = "https://api.deepseek.com/v1",
            apiKeyAlias = "alias_deepseek_main"
        )
        val model = ModelProfile(
            id = "planner-1",
            providerId = "deepseek-main",
            modelId = "deepseek-chat",
            role = ModelRole.PLANNER
        )

        repoA.saveProvider(provider, secretKey, autoBindDefaultPlanner = false)
        repoA.saveModelProfile(model)

        // 校验落盘 JSON 绝不含明文 API Key
        val rawDiskJson = fileA.readText(Charsets.UTF_8)
        assertFalse(rawDiskJson.contains(secretKey))
        assertTrue(rawDiskJson.contains("alias_deepseek_main"))
        assertEquals("sk-****7654", repoA.maskedKeysFlow.value["alias_deepseek_main"])

        // 脱敏导出不含密钥，加密导出可在红米端恢复密钥
        val redactedJson = repoA.exportConfig(ExportMode.REDACTED)
        assertFalse(redactedJson.contains(secretKey))

        val encryptedJson = repoA.exportConfig(ExportMode.ENCRYPTED, passphrase = "k90-migrate-pass")
        assertFalse(encryptedJson.contains(secretKey))

        val dirB = tempFolder.newFolder("device_b")
        val fileB = File(dirB, "providers.json")
        val vaultB = TinkCredentialVault(InMemoryKeysetStorageBackend())
        val repoB = ProviderConfigRepository(fileB, vaultB, OpenAiCompatibleClient(vaultB))

        val importState = repoB.importConfig(
            payloadJson = encryptedJson,
            passphrase = "k90-migrate-pass",
            conflictPolicy = ImportConflictPolicy.OVERWRITE
        )
        assertEquals(1, importState.result.importedProviders)
        assertEquals(1, importState.result.restoredKeys)
        assertEquals(secretKey, vaultB.getApiKey("alias_deepseek_main"))

        // 重新从磁盘加载验证原子持久化
        val reloadedRepoB = ProviderConfigRepository(fileB, vaultB, OpenAiCompatibleClient(vaultB))
        assertEquals(1, reloadedRepoB.providersFlow.value.size)
        assertEquals("deepseek-chat", reloadedRepoB.modelsFlow.value.first().modelId)
    }

    @Test
    fun `app settings repository persists safety policy and ui preferences atomically`() = runTest {
        val dir = tempFolder.newFolder("settings")
        val settingsFile = File(dir, "app_settings.json")
        var lastPolicySyncedMode: SafetyMode? = null
        val repo = AppSettingsRepository(
            storageFile = settingsFile,
            onPolicyChanged = { policy -> lastPolicySyncedMode = policy.mode }
        )

        repo.updateSafetyMode(SafetyMode.TURBO)
        repo.addForbiddenPackage("com.bank.secure")
        repo.updateApprovalCategories(setOf(ActionCategory.SEND_SOCIAL_MESSAGE))
        repo.updateUiPreferences {
            it.copy(
                approvalPopupPosition = ApprovalPopupPosition.CENTER_DIALOG,
                sttTriggerMode = SttTriggerMode.TAP_WITH_VAD,
                autoSendSttResult = true,
                physicalStopGesture = PhysicalStopGesture.VOLUME_UP_DOUBLE_PRESS,
                visualOverlayEnabled = false
            )
        }

        assertEquals(SafetyMode.TURBO, lastPolicySyncedMode)

        val reloaded = AppSettingsRepository(storageFile = settingsFile)
        assertEquals(SafetyMode.TURBO, reloaded.safetyPolicyFlow.value.mode)
        assertTrue("com.bank.secure" in reloaded.safetyPolicyFlow.value.forbiddenPackages)
        assertEquals(setOf(ActionCategory.SEND_SOCIAL_MESSAGE), reloaded.safetyPolicyFlow.value.approvalRequiredCategories)
        assertEquals(ApprovalPopupPosition.CENTER_DIALOG, reloaded.uiPreferencesFlow.value.approvalPopupPosition)
        assertEquals(SttTriggerMode.TAP_WITH_VAD, reloaded.uiPreferencesFlow.value.sttTriggerMode)
        assertTrue(reloaded.uiPreferencesFlow.value.autoSendSttResult)
        assertEquals(PhysicalStopGesture.VOLUME_UP_DOUBLE_PRESS, reloaded.uiPreferencesFlow.value.physicalStopGesture)
        assertFalse(reloaded.uiPreferencesFlow.value.visualOverlayEnabled)
    }

    @Test
    fun `chat session repository persists sessions messages and trace cards`() = runTest {
        val dir = tempFolder.newFolder("chat")
        val chatFile = File(dir, "chat_sessions.json")
        val repo = ChatSessionRepository(chatFile)

        val session = repo.createSession("学习通自动刷课", nowMs = 1000L)
        repo.appendMessage(
            session.sessionId,
            ChatMessageRecord(
                id = "m-1",
                sender = ChatSender.USER,
                content = "帮我打开学习通",
                timestampMs = 1001L
            )
        )
        repo.appendMessage(
            session.sessionId,
            ChatMessageRecord(
                id = "m-2",
                sender = ChatSender.ASSISTANT,
                content = "正在执行任务",
                timestampMs = 1002L
            )
        )
        repo.appendTraceToMessage(
            session.sessionId,
            "m-2",
            ChatTraceRecord(
                stepIndex = 1,
                phase = TracePhase.EXECUTE,
                summary = "LaunchApp(com.chaoxing.mobile)",
                decision = "success=true",
                channelUsed = "ACCESSIBILITY",
                durationMs = 45L,
                timestampMs = 1005L
            )
        )
        repo.updateSessionStatus(session.sessionId, TaskStatus.COMPLETED, nowMs = 1010L)

        val reloaded = ChatSessionRepository(chatFile)
        val loadedSession = reloaded.sessionsFlow.value.firstOrNull { it.sessionId == session.sessionId }
        assertNotNull(loadedSession)
        assertEquals(TaskStatus.COMPLETED, loadedSession!!.lastStatus)
        assertEquals(2, loadedSession.messages.size)
        assertEquals(1, loadedSession.messages[1].traces.size)
        assertEquals("ACCESSIBILITY", loadedSession.messages[1].traces[0].channelUsed)
    }
}
