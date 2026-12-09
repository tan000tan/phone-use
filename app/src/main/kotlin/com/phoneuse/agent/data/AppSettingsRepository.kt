package com.phoneuse.agent.data

import com.phoneuse.agent.contract.ActionCategory
import com.phoneuse.agent.contract.SafetyMode
import com.phoneuse.agent.contract.SafetyPolicy
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 本地安全策略与 UI 偏好原子持久化仓库。
 */
class AppSettingsRepository(
    storageFile: File,
    private val onPolicyChanged: (SafetyPolicy) -> Unit = {},
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    private val store = AtomicJsonStore(storageFile)
    private val mutex = Mutex()

    private val initialData: AppSettingsData = store.readOrDefault(AppSettingsData.serializer()) {
        AppSettingsData()
    }

    private val _settingsFlow = MutableStateFlow(initialData)
    val settingsFlow: StateFlow<AppSettingsData> = _settingsFlow.asStateFlow()

    private val _safetyPolicyFlow = MutableStateFlow(initialData.safetyPolicy.toContract())
    val safetyPolicyFlow: StateFlow<SafetyPolicy> = _safetyPolicyFlow.asStateFlow()

    private val _uiPreferencesFlow = MutableStateFlow(initialData.uiPreferences)
    val uiPreferencesFlow: StateFlow<UiPreferences> = _uiPreferencesFlow.asStateFlow()

    private val _skillsFlow = MutableStateFlow(
        PresetSkillsCatalog.resolveAll(initialData.disabledSkillIds, initialData.customSkillBodies)
    )
    val skillsFlow: StateFlow<List<PresetSkillEntry>> = _skillsFlow.asStateFlow()

    suspend fun updateSafetyMode(mode: SafetyMode) {
        updateSafetyPolicy { it.copy(mode = mode) }
    }

    suspend fun updateApprovalCategories(categories: Set<ActionCategory>) {
        updateSafetyPolicy { it.copy(approvalRequiredCategories = categories) }
    }

    suspend fun addForbiddenPackage(packageName: String) {
        val cleaned = packageName.trim()
        if (cleaned.isEmpty()) return
        updateSafetyPolicy { it.copy(forbiddenPackages = it.forbiddenPackages + cleaned) }
    }

    suspend fun removeForbiddenPackage(packageName: String) {
        updateSafetyPolicy { it.copy(forbiddenPackages = it.forbiddenPackages - packageName) }
    }

    suspend fun updateSafetyPolicy(transform: (SafetyPolicy) -> SafetyPolicy) {
        val updatedPolicy: SafetyPolicy
        mutex.withLock {
            val currentContract = _safetyPolicyFlow.value
            updatedPolicy = transform(currentContract)
            val nextData = _settingsFlow.value.copy(
                safetyPolicy = PersistedSafetyPolicy.fromContract(updatedPolicy)
            )
            withContext(ioDispatcher) {
                store.write(AppSettingsData.serializer(), nextData)
            }
            _settingsFlow.value = nextData
            _safetyPolicyFlow.value = updatedPolicy
        }
        onPolicyChanged(updatedPolicy)
    }

    suspend fun updateUiPreferences(transform: (UiPreferences) -> UiPreferences) {
        mutex.withLock {
            val nextPrefs = transform(_uiPreferencesFlow.value)
            val nextData = _settingsFlow.value.copy(uiPreferences = nextPrefs)
            withContext(ioDispatcher) {
                store.write(AppSettingsData.serializer(), nextData)
            }
            _settingsFlow.value = nextData
            _uiPreferencesFlow.value = nextPrefs
        }
    }

    suspend fun setSkillEnabled(skillId: String, enabled: Boolean) {
        mutex.withLock {
            val current = _settingsFlow.value
            val nextDisabled = if (enabled) {
                current.disabledSkillIds - skillId
            } else {
                current.disabledSkillIds + skillId
            }
            val nextData = current.copy(disabledSkillIds = nextDisabled)
            withContext(ioDispatcher) {
                store.write(AppSettingsData.serializer(), nextData)
            }
            _settingsFlow.value = nextData
            _skillsFlow.value = PresetSkillsCatalog.resolveAll(nextData.disabledSkillIds, nextData.customSkillBodies)
        }
    }

    suspend fun updateSkillMarkdown(skillId: String, markdownBody: String) {
        val trimmed = markdownBody.trim()
        if (trimmed.isEmpty()) return
        mutex.withLock {
            val current = _settingsFlow.value
            val nextBodies = current.customSkillBodies.toMutableMap().apply {
                put(skillId, trimmed)
            }
            val nextData = current.copy(customSkillBodies = nextBodies)
            withContext(ioDispatcher) {
                store.write(AppSettingsData.serializer(), nextData)
            }
            _settingsFlow.value = nextData
            _skillsFlow.value = PresetSkillsCatalog.resolveAll(nextData.disabledSkillIds, nextData.customSkillBodies)
        }
    }
}
